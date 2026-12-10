package com.jondude.partforge.scan

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Cuts a closed triangle mesh down to fewer triangles while keeping it closed, so SolidCraft can
 * turn it into a solid. Flat sides stay flat and sharp edges stay sharp: each step joins the two
 * ends of the edge whose joining moves the surface least (Garland and Heckbert's quadric error),
 * and refuses any join that would fold a triangle over or pinch the surface.
 *
 * Vertices on an edge that isn't shared by exactly two triangles are left where they are.
 */
object Simplify {
    private class IntList(cap: Int = 8) {
        var a = IntArray(cap); var n = 0
        fun add(v: Int) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
    }

    fun simplify(tri: FloatArray, target: Int): FloatArray {
        val m0 = tri.size / 9
        if (m0 <= target) return tri
        // Weld: surface nets shares corners exactly, so equal coordinates are one vertex.
        val index = HashMap<Triple<Float, Float, Float>, Int>(m0)
        val px = ArrayList<Double>()
        val t = IntArray(m0 * 3)
        for (i in 0 until m0 * 3) {
            val k = Triple(tri[i * 3], tri[i * 3 + 1], tri[i * 3 + 2])
            t[i] = index.getOrPut(k) { px.add(k.first.toDouble()); px.add(k.second.toDouble()); px.add(k.third.toDouble()); px.size / 3 - 1 }
        }
        val nv = px.size / 3
        val p = DoubleArray(nv * 3) { px[it] }
        val alive = BooleanArray(m0) { true }
        val vt = Array(nv) { IntList(6) }
        for (f in 0 until m0) for (c in 0 until 3) vt[t[f * 3 + c]].add(f)

        // Edges that aren't shared by exactly two triangles lock their ends.
        val locked = BooleanArray(nv)
        val edgeCount = HashMap<Long, Int>(m0 * 2)
        fun key(a: Int, b: Int) = if (a < b) a.toLong() shl 32 or b.toLong() else b.toLong() shl 32 or a.toLong()
        for (f in 0 until m0) for (c in 0 until 3) { val k = key(t[f * 3 + c], t[f * 3 + (c + 1) % 3]); edgeCount[k] = (edgeCount[k] ?: 0) + 1 }
        for ((k, cnt) in edgeCount) if (cnt != 2) { locked[(k shr 32).toInt()] = true; locked[(k and 0xffffffffL).toInt()] = true }

        // One quadric per vertex: the sum of the squared distances to its triangles' planes.
        val q = DoubleArray(nv * 10)
        for (f in 0 until m0) {
            val pl = plane(p, t[f * 3], t[f * 3 + 1], t[f * 3 + 2]) ?: continue
            for (c in 0 until 3) addPlane(q, t[f * 3 + c], pl)
        }

        val version = IntArray(nv)
        class Cand(val cost: Double, val a: Int, val b: Int, val va: Int, val vb: Int, val x: Double, val y: Double, val z: Double)
        val heap = PriorityQueue<Cand>(edgeCount.size, compareBy { it.cost })
        val qq = DoubleArray(10)
        fun push(a: Int, b: Int) {
            if (locked[a] || locked[b]) return
            for (i in 0 until 10) qq[i] = q[a * 10 + i] + q[b * 10 + i]
            val best = place(qq, p, a, b)
            // On a flat face every join costs nothing; a little for length keeps the triangles even.
            val dx = p[a * 3] - p[b * 3]; val dy = p[a * 3 + 1] - p[b * 3 + 1]; val dz = p[a * 3 + 2] - p[b * 3 + 2]
            heap.add(Cand(best[3] + 1e-4 * (dx * dx + dy * dy + dz * dz), a, b, version[a], version[b], best[0], best[1], best[2]))
        }
        for (k in edgeCount.keys) push((k shr 32).toInt(), (k and 0xffffffffL).toInt())

        var faces = m0
        val ringA = IntList(); val ringB = IntList()
        fun ring(v: Int, out: IntList) {
            out.n = 0
            val l = vt[v]
            for (i in 0 until l.n) { val f = l.a[i]; if (!alive[f]) continue; for (c in 0 until 3) { val w = t[f * 3 + c]; if (w != v) out.add(w) } }
        }
        val mark = IntArray(nv); var stamp = 0
        while (faces > target && heap.isNotEmpty()) {
            val e = heap.poll()
            val a = e.a; val b = e.b
            if (version[a] != e.va || version[b] != e.vb) continue
            // Pinch test: the ends of a joined edge may share only the two corners opposite it.
            ring(a, ringA); ring(b, ringB)
            var shared = 0
            stamp++
            for (i in 0 until ringA.n) mark[ringA.a[i]] = stamp
            stamp++
            for (i in 0 until ringB.n) { val w = ringB.a[i]; if (w != a && mark[w] == stamp - 1) { mark[w] = stamp; shared++ } }
            if (shared != 2) continue
            // Fold test: no triangle that stays may turn over or go flat.
            if (!keepsShape(a, b, e.x, e.y, e.z, t, p, vt, alive) || !keepsShape(b, a, e.x, e.y, e.z, t, p, vt, alive)) continue
            // Join b into a.
            p[a * 3] = e.x; p[a * 3 + 1] = e.y; p[a * 3 + 2] = e.z
            for (i in 0 until 10) q[a * 10 + i] += q[b * 10 + i]
            val lb = vt[b]
            for (i in 0 until lb.n) {
                val f = lb.a[i]; if (!alive[f]) continue
                var hasA = false
                for (c in 0 until 3) if (t[f * 3 + c] == a) hasA = true
                if (hasA) { alive[f] = false; faces-- } else { for (c in 0 until 3) if (t[f * 3 + c] == b) t[f * 3 + c] = a; vt[a].add(f) }
            }
            lb.n = 0
            version[a]++; version[b]++
            // Tidy a's list and offer its edges again.
            val la = vt[a]; var w = 0
            for (i in 0 until la.n) { val f = la.a[i]; if (alive[f]) la.a[w++] = f }
            la.n = w
            // Only the edges at a changed cost; the rest keep their place in the queue, and the
            // pinch and fold tests run again when they come up.
            ring(a, ringA)
            stamp++
            for (i in 0 until ringA.n) { val v = ringA.a[i]; if (mark[v] != stamp) { mark[v] = stamp; push(a, v) } }
        }

        val out = FloatArray(faces * 9)
        var o = 0
        for (f in 0 until m0) if (alive[f]) for (c in 0 until 3) { val v = t[f * 3 + c]; out[o++] = p[v * 3].toFloat(); out[o++] = p[v * 3 + 1].toFloat(); out[o++] = p[v * 3 + 2].toFloat() }
        return out
    }

    /** Moving [v] to (x, y, z), with its neighbour [other] gone: do its triangles stay the right way up? */
    private fun keepsShape(v: Int, other: Int, x: Double, y: Double, z: Double, t: IntArray, p: DoubleArray, vt: Array<IntList>, alive: BooleanArray): Boolean {
        val l = vt[v]
        for (i in 0 until l.n) {
            val f = l.a[i]; if (!alive[f]) continue
            var c = 0; var hasOther = false
            for (k in 0 until 3) { if (t[f * 3 + k] == v) c = k; if (t[f * 3 + k] == other) hasOther = true }
            if (hasOther) continue // this one goes away
            val u = t[f * 3 + (c + 1) % 3]; val w = t[f * 3 + (c + 2) % 3]
            val ox = p[v * 3]; val oy = p[v * 3 + 1]; val oz = p[v * 3 + 2]
            val ux0 = p[u * 3]; val uy0 = p[u * 3 + 1]; val uz0 = p[u * 3 + 2]
            val wx0 = p[w * 3]; val wy0 = p[w * 3 + 1]; val wz0 = p[w * 3 + 2]
            // Normal before and after the move.
            var ax = ux0 - ox; var ay = uy0 - oy; var az = uz0 - oz; var bx = wx0 - ox; var by = wy0 - oy; var bz = wz0 - oz
            val n0x = ay * bz - az * by; val n0y = az * bx - ax * bz; val n0z = ax * by - ay * bx
            ax = ux0 - x; ay = uy0 - y; az = uz0 - z; bx = wx0 - x; by = wy0 - y; bz = wz0 - z
            val n1x = ay * bz - az * by; val n1y = az * bx - ax * bz; val n1z = ax * by - ay * bx
            val l0 = sqrt(n0x * n0x + n0y * n0y + n0z * n0z); val l1 = sqrt(n1x * n1x + n1y * n1y + n1z * n1z)
            if (l1 < 1e-12) return false
            if (l0 > 1e-12 && (n0x * n1x + n0y * n1y + n0z * n1z) / (l0 * l1) < 0.2) return false
            // No sliver triangles: the shortest height must stay a fair share of the longest side.
            val e3x = wx0 - ux0; val e3y = wy0 - uy0; val e3z = wz0 - uz0
            val longest = maxOf(ax * ax + ay * ay + az * az, bx * bx + by * by + bz * bz, e3x * e3x + e3y * e3y + e3z * e3z)
            if (l1 * l1 / longest < 1e-4 * longest) return false
        }
        return true
    }

    private fun normal(x: Double, y: Double, z: Double, p: DoubleArray, u: Int, w: Int): DoubleArray {
        val ax = p[u * 3] - x; val ay = p[u * 3 + 1] - y; val az = p[u * 3 + 2] - z
        val bx = p[w * 3] - x; val by = p[w * 3 + 1] - y; val bz = p[w * 3 + 2] - z
        return doubleArrayOf(ay * bz - az * by, az * bx - ax * bz, ax * by - ay * bx)
    }
    private fun len(n: DoubleArray) = sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2])

    private fun plane(p: DoubleArray, a: Int, b: Int, c: Int): DoubleArray? {
        val n = normal(p[a * 3], p[a * 3 + 1], p[a * 3 + 2], p, b, c)
        val l = len(n); if (l < 1e-12) return null
        val nx = n[0] / l; val ny = n[1] / l; val nz = n[2] / l
        // Weighted by area, so big flat faces hold their place firmly.
        return doubleArrayOf(nx, ny, nz, -(nx * p[a * 3] + ny * p[a * 3 + 1] + nz * p[a * 3 + 2]), l / 2)
    }

    private fun addPlane(q: DoubleArray, v: Int, pl: DoubleArray) {
        val (a, b, c, d, w) = pl
        val o = v * 10
        q[o] += w * a * a; q[o + 1] += w * a * b; q[o + 2] += w * a * c; q[o + 3] += w * a * d
        q[o + 4] += w * b * b; q[o + 5] += w * b * c; q[o + 6] += w * b * d
        q[o + 7] += w * c * c; q[o + 8] += w * c * d; q[o + 9] += w * d * d
    }

    private fun err(q: DoubleArray, x: Double, y: Double, z: Double) =
        q[0] * x * x + 2 * q[1] * x * y + 2 * q[2] * x * z + 2 * q[3] * x + q[4] * y * y + 2 * q[5] * y * z + 2 * q[6] * y + q[7] * z * z + 2 * q[8] * z + q[9]

    /** Best place for the joined vertex: where the quadric is least, or the better end or middle. */
    private fun place(q: DoubleArray, p: DoubleArray, a: Int, b: Int): DoubleArray {
        val ax = p[a * 3]; val ay = p[a * 3 + 1]; val az = p[a * 3 + 2]
        val bx = p[b * 3]; val by = p[b * 3 + 1]; val bz = p[b * 3 + 2]
        var bx0 = ax; var by0 = ay; var bz0 = az; var be = err(q, ax, ay, az)
        fun consider(x: Double, y: Double, z: Double) { val e = err(q, x, y, z); if (e < be) { be = e; bx0 = x; by0 = y; bz0 = z } }
        consider(bx, by, bz)
        consider((ax + bx) / 2, (ay + by) / 2, (az + bz) / 2)
        val m = doubleArrayOf(q[0], q[1], q[2], q[1], q[4], q[5], q[2], q[5], q[7])
        val det = m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6])
        val scale = abs(m[0]) + abs(m[4]) + abs(m[8])
        if (scale > 0 && abs(det) > 1e-9 * scale * scale * scale) {
            val s = solve(m, doubleArrayOf(-q[3], -q[6], -q[8]))
            // Only trust it near the edge; far away it is a sliver of a flat face.
            val mx = (ax + bx) / 2; val my = (ay + by) / 2; val mz = (az + bz) / 2
            val el = sqrt((ax - bx) * (ax - bx) + (ay - by) * (ay - by) + (az - bz) * (az - bz))
            if (s != null && sqrt((s[0] - mx) * (s[0] - mx) + (s[1] - my) * (s[1] - my) + (s[2] - mz) * (s[2] - mz)) < 2 * el + 1e-9) consider(s[0], s[1], s[2])
        }
        return doubleArrayOf(bx0, by0, bz0, maxOf(0.0, be))
    }

    private fun solve(m: DoubleArray, r: DoubleArray): DoubleArray? = try { Geo.solve(m.copyOf(), r.copyOf(), 3) } catch (e: Exception) { null }
}
