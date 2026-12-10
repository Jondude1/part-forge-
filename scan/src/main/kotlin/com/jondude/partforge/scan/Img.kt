package com.jondude.partforge.scan

import kotlin.math.max
import kotlin.math.min

/** A colour photo as packed 0xAARRGGBB pixels, row by row from the top left. */
class Rgb(val w: Int, val h: Int, val px: IntArray) {
    init { require(px.size == w * h) { "pixel count ${px.size} doesn't match ${w}x$h" } }

    /** Brightness, 0 to 255. */
    fun gray(): Gray {
        val g = FloatArray(w * h)
        for (i in g.indices) {
            val c = px[i]
            g[i] = 0.299f * ((c shr 16) and 255) + 0.587f * ((c shr 8) and 255) + 0.114f * (c and 255)
        }
        return Gray(w, h, g)
    }

    /** A copy shrunk by a whole [factor], each pixel the average of the block it covers. */
    fun shrink(factor: Int): Rgb {
        if (factor <= 1) return this
        val nw = w / factor; val nh = h / factor
        val out = IntArray(nw * nh)
        val n = factor * factor
        for (y in 0 until nh) for (x in 0 until nw) {
            var r = 0; var g = 0; var b = 0
            for (dy in 0 until factor) {
                val row = (y * factor + dy) * w + x * factor
                for (dx in 0 until factor) { val c = px[row + dx]; r += (c shr 16) and 255; g += (c shr 8) and 255; b += c and 255 }
            }
            out[y * nw + x] = (0xFF shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
        }
        return Rgb(nw, nh, out)
    }
}

/** A gray image with float pixels. */
class Gray(val w: Int, val h: Int, val v: FloatArray) {
    operator fun get(x: Int, y: Int): Float = v[y * w + x]

    /** The value at a point between pixels (pixel centres at whole numbers), clamped at the edges. */
    fun sample(x: Double, y: Double): Double {
        val xc = x.coerceIn(0.0, w - 1.001); val yc = y.coerceIn(0.0, h - 1.001)
        val x0 = xc.toInt(); val y0 = yc.toInt()
        val fx = xc - x0; val fy = yc - y0
        val i = y0 * w + x0
        val a = v[i]; val b = v[i + 1]; val c = v[i + w]; val d = v[i + w + 1]
        return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy
    }

    /** Box blur with a (2r+1) square window, through a summed-area table. */
    fun boxBlur(r: Int): Gray {
        val s = Integral(this)
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) out[y * w + x] = s.mean(x - r, y - r, x + r, y + r).toFloat()
        return Gray(w, h, out)
    }
}

/** Summed-area table for fast window means. */
class Integral(g: Gray) {
    private val w = g.w; private val h = g.h
    private val s = DoubleArray((g.w + 1) * (g.h + 1))
    init {
        for (y in 0 until h) {
            var row = 0.0
            for (x in 0 until w) {
                row += g.v[y * w + x]
                s[(y + 1) * (w + 1) + x + 1] = s[y * (w + 1) + x + 1] + row
            }
        }
    }
    /** Mean over the clamped rectangle from (x0, y0) to (x1, y1), both ends included. */
    fun mean(x0: Int, y0: Int, x1: Int, y1: Int): Double {
        val a = max(0, x0); val b = max(0, y0); val c = min(w - 1, x1); val d = min(h - 1, y1)
        val n = (c - a + 1) * (d - b + 1)
        if (n <= 0) return 0.0
        val sum = s[(d + 1) * (w + 1) + c + 1] - s[b * (w + 1) + c + 1] - s[(d + 1) * (w + 1) + a] + s[b * (w + 1) + a]
        return sum / n
    }
}
