package com.jondude.partforge.scan

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Finds the part in a photo: every pixel inside the board's open area that is clearly darker or
 * more coloured than the paper around it. The paper's brightness is fitted as a smooth surface,
 * so uneven light across the board doesn't matter.
 */
object Silhouette {
    /** The open area that is checked, in board mm: inside the markers, clear of the check bars and the text. */
    const val AREA_X = 69.5
    const val AREA_Y = 98.5

    class Result(
        val w: Int, val h: Int,
        /** True where the part is. */
        val mask: BooleanArray,
        /** True inside the checked area (outside it nothing is known). */
        val known: BooleanArray,
        /** Whether the part reaches the edge of the checked area, so some of it may be cut off. */
        val touchesEdge: Boolean,
        val pixels: Int,
    )

    fun find(img: Rgb, lens: Lens, pose: Pose, darker: Double = 0.62, chroma: Double = 0.14): Result {
        val w = img.w; val h = img.h
        // The checked area's outline in the photo.
        val poly = listOf(-AREA_X to -AREA_Y, AREA_X to -AREA_Y, AREA_X to AREA_Y, -AREA_X to AREA_Y).map { (x, y) -> Camera.project(lens, pose, x, y, 0.0) }
        val known = BooleanArray(w * h)
        var minY = h; var maxY = 0
        for (p in poly) { minY = min(minY, p[1].toInt()); maxY = max(maxY, p[1].toInt() + 1) }
        minY = minY.coerceIn(0, h - 1); maxY = maxY.coerceIn(0, h - 1)
        for (y in minY..maxY) {
            val xs = ArrayList<Double>()
            for (i in 0 until 4) {
                val a = poly[i]; val b = poly[(i + 1) % 4]
                if ((a[1] <= y && b[1] > y) || (b[1] <= y && a[1] > y)) xs.add(a[0] + (y - a[1]) / (b[1] - a[1]) * (b[0] - a[0]))
            }
            xs.sort()
            var k = 0
            while (k + 1 < xs.size) {
                for (x in max(0, kotlin.math.ceil(xs[k]).toInt())..min(w - 1, kotlin.math.floor(xs[k + 1]).toInt())) known[y * w + x] = true
                k += 2
            }
        }
        val lum = FloatArray(w * h); val chr = FloatArray(w * h)
        for (i in 0 until w * h) {
            val c = img.px[i]
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            lum[i] = 0.299f * r + 0.587f * g + 0.114f * b
            chr[i] = (max(r, max(g, b)) - min(r, min(g, b))).toFloat()
        }
        val paper = fitPaper(lum, known, w, h)
        val raw = BooleanArray(w * h)
        for (i in 0 until w * h) if (known[i]) {
            val p = paper[i]
            raw[i] = lum[i] < darker * p || chr[i] > chroma * p
        }
        // Smooth away speckle: close then open with a small square.
        val cleaned = open(close(raw, w, h, 2), w, h, 2)
        // Keep the biggest piece (a part is one piece), then fill small holes in it.
        val lab = IntArray(w * h) { -1 }
        var bestId = -1; var bestN = 0; var id = 0
        val stack = IntArray(w * h)
        for (s in 0 until w * h) if (cleaned[s] && lab[s] < 0) {
            var sp = 0; stack[sp++] = s; lab[s] = id; var n = 0
            while (sp > 0) {
                val i = stack[--sp]; n++
                val x = i % w; val y = i / w
                if (x > 0 && cleaned[i - 1] && lab[i - 1] < 0) { lab[i - 1] = id; stack[sp++] = i - 1 }
                if (x < w - 1 && cleaned[i + 1] && lab[i + 1] < 0) { lab[i + 1] = id; stack[sp++] = i + 1 }
                if (y > 0 && cleaned[i - w] && lab[i - w] < 0) { lab[i - w] = id; stack[sp++] = i - w }
                if (y < h - 1 && cleaned[i + w] && lab[i + w] < 0) { lab[i + w] = id; stack[sp++] = i + w }
            }
            if (n > bestN) { bestN = n; bestId = id }
            id++
        }
        val mask = BooleanArray(w * h) { bestId >= 0 && lab[it] == bestId }
        fillHoles(mask, w, h, max(40, bestN / 100))
        var touches = false; var count = 0
        for (i in 0 until w * h) if (mask[i]) {
            count++
            val x = i % w; val y = i / w
            if (x == 0 || y == 0 || x == w - 1 || y == h - 1 || !known[i - 1] || !known[i + 1] || !known[i - w] || !known[i + w]) touches = true
        }
        return Result(w, h, mask, known, touches, count)
    }

    /** Fits paper brightness as a quadratic surface over the image, ignoring dark and coloured pixels. */
    private fun fitPaper(lum: FloatArray, known: BooleanArray, w: Int, h: Int): FloatArray {
        val step = max(2, min(w, h) / 200)
        val xs = ArrayList<Int>()
        for (y in 0 until h step step) for (x in 0 until w step step) if (known[y * w + x]) xs.add(y * w + x)
        // Start from the brightest half, then drop pixels well below the fit and refit.
        val sorted = xs.map { lum[it] }.sorted()
        var cut = if (sorted.isEmpty()) 0f else sorted[sorted.size / 2] * 0.8f
        var coef = DoubleArray(6).also { it[0] = (sorted.lastOrNull() ?: 200f).toDouble() }
        val sx = 2.0 / w; val sy = 2.0 / h
        for (round in 0 until 4) {
            val ata = DoubleArray(36); val atb = DoubleArray(6); val row = DoubleArray(6)
            var used = 0
            for (i in xs) {
                val x = (i % w) * sx - 1; val y = (i / w) * sy - 1
                val fit = eval(coef, x, y)
                val v = lum[i]
                if (round == 0 && v < cut) continue
                if (round > 0 && v < 0.88 * fit) continue
                row[0] = 1.0; row[1] = x; row[2] = y; row[3] = x * x; row[4] = x * y; row[5] = y * y
                for (a in 0 until 6) { for (b in 0 until 6) ata[a * 6 + b] += row[a] * row[b]; atb[a] += row[a] * v }
                used++
            }
            if (used < 20) break
            for (a in 0 until 6) ata[a * 6 + a] += 1e-6
            coef = Geo.solve(ata, atb, 6) ?: break
            cut = 0f
        }
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) out[y * w + x] = eval(coef, x * sx - 1, y * sy - 1).toFloat()
        return out
    }

    private fun eval(c: DoubleArray, x: Double, y: Double) = c[0] + c[1] * x + c[2] * y + c[3] * x * x + c[4] * x * y + c[5] * y * y

    private fun dilate(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val a = BooleanArray(w * h)
        for (y in 0 until h) { var last = -1_000_000; for (x in 0 until w) { if (m[y * w + x]) last = x; a[y * w + x] = x - last <= r }
            last = 1_000_000; for (x in w - 1 downTo 0) { if (m[y * w + x]) last = x; if (last - x <= r) a[y * w + x] = true } }
        val b = BooleanArray(w * h)
        for (x in 0 until w) { var last = -1_000_000; for (y in 0 until h) { if (a[y * w + x]) last = y; b[y * w + x] = y - last <= r }
            last = 1_000_000; for (y in h - 1 downTo 0) { if (a[y * w + x]) last = y; if (last - y <= r) b[y * w + x] = true } }
        return b
    }

    private fun erode(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val inv = BooleanArray(w * h) { !m[it] }
        val d = dilate(inv, w, h, r)
        return BooleanArray(w * h) { !d[it] }
    }

    private fun close(m: BooleanArray, w: Int, h: Int, r: Int) = erode(dilate(m, w, h, r), w, h, r)
    private fun open(m: BooleanArray, w: Int, h: Int, r: Int) = dilate(erode(m, w, h, r), w, h, r)

    /** Fills background pockets inside the part smaller than [maxArea] pixels. */
    private fun fillHoles(m: BooleanArray, w: Int, h: Int, maxArea: Int) {
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val region = ArrayList<Int>()
        for (s in 0 until w * h) if (!m[s] && !seen[s]) {
            var sp = 0; stack[sp++] = s; seen[s] = true; region.clear(); var edge = false
            while (sp > 0) {
                val i = stack[--sp]; region.add(i)
                val x = i % w; val y = i / w
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) edge = true
                if (x > 0 && !m[i - 1] && !seen[i - 1]) { seen[i - 1] = true; stack[sp++] = i - 1 }
                if (x < w - 1 && !m[i + 1] && !seen[i + 1]) { seen[i + 1] = true; stack[sp++] = i + 1 }
                if (y > 0 && !m[i - w] && !seen[i - w]) { seen[i - w] = true; stack[sp++] = i - w }
                if (y < h - 1 && !m[i + w] && !seen[i + w]) { seen[i + w] = true; stack[sp++] = i + w }
            }
            if (!edge && region.size <= maxArea) for (i in region) m[i] = true
        }
    }

    /**
     * Signed distance to the outline in pixels, sampled at pixel centres: negative inside the part,
     * positive outside. Pixel edges are treated as the boundary, so a pixel just inside reads −0.5.
     */
    fun signedDistance(mask: BooleanArray, w: Int, h: Int): FloatArray {
        val outside = edt(mask, w, h)          // distance from background pixels to the nearest part pixel
        val inside = edt(BooleanArray(w * h) { !mask[it] }, w, h)
        return FloatArray(w * h) { i -> if (mask[i]) (0.5 - sqrt(inside[i].toDouble())).toFloat() else (sqrt(outside[i].toDouble()) - 0.5).toFloat() }
    }

    /** Squared distance to the nearest true pixel (Felzenszwalb and Huttenlocher), or 1e12 if there is none. */
    private fun edt(m: BooleanArray, w: Int, h: Int): FloatArray {
        val far = 1e12f
        val f = FloatArray(w * h) { if (m[it]) 0f else far }
        val n = max(w, h)
        val d = DoubleArray(n); val z = DoubleArray(n + 1); val v = IntArray(n); val g = DoubleArray(n)
        fun pass(len: Int, get: (Int) -> Float, set: (Int, Float) -> Unit) {
            // Only pixels with a known distance make parabolas; the rest are reached through them.
            var k = -1
            for (q in 0 until len) {
                g[q] = get(q).toDouble()
                if (g[q] >= far) continue
                if (k < 0) { k = 0; v[0] = q; z[0] = Double.NEGATIVE_INFINITY; z[1] = Double.POSITIVE_INFINITY; continue }
                var s: Double
                while (true) {
                    val p = v[k]
                    s = ((g[q] + q.toDouble() * q) - (g[p] + p.toDouble() * p)) / (2.0 * (q - p))
                    if (s <= z[k] && k > 0) k-- else break
                }
                if (s <= z[k]) { v[k] = q; z[k] = Double.NEGATIVE_INFINITY; z[k + 1] = Double.POSITIVE_INFINITY; continue }
                k++; v[k] = q; z[k] = s; z[k + 1] = Double.POSITIVE_INFINITY
            }
            if (k < 0) { for (q in 0 until len) set(q, far); return }
            k = 0
            for (q in 0 until len) { while (z[k + 1] < q) k++; val p = v[k]; d[q] = (q - p).toDouble() * (q - p) + g[p] }
            for (q in 0 until len) set(q, minOf(d[q], far.toDouble()).toFloat())
        }
        for (x in 0 until w) pass(h, { f[it * w + x] }, { y, value -> f[y * w + x] = value })
        for (y in 0 until h) pass(w, { f[y * w + it] }, { x, value -> f[y * w + x] = value })
        return f
    }

    @Suppress("unused") private fun nearlyZero(a: Double) = abs(a) < 1e-12
}
