package com.jondude.partforge.scan

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The camera behind a set of photos: one lens (focal length in pixels, centred, with a little
 * barrel distortion) and one position per photo, worked out from the board's markers.
 * Board points are millimeters with z up out of the paper; image points are pixels, y down.
 */
class Lens(val f: Double, val cx: Double, val cy: Double, val k1: Double = 0.0)

/** Where the camera was for one photo: a board point X sits at R·X + t in front of the camera. */
class Pose(val r: DoubleArray, val t: DoubleArray) {
    /** The camera's position in board millimeters. */
    val centre: DoubleArray get() = doubleArrayOf(
        -(r[0] * t[0] + r[3] * t[1] + r[6] * t[2]),
        -(r[1] * t[0] + r[4] * t[1] + r[7] * t[2]),
        -(r[2] * t[0] + r[5] * t[1] + r[8] * t[2]),
    )

    /** Which way the camera looks from, as degrees around the board: 0 from the right, 90 from the top. */
    val azimuth: Double get() { val c = centre; return Math.toDegrees(atan2(c[1], c[0])) }
    /** How high the camera looks down from: 90 is straight down. */
    val elevation: Double get() { val c = centre; return Math.toDegrees(atan2(c[2], hypot(c[0], c[1]))) }

    fun depth(x: Double, y: Double, z: Double) = r[6] * x + r[7] * y + r[8] * z + t[2]
}

object Camera {
    /** Projects a board point into the image. */
    fun project(l: Lens, p: Pose, x: Double, y: Double, z: Double, out: DoubleArray = DoubleArray(2)): DoubleArray {
        val r = p.r; val t = p.t
        val xc = r[0] * x + r[1] * y + r[2] * z + t[0]
        val yc = r[3] * x + r[4] * y + r[5] * z + t[1]
        val zc = r[6] * x + r[7] * y + r[8] * z + t[2]
        val a = xc / zc; val b = yc / zc
        val d = 1 + l.k1 * (a * a + b * b)
        out[0] = l.f * a * d + l.cx; out[1] = l.f * b * d + l.cy
        return out
    }

    class Solved(val lens: Lens, val poses: List<Pose?>, val rms: List<Double>)

    /**
     * Works out the lens and every photo's camera position from the markers found in each photo.
     * [focalGuess] is the focal length in pixels if the phone reported it. A photo with fewer than
     * two markers gets no position.
     */
    fun solve(found: List<List<Markers.Found>>, w: Int, h: Int, focalGuess: Double? = null, boardScale: Double = 1.0): Solved? {
        val cx = (w - 1) / 2.0; val cy = (h - 1) / 2.0
        val obs = found.map { list ->
            val board = ArrayList<DoubleArray>(); val img = ArrayList<DoubleArray>()
            for (m in list) {
                val bm = Board.marker(m.id) ?: continue
                // The printed board may come out a touch bigger or smaller than drawn; the check
                // bars measure that, and [boardScale] puts it right.
                val bc = bm.corners()
                for (k in 0 until 4) { board.add(doubleArrayOf(bc[k][0] * boardScale, bc[k][1] * boardScale)); img.add(m.corners[k]) }
            }
            board to img
        }
        val homs = obs.map { (b, i) -> if (b.size >= 8) Geo.homography(b, i) else null }
        var f = focalGuess ?: focalFromHomographies(homs, cx, cy, max(w, h).toDouble()) ?: (0.8 * max(w, h))
        val poses = homs.map { hm -> hm?.let { poseFromHomography(it, f, cx, cy) } }
        val used = poses.indices.filter { poses[it] != null }
        if (used.isEmpty()) return null

        // Refine everything together: focal length, distortion, and each photo's position.
        val p0 = DoubleArray(2 + 6 * used.size)
        p0[0] = f; p0[1] = 0.0
        used.forEachIndexed { k, v ->
            val pose = poses[v]!!
            val rv = Geo.axisAngle(pose.r)
            for (j in 0..2) { p0[2 + 6 * k + j] = rv[j]; p0[5 + 6 * k + j] = pose.t[j] }
        }
        val pts = used.map { obs[it] }
        val nRes = pts.sumOf { it.first.size } * 2
        val tmp = DoubleArray(2)
        val fixLens = used.size == 1
        fun residuals(p: DoubleArray): DoubleArray {
            val out = DoubleArray(nRes)
            val lens = Lens(p[0], cx, cy, if (fixLens) 0.0 else p[1])
            var o = 0
            for ((k, ob) in pts.withIndex()) {
                val pose = Pose(Geo.rodrigues(doubleArrayOf(p[2 + 6 * k], p[3 + 6 * k], p[4 + 6 * k])), doubleArrayOf(p[5 + 6 * k], p[6 + 6 * k], p[7 + 6 * k]))
                for (i in ob.first.indices) {
                    project(lens, pose, ob.first[i][0], ob.first[i][1], 0.0, tmp)
                    out[o++] = tmp[0] - ob.second[i][0]; out[o++] = tmp[1] - ob.second[i][1]
                }
            }
            return out
        }
        // A board seen nearly straight down can't tell a longer lens from a higher camera, so the
        // phone's own focal length is kept whenever it sent one.
        val fixed = BooleanArray(p0.size).also { it[0] = focalGuess != null; it[1] = fixLens }
        val p = levenbergMarquardt(p0, fixed, ::residuals, 60)
        f = p[0]
        val lens = Lens(f, cx, cy, if (fixLens) 0.0 else p[1])
        val out = MutableList<Pose?>(found.size) { null }
        val rms = MutableList(found.size) { Double.NaN }
        used.forEachIndexed { k, v ->
            val pose = Pose(Geo.rodrigues(doubleArrayOf(p[2 + 6 * k], p[3 + 6 * k], p[4 + 6 * k])), doubleArrayOf(p[5 + 6 * k], p[6 + 6 * k], p[7 + 6 * k]))
            out[v] = pose
            val ob = obs[v]
            var s = 0.0
            for (i in ob.first.indices) {
                project(lens, pose, ob.first[i][0], ob.first[i][1], 0.0, tmp)
                s += (tmp[0] - ob.second[i][0]).let { it * it } + (tmp[1] - ob.second[i][1]).let { it * it }
            }
            rms[v] = sqrt(s / ob.first.size)
        }
        return Solved(lens, out, rms)
    }

    /** Estimates the focal length from the slant of the photos, with the lens centred. */
    internal fun focalFromHomographies(hs: List<DoubleArray?>, cx: Double, cy: Double, size: Double): Double? {
        val est = ArrayList<Double>()
        for (h0 in hs) {
            if (h0 == null) continue
            val h = Geo.mul3(doubleArrayOf(1.0, 0.0, -cx, 0.0, 1.0, -cy, 0.0, 0.0, 1.0), h0)
            val h11 = h[0]; val h12 = h[1]; val h21 = h[3]; val h22 = h[4]; val h31 = h[6]; val h32 = h[7]
            val cands = ArrayList<Double>()
            if (abs(h31 * h32) > 1e-12) cands.add(-(h11 * h12 + h21 * h22) / (h31 * h32))
            val den = h31 * h31 - h32 * h32
            if (abs(den) > 1e-12) cands.add(-((h11 * h11 + h21 * h21) - (h12 * h12 + h22 * h22)) / den)
            for (f2 in cands) if (f2 > 0) { val f = sqrt(f2); if (f > 0.3 * size && f < 3 * size) est.add(f) }
        }
        if (est.isEmpty()) return null
        return est.sorted()[est.size / 2]
    }

    internal fun poseFromHomography(h: DoubleArray, f: Double, cx: Double, cy: Double): Pose? {
        val kinv = doubleArrayOf(1 / f, 0.0, -cx / f, 0.0, 1 / f, -cy / f, 0.0, 0.0, 1.0)
        val b = Geo.mul3(kinv, h)
        val n1 = sqrt(b[0] * b[0] + b[3] * b[3] + b[6] * b[6]); val n2 = sqrt(b[1] * b[1] + b[4] * b[4] + b[7] * b[7])
        var s = 2 / (n1 + n2)
        // The board must be in front of the camera.
        if (b[8] * s < 0) s = -s
        val r1 = doubleArrayOf(b[0] * s, b[3] * s, b[6] * s); val r2 = doubleArrayOf(b[1] * s, b[4] * s, b[7] * s)
        val r3 = doubleArrayOf(r1[1] * r2[2] - r1[2] * r2[1], r1[2] * r2[0] - r1[0] * r2[2], r1[0] * r2[1] - r1[1] * r2[0])
        val r = Geo.orthonormalise(doubleArrayOf(r1[0], r2[0], r3[0], r1[1], r2[1], r3[1], r1[2], r2[2], r3[2]))
        return Pose(r, doubleArrayOf(b[2] * s, b[5] * s, b[8] * s))
    }

    /** Damped least squares with a numerical Jacobian. Parameters marked in [fixed] don't move. */
    fun levenbergMarquardt(p0: DoubleArray, fixed: BooleanArray, res: (DoubleArray) -> DoubleArray, iters: Int): DoubleArray {
        var p = p0.copyOf()
        var r = res(p)
        var cost = r.sumOf { it * it }
        var lambda = 1e-3
        val free = p.indices.filter { !fixed[it] }
        val n = free.size
        for (it in 0 until iters) {
            val jac = Array(n) { DoubleArray(r.size) }
            for ((k, i) in free.withIndex()) {
                val step = 1e-6 * max(1.0, abs(p[i]))
                val q = p.copyOf(); q[i] += step
                val rq = res(q)
                for (j in r.indices) jac[k][j] = (rq[j] - r[j]) / step
            }
            val jtj = DoubleArray(n * n); val jtr = DoubleArray(n)
            for (a in 0 until n) {
                for (b in a until n) { var s = 0.0; val ja = jac[a]; val jb = jac[b]; for (j in r.indices) s += ja[j] * jb[j]; jtj[a * n + b] = s; jtj[b * n + a] = s }
                var s = 0.0; val ja = jac[a]; for (j in r.indices) s += ja[j] * r[j]; jtr[a] = -s
            }
            var improved = false
            for (tries in 0 until 10) {
                val m = jtj.copyOf()
                for (a in 0 until n) m[a * n + a] += lambda * (jtj[a * n + a] + 1e-9)
                val d = Geo.solve(m, jtr, n) ?: break
                val q = p.copyOf()
                for ((k, i) in free.withIndex()) q[i] += d[k]
                val rq = res(q)
                val c = rq.sumOf { it * it }
                if (c < cost) {
                    val gain = (cost - c) / cost
                    p = q; r = rq; cost = c; lambda = max(lambda / 3, 1e-9); improved = true
                    if (gain < 1e-10) return p
                    break
                } else lambda *= 4
            }
            if (!improved) break
        }
        return p
    }
}
