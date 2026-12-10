package com.jondude.partforge.scan

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Turns a field of signed distances into a closed triangle mesh, and writes STL files. */
object Mesh {
    /**
     * Surface nets: one vertex inside each grid cell the surface passes through, placed at the
     * average of where the surface crosses that cell's edges, and one square face for each grid
     * edge the surface crosses. Values below zero are inside. The grid's border counts as outside,
     * so the mesh is always closed.
     */
    // The 12 edges of a grid cell, as pairs of corners (corner bits: x = 1, y = 2, z = 4).
    private val CELL_EDGES = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 0, 2, 1, 3, 4, 6, 5, 7, 0, 4, 1, 5, 2, 6, 3, 7)

    /** How many separate groups the corners with [inside] == [want] form, joined along cell edges. */
    private fun groups(inside: BooleanArray, want: Boolean): Int {
        val parent = IntArray(8) { it }
        fun find(x: Int): Int { var r = x; while (parent[r] != r) r = parent[r]; return r }
        for (e in 0 until 12) {
            val a = CELL_EDGES[e * 2]; val b = CELL_EDGES[e * 2 + 1]
            if (inside[a] == want && inside[b] == want) parent[find(a)] = find(b)
        }
        var g = 0
        for (c in 0 until 8) if (inside[c] == want && find(c) == c) g++
        return g
    }

    /**
     * Surface nets puts one vertex in each cell, so a cell whose inside corners (or outside
     * corners) form two separate groups would join two sheets of surface at one point, and the
     * mesh would not be a clean closed skin. This nudges the nearest-to-zero corner of each such
     * cell across, which moves the surface by at most one grid step there.
     */
    fun makeSimple(field: FloatArray, n: IntArray): Int {
        val nx = n[0]; val ny = n[1]; val nz = n[2]
        var changed = 0
        val inside = BooleanArray(8)
        val idx = IntArray(8)
        for (pass in 0 until 8) {
            var here = 0
            for (k in 1 until nz - 2) for (j in 1 until ny - 2) for (i in 1 until nx - 2) {
                var cnt = 0
                for (c in 0 until 8) {
                    idx[c] = ((k + (c shr 2 and 1)) * ny + j + (c shr 1 and 1)) * nx + i + (c and 1)
                    inside[c] = field[idx[c]] < 0; if (inside[c]) cnt++
                }
                if (cnt < 2 || cnt > 6) continue
                val gi = groups(inside, true); val go = groups(inside, false)
                if (gi <= 1 && go <= 1) continue
                // Fill the gap between inside groups, or open the gap between outside groups.
                val fill = gi > 1
                var best = -1; var bv = Float.MAX_VALUE
                for (c in 0 until 8) if (inside[c] != fill) { val v = kotlin.math.abs(field[idx[c]]); if (v < bv) { bv = v; best = c } }
                field[idx[best]] = if (fill) -1e-4f else 1e-4f
                here++
            }
            changed += here
            if (here == 0) break
        }
        return changed
    }

    fun surfaceNets(field: FloatArray, n: IntArray, lo: DoubleArray, step: Double): FloatArray {
        val nx = n[0]; val ny = n[1]; val nz = n[2]
        fun value(i: Int, j: Int, k: Int): Float =
            if (i <= 0 || j <= 0 || k <= 0 || i >= nx - 1 || j >= ny - 1 || k >= nz - 1) 1f
            else field[(k * ny + j) * nx + i]
        // Cells are indexed by their lowest corner: cell (i, j, k) spans nodes i..i+1 etc.
        val cx = nx - 1; val cy = ny - 1; val cz = nz - 1
        val vert = IntArray(cx * cy * cz) { -1 }
        val pos = ArrayList<Float>()
        val corner = FloatArray(8)
        for (k in 0 until cz) for (j in 0 until cy) for (i in 0 until cx) {
            var inside = 0
            for (c in 0 until 8) { corner[c] = value(i + (c and 1), j + ((c shr 1) and 1), k + ((c shr 2) and 1)); if (corner[c] < 0) inside++ }
            if (inside == 0 || inside == 8) continue
            var sx = 0.0; var sy = 0.0; var sz = 0.0; var cnt = 0
            for (a in 0 until 8) for (bit in 0..2) {
                val b = a or (1 shl bit)
                if (b == a) continue
                val va = corner[a]; val vb = corner[b]
                if ((va < 0) == (vb < 0)) continue
                val t = va / (va - vb)
                val ax = (a and 1).toDouble(); val ay = ((a shr 1) and 1).toDouble(); val az = ((a shr 2) and 1).toDouble()
                val bx = (b and 1).toDouble(); val by = ((b shr 1) and 1).toDouble(); val bz = ((b shr 2) and 1).toDouble()
                sx += ax + t * (bx - ax); sy += ay + t * (by - ay); sz += az + t * (bz - az); cnt++
            }
            vert[(k * cy + j) * cx + i] = pos.size / 3
            pos.add((lo[0] + (i + sx / cnt) * step).toFloat()); pos.add((lo[1] + (j + sy / cnt) * step).toFloat()); pos.add((lo[2] + (k + sz / cnt) * step).toFloat())
        }
        val tris = ArrayList<Float>()
        fun v(i: Int, j: Int, k: Int) = vert[(k * cy + j) * cx + i]
        fun quad(a: Int, b: Int, c: Int, d: Int, flip: Boolean) {
            if (a < 0 || b < 0 || c < 0 || d < 0) return
            val o = if (flip) intArrayOf(a, d, c, b) else intArrayOf(a, b, c, d)
            for (idx in intArrayOf(o[0], o[1], o[2], o[0], o[2], o[3])) { tris.add(pos[idx * 3]); tris.add(pos[idx * 3 + 1]); tris.add(pos[idx * 3 + 2]) }
        }
        // Each crossed edge between node (i,j,k) and its neighbour along one axis makes a face from
        // the four cells around that edge, wound so it faces from inside to outside.
        for (k in 1 until nz - 1) for (j in 1 until ny - 1) for (i in 1 until nx - 1) {
            val here = value(i, j, k) < 0
            if (here != (value(i + 1, j, k) < 0)) quad(v(i, j - 1, k - 1), v(i, j, k - 1), v(i, j, k), v(i, j - 1, k), !here)
            if (here != (value(i, j + 1, k) < 0)) quad(v(i - 1, j, k - 1), v(i - 1, j, k), v(i, j, k), v(i, j, k - 1), !here)
            if (here != (value(i, j, k + 1) < 0)) quad(v(i - 1, j - 1, k), v(i, j - 1, k), v(i, j, k), v(i - 1, j, k), !here)
        }
        return FloatArray(tris.size) { tris[it] }
    }

    /** Volume enclosed by the triangles (positive when they face outward), in cubic millimeters. */
    fun volume(t: FloatArray): Double {
        var v = 0.0
        for (i in t.indices step 9) {
            val ax = t[i].toDouble(); val ay = t[i + 1].toDouble(); val az = t[i + 2].toDouble()
            val bx = t[i + 3].toDouble(); val by = t[i + 4].toDouble(); val bz = t[i + 5].toDouble()
            val cx = t[i + 6].toDouble(); val cy = t[i + 7].toDouble(); val cz = t[i + 8].toDouble()
            v += ax * (by * cz - bz * cy) - ay * (bx * cz - bz * cx) + az * (bx * cy - by * cx)
        }
        return v / 6
    }

    /** A binary STL file of the triangles. */
    fun stl(t: FloatArray, name: String = "PartForge scan"): ByteArray {
        val count = t.size / 9
        val buf = ByteBuffer.allocate(84 + 50 * count).order(ByteOrder.LITTLE_ENDIAN)
        val head = name.toByteArray(Charsets.US_ASCII).copyOf(80)
        buf.put(head); buf.putInt(count)
        for (i in 0 until count) {
            val o = i * 9
            val ux = t[o + 3] - t[o]; val uy = t[o + 4] - t[o + 1]; val uz = t[o + 5] - t[o + 2]
            val vx = t[o + 6] - t[o]; val vy = t[o + 7] - t[o + 1]; val vz = t[o + 8] - t[o + 2]
            var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            if (l > 0) { nx /= l; ny /= l; nz /= l }
            buf.putFloat(nx); buf.putFloat(ny); buf.putFloat(nz)
            for (k in 0 until 9) buf.putFloat(t[o + k])
            buf.putShort(0)
        }
        return buf.array()
    }
}
