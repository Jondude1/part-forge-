package com.jondude.partforge.scan

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Small dense linear algebra for the camera maths. Matrices are row-major DoubleArrays. */
object Geo {
    /** Solves A x = b for a square A (n×n) by Gaussian elimination with partial pivoting, or null. */
    fun solve(a0: DoubleArray, b0: DoubleArray, n: Int): DoubleArray? {
        val a = a0.copyOf(); val b = b0.copyOf()
        for (c in 0 until n) {
            var p = c
            for (r in c + 1 until n) if (abs(a[r * n + c]) > abs(a[p * n + c])) p = r
            if (abs(a[p * n + c]) < 1e-14) return null
            if (p != c) {
                for (k in 0 until n) { val t = a[c * n + k]; a[c * n + k] = a[p * n + k]; a[p * n + k] = t }
                val t = b[c]; b[c] = b[p]; b[p] = t
            }
            for (r in c + 1 until n) {
                val f = a[r * n + c] / a[c * n + c]
                if (f == 0.0) continue
                for (k in c until n) a[r * n + k] -= f * a[c * n + k]
                b[r] -= f * b[c]
            }
        }
        val x = DoubleArray(n)
        for (r in n - 1 downTo 0) {
            var s = b[r]
            for (k in r + 1 until n) s -= a[r * n + k] * x[k]
            x[r] = s / a[r * n + r]
        }
        return x
    }

    /** Eigen-decomposition of a symmetric n×n matrix by Jacobi rotations: (values, vectors as columns). */
    fun symEigen(m: DoubleArray, n: Int): Pair<DoubleArray, DoubleArray> {
        val a = m.copyOf()
        val v = DoubleArray(n * n).also { for (i in 0 until n) it[i * n + i] = 1.0 }
        repeat(100) {
            var off = 0.0
            for (p in 0 until n) for (q in p + 1 until n) off += a[p * n + q] * a[p * n + q]
            if (off < 1e-24) return@repeat
            for (p in 0 until n) for (q in p + 1 until n) {
                val apq = a[p * n + q]
                if (abs(apq) < 1e-300) continue
                val theta = (a[q * n + q] - a[p * n + p]) / (2 * apq)
                val t = (if (theta >= 0) 1.0 else -1.0) / (abs(theta) + sqrt(theta * theta + 1))
                val c = 1 / sqrt(t * t + 1); val s = t * c
                for (k in 0 until n) {
                    val akp = a[k * n + p]; val akq = a[k * n + q]
                    a[k * n + p] = c * akp - s * akq; a[k * n + q] = s * akp + c * akq
                }
                for (k in 0 until n) {
                    val apk = a[p * n + k]; val aqk = a[q * n + k]
                    a[p * n + k] = c * apk - s * aqk; a[q * n + k] = s * apk + c * aqk
                }
                for (k in 0 until n) {
                    val vkp = v[k * n + p]; val vkq = v[k * n + q]
                    v[k * n + p] = c * vkp - s * vkq; v[k * n + q] = s * vkp + c * vkq
                }
            }
        }
        return DoubleArray(n) { a[it * n + it] } to v
    }

    /**
     * The homography H (3×3) taking plane points [src] to image points [dst], fitted to all pairs
     * by the normalised direct linear transform. Needs at least four pairs not all on one line.
     */
    fun homography(src: List<DoubleArray>, dst: List<DoubleArray>): DoubleArray? {
        val n = src.size
        if (n < 4 || dst.size != n) return null
        val ts = normaliser(src); val td = normaliser(dst)
        val ata = DoubleArray(81)
        val row = DoubleArray(9)
        for (i in 0 until n) {
            val x = (src[i][0] - ts[0]) * ts[2]; val y = (src[i][1] - ts[1]) * ts[2]
            val u = (dst[i][0] - td[0]) * td[2]; val v = (dst[i][1] - td[1]) * td[2]
            for (r in 0..1) {
                if (r == 0) { row[0] = x; row[1] = y; row[2] = 1.0; row[3] = 0.0; row[4] = 0.0; row[5] = 0.0; row[6] = -u * x; row[7] = -u * y; row[8] = -u }
                else { row[0] = 0.0; row[1] = 0.0; row[2] = 0.0; row[3] = x; row[4] = y; row[5] = 1.0; row[6] = -v * x; row[7] = -v * y; row[8] = -v }
                for (p in 0 until 9) for (q in 0 until 9) ata[p * 9 + q] += row[p] * row[q]
            }
        }
        val (vals, vecs) = symEigen(ata, 9)
        var k = 0
        for (i in 1 until 9) if (vals[i] < vals[k]) k = i
        val hn = DoubleArray(9) { vecs[it * 9 + k] }
        // Undo the normalisation: H = Td^-1 · Hn · Ts.
        val tsM = doubleArrayOf(ts[2], 0.0, -ts[0] * ts[2], 0.0, ts[2], -ts[1] * ts[2], 0.0, 0.0, 1.0)
        val tdInv = doubleArrayOf(1 / td[2], 0.0, td[0], 0.0, 1 / td[2], td[1], 0.0, 0.0, 1.0)
        val h = mul3(tdInv, mul3(hn, tsM))
        if (abs(h[8]) < 1e-15) return null
        val s = 1 / h[8]
        for (i in 0 until 9) h[i] *= s
        return h
    }

    /** [mean x, mean y, scale] so the points sit around the origin at an average distance of √2. */
    private fun normaliser(p: List<DoubleArray>): DoubleArray {
        var mx = 0.0; var my = 0.0
        p.forEach { mx += it[0]; my += it[1] }
        mx /= p.size; my /= p.size
        var d = 0.0
        p.forEach { d += sqrt((it[0] - mx) * (it[0] - mx) + (it[1] - my) * (it[1] - my)) }
        d /= p.size
        return doubleArrayOf(mx, my, if (d > 1e-12) sqrt(2.0) / d else 1.0)
    }

    fun mul3(a: DoubleArray, b: DoubleArray): DoubleArray {
        val c = DoubleArray(9)
        for (i in 0..2) for (j in 0..2) { var s = 0.0; for (k in 0..2) s += a[i * 3 + k] * b[k * 3 + j]; c[i * 3 + j] = s }
        return c
    }

    fun apply(h: DoubleArray, x: Double, y: Double): DoubleArray {
        val w = h[6] * x + h[7] * y + h[8]
        return doubleArrayOf((h[0] * x + h[1] * y + h[2]) / w, (h[3] * x + h[4] * y + h[5]) / w)
    }

    fun inv3(m: DoubleArray): DoubleArray? {
        val a = m[0]; val b = m[1]; val c = m[2]; val d = m[3]; val e = m[4]; val f = m[5]; val g = m[6]; val h = m[7]; val i = m[8]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        if (abs(det) < 1e-18) return null
        val k = 1 / det
        return doubleArrayOf(
            (e * i - f * h) * k, (c * h - b * i) * k, (b * f - c * e) * k,
            (f * g - d * i) * k, (a * i - c * g) * k, (c * d - a * f) * k,
            (d * h - e * g) * k, (b * g - a * h) * k, (a * e - b * d) * k,
        )
    }

    /** Rotation matrix from an axis-angle vector (Rodrigues). */
    fun rodrigues(r: DoubleArray): DoubleArray {
        val th = sqrt(r[0] * r[0] + r[1] * r[1] + r[2] * r[2])
        if (th < 1e-12) return doubleArrayOf(1.0, -r[2], r[1], r[2], 1.0, -r[0], -r[1], r[0], 1.0)
        val x = r[0] / th; val y = r[1] / th; val z = r[2] / th
        val c = cos(th); val s = sin(th); val t = 1 - c
        return doubleArrayOf(
            t * x * x + c, t * x * y - s * z, t * x * z + s * y,
            t * x * y + s * z, t * y * y + c, t * y * z - s * x,
            t * x * z - s * y, t * y * z + s * x, t * z * z + c,
        )
    }

    /** Axis-angle vector of a rotation matrix. */
    fun axisAngle(m: DoubleArray): DoubleArray {
        val tr = (m[0] + m[4] + m[8] - 1) / 2
        val th = kotlin.math.acos(tr.coerceIn(-1.0, 1.0))
        if (th < 1e-9) return doubleArrayOf(0.0, 0.0, 0.0)
        if (abs(th - Math.PI) < 1e-6) {
            // Near half a turn: take the axis from the largest diagonal entry.
            val xx = sqrt(((m[0] + 1) / 2).coerceAtLeast(0.0)); val yy = sqrt(((m[4] + 1) / 2).coerceAtLeast(0.0)); val zz = sqrt(((m[8] + 1) / 2).coerceAtLeast(0.0))
            val ax = when {
                xx >= yy && xx >= zz -> doubleArrayOf(xx, m[1] / (2 * xx), m[2] / (2 * xx))
                yy >= zz -> doubleArrayOf(m[1] / (2 * yy), yy, m[5] / (2 * yy))
                else -> doubleArrayOf(m[2] / (2 * zz), m[5] / (2 * zz), zz)
            }
            return doubleArrayOf(ax[0] * th, ax[1] * th, ax[2] * th)
        }
        val k = th / (2 * sin(th))
        return doubleArrayOf((m[7] - m[5]) * k, (m[2] - m[6]) * k, (m[3] - m[1]) * k)
    }

    /** The nearest rotation to a 3×3 matrix (polar decomposition by averaging with the inverse transpose). */
    fun orthonormalise(m0: DoubleArray): DoubleArray {
        var m = m0.copyOf()
        repeat(30) {
            val inv = inv3(m) ?: return m
            val it2 = doubleArrayOf(inv[0], inv[3], inv[6], inv[1], inv[4], inv[7], inv[2], inv[5], inv[8])
            val next = DoubleArray(9) { (m[it] + it2[it]) / 2 }
            var d = 0.0
            for (i in 0 until 9) d += abs(next[i] - m[i])
            m = next
            if (d < 1e-13) return m
        }
        return m
    }
}
