package com.jondude.partforge.measure

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Turns a photo into a flat, true-to-scale drawing. Jon puts a card (or a sheet of paper) flat next
 * to the object and taps its four corners; the homography from those corners maps any tapped point
 * on the same flat surface to millimeters. Only things lying in that plane measure exactly.
 */
class Homography private constructor(private val h: DoubleArray) {

    fun map(x: Double, y: Double): Pair<Double, Double> {
        val w = h[6] * x + h[7] * y + h[8]
        return Pair((h[0] * x + h[1] * y + h[2]) / w, (h[3] * x + h[4] * y + h[5]) / w)
    }

    fun distance(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        val p = map(a.first, a.second)
        val q = map(b.first, b.second)
        return hypot(p.first - q.first, p.second - q.second)
    }

    companion object {
        /**
         * The map from four image points to four plane points (in order, e.g. the card's corners
         * clockwise from top left). Returns null when the points are degenerate (three in a line).
         */
        fun fromPoints(src: List<Pair<Double, Double>>, dst: List<Pair<Double, Double>>): Homography? {
            require(src.size == 4 && dst.size == 4) { "four points each" }
            // Solve the 8x8 system A·h = b with h33 = 1 (direct linear transform).
            val a = Array(8) { DoubleArray(9) }
            for (i in 0 until 4) {
                val (x, y) = src[i]
                val (u, v) = dst[i]
                a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
                a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
            }
            val sol = solve(a) ?: return null
            val h = DoubleArray(9)
            for (i in 0 until 8) h[i] = sol[i]
            h[8] = 1.0
            if (h.any { it.isNaN() || it.isInfinite() }) return null
            return Homography(h)
        }

        /** Gauss-Jordan elimination with partial pivoting on an augmented n×(n+1) matrix. */
        private fun solve(m: Array<DoubleArray>): DoubleArray? {
            val n = m.size
            for (col in 0 until n) {
                var piv = col
                for (r in col + 1 until n) if (abs(m[r][col]) > abs(m[piv][col])) piv = r
                if (abs(m[piv][col]) < 1e-12) return null
                val t = m[col]; m[col] = m[piv]; m[piv] = t
                val d = m[col][col]
                for (c in col..n) m[col][c] /= d
                for (r in 0 until n) if (r != col) {
                    val f = m[r][col]
                    if (f != 0.0) for (c in col..n) m[r][c] -= f * m[col][c]
                }
            }
            return DoubleArray(n) { m[it][n] }
        }

        /**
         * The circle through three points: (centerX, centerY, radius), or null if they're in a line.
         * Used to measure a hole or a round part from three taps on its edge.
         */
        fun circle(p1: Pair<Double, Double>, p2: Pair<Double, Double>, p3: Pair<Double, Double>): Triple<Double, Double, Double>? {
            val (ax, ay) = p1; val (bx, by) = p2; val (cx, cy) = p3
            val d = 2 * (ax * (by - cy) + bx * (cy - ay) + cx * (ay - by))
            if (abs(d) < 1e-9) return null
            val a2 = ax * ax + ay * ay; val b2 = bx * bx + by * by; val c2 = cx * cx + cy * cy
            val ux = (a2 * (by - cy) + b2 * (cy - ay) + c2 * (ay - by)) / d
            val uy = (a2 * (cx - bx) + b2 * (ax - cx) + c2 * (bx - ax)) / d
            return Triple(ux, uy, sqrt((ax - ux) * (ax - ux) + (ay - uy) * (ay - uy)))
        }
    }
}

/** Flat things of known size that make a good scale reference in a photo. */
enum class Reference(val label: String, val widthMm: Double, val heightMm: Double) {
    CARD("Credit or ID card", 85.60, 53.98),
    LETTER("US Letter paper", 215.9, 279.4),
    A4("A4 paper", 210.0, 297.0),
    CUSTOM("Something I measured", 100.0, 100.0);

    /** Corners clockwise from top left, for a reference lying either way round. */
    fun corners(w: Double = widthMm, h: Double = heightMm, landscape: Boolean): List<Pair<Double, Double>> {
        val (ww, hh) = if (landscape == (w >= h)) w to h else h to w
        return listOf(0.0 to 0.0, ww to 0.0, ww to hh, 0.0 to hh)
    }
}
