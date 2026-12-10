package com.jondude.partforge.scan

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Finds the board's square markers in a photo. Each one found comes back with its id and its four
 * corners in image pixels, in the order they were printed: top left, top right, bottom right,
 * bottom left. Corners are refined to a fraction of a pixel by fitting a line to each edge.
 */
object Markers {
    class Found(val id: Int, val corners: List<DoubleArray>) {
        val side: Double get() = (0 until 4).sumOf { i -> dist(corners[i], corners[(i + 1) % 4]) } / 4
    }

    fun detect(g: Gray): List<Found> {
        val w = g.w; val h = g.h
        val smooth = g.boxBlur(1)
        val r = max(7, min(w, h) / 50)
        val integral = Integral(smooth)
        val dark = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            dark[i] = smooth.v[i] < integral.mean(x - r, y - r, x + r, y + r) - 7.0
        }
        val label = IntArray(w * h)
        val stack = IntArray(w * h)
        var next = 0
        val found = HashMap<Int, Found>()
        val minSide = 12; val maxSide = min(w, h) / 2
        for (start in 0 until w * h) {
            if (!dark[start] || label[start] != 0) continue
            next++
            var sp = 0; stack[sp++] = start; label[start] = next
            var x0 = w; var y0 = h; var x1 = 0; var y1 = 0; var count = 0
            while (sp > 0) {
                val i = stack[--sp]
                val x = i % w; val y = i / w
                count++
                if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx; val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val j = ny * w + nx
                    if (dark[j] && label[j] == 0) { label[j] = next; stack[sp++] = j }
                }
            }
            val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
            if (max(bw, bh) < minSide || max(bw, bh) > maxSide) continue
            if (bw * 5 < bh || bh * 5 < bw) continue
            if (count < 0.25 * bw * bh) continue
            if (x0 == 0 || y0 == 0 || x1 == w - 1 || y1 == h - 1) continue
            val quad = quadOf(label, next, w, h, x0, y0, x1, y1) ?: continue
            val m = decode(g, quad) ?: continue
            val refined = refine(g, m.corners)
            val f = Found(m.id, refined)
            val old = found[m.id]
            if (old == null || f.side > old.side) found[m.id] = f
        }
        return found.values.sortedBy { it.id }
    }

    /** The four corners of the component's outline, clockwise on screen, or null if it isn't a quadrilateral. */
    private fun quadOf(label: IntArray, id: Int, w: Int, h: Int, x0: Int, y0: Int, x1: Int, y1: Int): List<DoubleArray>? {
        val pts = ArrayList<DoubleArray>()
        for (y in y0..y1) for (x in x0..x1) {
            val i = y * w + x
            if (label[i] != id) continue
            val edge = label[i - 1] != id || label[i + 1] != id || label[i - w] != id || label[i + w] != id
            if (edge) pts.add(doubleArrayOf(x.toDouble(), y.toDouble()))
        }
        val hull = hull(pts)
        if (hull.size < 4) return null
        var cx = 0.0; var cy = 0.0
        hull.forEach { cx += it[0]; cy += it[1] }
        cx /= hull.size; cy /= hull.size
        val a = hull.maxBy { (it[0] - cx) * (it[0] - cx) + (it[1] - cy) * (it[1] - cy) }
        val c = hull.maxBy { (it[0] - a[0]) * (it[0] - a[0]) + (it[1] - a[1]) * (it[1] - a[1]) }
        fun side(p: DoubleArray) = (c[0] - a[0]) * (p[1] - a[1]) - (c[1] - a[1]) * (p[0] - a[0])
        val b = hull.maxBy { side(it) }
        val d = hull.minBy { side(it) }
        if (side(b) <= 0 || side(d) >= 0) return null
        var quad = listOf(a, b, c, d)
        if (area(quad) < 0) quad = listOf(a, d, c, b)
        val ar = abs(area(quad))
        if (ar < 100) return null
        // Every outline point must lie near an edge of the quadrilateral.
        val tol = max(1.5, 0.04 * sqrt(ar))
        for (p in hull) {
            var best = Double.MAX_VALUE
            for (k in 0 until 4) best = min(best, segDist(p, quad[k], quad[(k + 1) % 4]))
            if (best > tol) return null
        }
        // Sides of a square seen at a slant still stay within a factor of four of each other.
        val sides = (0 until 4).map { dist(quad[it], quad[(it + 1) % 4]) }
        if (sides.max() > 4 * sides.min()) return null
        // Grow the pixel-centre outline by half a pixel so the corners sit on the true edge.
        return quad.map { p -> val dx = p[0] - cx; val dy = p[1] - cy; val l = hypot(dx, dy); doubleArrayOf(p[0] + 0.5 * dx / l * 1.41, p[1] + 0.5 * dy / l * 1.41) }
    }

    private class Decoded(val id: Int, val corners: List<DoubleArray>)

    private fun decode(g: Gray, q: List<DoubleArray>): Decoded? {
        val n = Board.CELLS
        val unit = listOf(doubleArrayOf(0.0, 0.0), doubleArrayOf(n.toDouble(), 0.0), doubleArrayOf(n.toDouble(), n.toDouble()), doubleArrayOf(0.0, n.toDouble()))
        val hm = Geo.homography(unit, q) ?: return null
        val cell = Array(n) { DoubleArray(n) }
        for (r in 0 until n) for (c in 0 until n) {
            var s = 0.0
            for (oy in listOf(0.35, 0.5, 0.65)) for (ox in listOf(0.35, 0.5, 0.65)) {
                val p = Geo.apply(hm, c + ox, r + oy)
                s += g.sample(p[0], p[1])
            }
            cell[r][c] = s / 9
        }
        val all = cell.flatMap { it.toList() }
        val thr = otsu(all) ?: return null
        if (all.max() - all.min() < 30) return null
        var borderBad = 0
        for (r in 0 until n) for (c in 0 until n) {
            val border = r == 0 || c == 0 || r == n - 1 || c == n - 1
            if (border && cell[r][c] > thr) borderBad++
        }
        if (borderBad > 1) return null
        val bits = Array(4) { r -> BooleanArray(4) { c -> cell[r + 1][c + 1] > thr } }
        var bestId = -1; var bestRot = 0; var bestD = 99; var second = 99
        for (rot in 0 until 4) {
            val b = rotate(bits, rot)
            for ((id, code) in Board.CODES.withIndex()) {
                var d = 0
                for (k in 0 until 16) if (b[k / 4][k % 4] != (code[k] == '1')) d++
                if (d < bestD) { second = bestD; bestD = d; bestId = id; bestRot = rot } else if (d < second) second = d
            }
        }
        if (bestD > 1 || second <= bestD) return null
        // bits rotated clockwise [rot] times reads as printed, so the printed top left is corner [rot].
        val corners = (0 until 4).map { q[(it + bestRot) % 4] }
        return Decoded(bestId, corners)
    }

    /** The 4×4 bits as they'd read after turning the marker clockwise [k] quarter turns. */
    private fun rotate(b: Array<BooleanArray>, k: Int): Array<BooleanArray> {
        var m = b
        repeat(k) { val o = m; m = Array(4) { r -> BooleanArray(4) { c -> o[c][3 - r] } } }
        return m
    }

    private fun otsu(v: List<Double>): Double? {
        val s = v.sorted()
        var best = -1.0; var thr: Double? = null
        for (i in 1 until s.size) {
            val a = s.subList(0, i); val b = s.subList(i, s.size)
            val ma = a.average(); val mb = b.average()
            val between = a.size.toDouble() * b.size * (ma - mb) * (ma - mb)
            if (between > best) { best = between; thr = (s[i - 1] + s[i]) / 2 }
        }
        return thr
    }

    /** Moves each corner onto the crossing of lines fitted along the marker's outer edges. */
    private fun refine(g: Gray, c: List<DoubleArray>): List<DoubleArray> {
        val lines = ArrayList<DoubleArray>() // [px, py, dx, dy]
        for (k in 0 until 4) {
            val a = c[k]; val b = c[(k + 1) % 4]
            val len = dist(a, b)
            val dx = (b[0] - a[0]) / len; val dy = (b[1] - a[1]) / len
            val nx = -dy; val ny = dx
            val pts = ArrayList<DoubleArray>()
            val steps = max(6, (len / 2).toInt())
            for (s in 0..steps) {
                val t = 0.12 + 0.76 * s / steps
                val px = a[0] + (b[0] - a[0]) * t; val py = a[1] + (b[1] - a[1]) * t
                // Strongest brightness change across the edge, within ±3 pixels.
                var bestO = 0.0; var bestG = 0.0
                val grads = DoubleArray(25)
                for (i in 0 until 25) {
                    val o = -3.0 + i * 0.25
                    val v1 = g.sample(px + nx * (o + 0.5), py + ny * (o + 0.5))
                    val v0 = g.sample(px + nx * (o - 0.5), py + ny * (o - 0.5))
                    grads[i] = abs(v1 - v0)
                }
                var bi = 0
                for (i in 1 until 25) if (grads[i] > grads[bi]) bi = i
                bestG = grads[bi]
                bestO = -3.0 + bi * 0.25
                if (bi in 1..23) {
                    val l = grads[bi - 1]; val m = grads[bi]; val r = grads[bi + 1]
                    val den = l - 2 * m + r
                    if (abs(den) > 1e-9) bestO += 0.25 * 0.5 * (l - r) / den
                }
                if (bestG > 10) pts.add(doubleArrayOf(px + nx * bestO, py + ny * bestO))
            }
            if (pts.size < 4) return c
            lines.add(fitLine(pts))
        }
        val out = ArrayList<DoubleArray>()
        for (k in 0 until 4) {
            val p = intersect(lines[(k + 3) % 4], lines[k]) ?: return c
            if (dist(p, c[k]) > 3.0) return c
            out.add(p)
        }
        return out
    }

    private fun fitLine(p: List<DoubleArray>): DoubleArray {
        var mx = 0.0; var my = 0.0
        p.forEach { mx += it[0]; my += it[1] }
        mx /= p.size; my /= p.size
        var sxx = 0.0; var sxy = 0.0; var syy = 0.0
        p.forEach { val dx = it[0] - mx; val dy = it[1] - my; sxx += dx * dx; sxy += dx * dy; syy += dy * dy }
        val ang = 0.5 * kotlin.math.atan2(2 * sxy, sxx - syy)
        return doubleArrayOf(mx, my, kotlin.math.cos(ang), kotlin.math.sin(ang))
    }

    private fun intersect(a: DoubleArray, b: DoubleArray): DoubleArray? {
        val den = a[2] * b[3] - a[3] * b[2]
        if (abs(den) < 1e-9) return null
        val t = ((b[0] - a[0]) * b[3] - (b[1] - a[1]) * b[2]) / den
        return doubleArrayOf(a[0] + a[2] * t, a[1] + a[3] * t)
    }

    internal fun hull(p: List<DoubleArray>): List<DoubleArray> {
        if (p.size < 3) return p
        val s = p.sortedWith(compareBy({ it[0] }, { it[1] }))
        fun cross(o: DoubleArray, a: DoubleArray, b: DoubleArray) = (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])
        val lower = ArrayList<DoubleArray>()
        for (q in s) { while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), q) <= 0) lower.removeAt(lower.size - 1); lower.add(q) }
        val upper = ArrayList<DoubleArray>()
        for (q in s.asReversed()) { while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), q) <= 0) upper.removeAt(upper.size - 1); upper.add(q) }
        lower.removeAt(lower.size - 1); upper.removeAt(upper.size - 1)
        return lower + upper
    }

    /** Signed area; positive when the points run clockwise on screen (y down). */
    private fun area(q: List<DoubleArray>): Double {
        var s = 0.0
        for (i in q.indices) { val a = q[i]; val b = q[(i + 1) % q.size]; s += a[0] * b[1] - b[0] * a[1] }
        return s / 2
    }

    private fun segDist(p: DoubleArray, a: DoubleArray, b: DoubleArray): Double {
        val dx = b[0] - a[0]; val dy = b[1] - a[1]
        val l2 = dx * dx + dy * dy
        val t = if (l2 < 1e-12) 0.0 else (((p[0] - a[0]) * dx + (p[1] - a[1]) * dy) / l2).coerceIn(0.0, 1.0)
        return hypot(p[0] - a[0] - t * dx, p[1] - a[1] - t * dy)
    }

    internal fun dist(a: DoubleArray, b: DoubleArray) = hypot(a[0] - b[0], a[1] - b[1])
}
