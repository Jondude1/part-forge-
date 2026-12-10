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
