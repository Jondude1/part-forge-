package com.jondude.partforge.scan

import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.util.Random
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** Makes believable photos of the printed board, with a known camera, for the tests. */
object Synth {
    const val PPM = 8.0 // texture pixels per millimeter

    val texture: Array<FloatArray> by lazy { renderBoard() }
    private val texW = (Board.PAGE_W * PPM).toInt()
    private val texH = (Board.PAGE_H * PPM).toInt()

    private fun renderBoard(): Array<FloatArray> {
        val img = BufferedImage(texW, texH, BufferedImage.TYPE_BYTE_GRAY)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = Color.WHITE; g.fillRect(0, 0, texW, texH)
        val s = PPM
        fun col(v: Double) = (v * 255).toInt().coerceIn(0, 255).let { Color(it, it, it) }
        Board.draw(object : Board.Painter {
            override fun rect(x: Double, y: Double, w: Double, h: Double, gray: Double) { g.color = col(gray); g.fill(Rectangle2D.Double(x * s, y * s, w * s, h * s)) }
            override fun line(x1: Double, y1: Double, x2: Double, y2: Double, width: Double, gray: Double) {
                g.color = col(gray); g.stroke = BasicStroke((width * s).toFloat()); g.draw(Line2D.Double(x1 * s, y1 * s, x2 * s, y2 * s))
            }
            override fun circle(cx: Double, cy: Double, r: Double, width: Double, gray: Double) {
                g.color = col(gray); g.stroke = BasicStroke((width * s).toFloat()); g.draw(Ellipse2D.Double((cx - r) * s, (cy - r) * s, 2 * r * s, 2 * r * s))
            }
            override fun text(x: Double, y: Double, size: Double, gray: Double, text: String, center: Boolean) {
                g.color = col(gray); g.font = Font(Font.SANS_SERIF, Font.PLAIN, (size * s).toInt().coerceAtLeast(1))
                val w = if (center) g.fontMetrics.stringWidth(text) / 2.0 else 0.0
                g.drawString(text, (x * s - w).toFloat(), (y * s).toFloat())
            }
        })
        g.dispose()
        val r = img.raster
        return Array(texH) { y -> FloatArray(texW) { x -> r.getSample(x, y, 0) / 255f } }
    }

    /** Board brightness at board mm (y up); off the page is a dark wooden table. */
    fun board(x: Double, y: Double): Double {
        val u = Board.px(x) * PPM - 0.5; val v = Board.py(y) * PPM - 0.5
        if (u < 0 || v < 0 || u >= texW - 1 || v >= texH - 1) return 0.35 + 0.05 * sin(x * 0.13) * cos(y * 0.07)
        val x0 = floor(u).toInt(); val y0 = floor(v).toInt(); val fx = u - x0; val fy = v - y0
        val t = texture
        return (t[y0][x0] * (1 - fx) + t[y0][x0 + 1] * fx) * (1 - fy) + (t[y0 + 1][x0] * (1 - fx) + t[y0 + 1][x0 + 1] * fx) * fy
    }

    /** A solid sitting on the board: returns the hit distance along the ray, or null. */
    fun interface Solid { fun hit(o: DoubleArray, d: DoubleArray): Double? }

    /** Upright box centred at (cx, cy), sides a × b, height h, turned by [turn] degrees. */
    fun box(cx: Double, cy: Double, a: Double, b: Double, h: Double, turn: Double = 0.0) = Solid { o, d ->
        val c = cos(Math.toRadians(-turn)); val s = sin(Math.toRadians(-turn))
        val ox = (o[0] - cx) * c - (o[1] - cy) * s; val oy = (o[0] - cx) * s + (o[1] - cy) * c
        val dx = d[0] * c - d[1] * s; val dy = d[0] * s + d[1] * c
        slab(doubleArrayOf(ox, oy, o[2]), doubleArrayOf(dx, dy, d[2]), doubleArrayOf(-a / 2, -b / 2, 0.0), doubleArrayOf(a / 2, b / 2, h))
    }

    /** Upright cylinder of radius r and height h. */
    fun cylinder(cx: Double, cy: Double, r: Double, h: Double) = Solid { o, d ->
        val ox = o[0] - cx; val oy = o[1] - cy
        var best: Double? = null
        val a = d[0] * d[0] + d[1] * d[1]
        if (a > 1e-12) {
            val b = 2 * (ox * d[0] + oy * d[1]); val c = ox * ox + oy * oy - r * r
            val disc = b * b - 4 * a * c
            if (disc >= 0) {
                val t = (-b - sqrt(disc)) / (2 * a)
                val z = o[2] + t * d[2]
                if (t > 0 && z in 0.0..h) best = t
            }
        }
        if (d[2] < 0) {
            val t = (h - o[2]) / d[2]; val x = ox + t * d[0]; val y = oy + t * d[1]
            if (t > 0 && x * x + y * y <= r * r && (best == null || t < best)) best = t
        }
        best
    }

    private fun slab(o: DoubleArray, d: DoubleArray, lo: DoubleArray, hi: DoubleArray): Double? {
        var t0 = -1e18; var t1 = 1e18
        for (i in 0..2) {
            if (kotlin.math.abs(d[i]) < 1e-12) { if (o[i] < lo[i] || o[i] > hi[i]) return null; continue }
            var a = (lo[i] - o[i]) / d[i]; var b = (hi[i] - o[i]) / d[i]
            if (a > b) { val t = a; a = b; b = t }
            if (a > t0) t0 = a; if (b < t1) t1 = b
            if (t0 > t1) return null
        }
        return if (t0 > 0) t0 else null
    }

    /** A part made of [parts] (in its own millimeters, base at z = 0) set on the board as a scan step says. */
    fun placed(parts: List<Solid>, rest: Scan.Rest, turn: Double, tx: Double, ty: Double, size: DoubleArray, centre: DoubleArray) = Solid { o, d ->
        // rest point = Rz(turn) · F · (P - centre) + (tx, ty, lift)
        val f = rest.matrix; val lift = rest.lift(size)
        val c = cos(Math.toRadians(turn)); val s = sin(Math.toRadians(turn))
        fun toPart(x: DoubleArray, isDir: Boolean): DoubleArray {
            var ax = x[0]; var ay = x[1]; var az = x[2]
            if (!isDir) { ax -= tx; ay -= ty; az -= lift }
            val bx = ax * c + ay * s; val by = -ax * s + ay * c
            val px = f[0] * bx + f[3] * by + f[6] * az; val py = f[1] * bx + f[4] * by + f[7] * az; val pz = f[2] * bx + f[5] * by + f[8] * az
            return if (isDir) doubleArrayOf(px, py, pz) else doubleArrayOf(px + centre[0], py + centre[1], pz + centre[2])
        }
        val po = toPart(o, false); val pd = toPart(d, true)
        parts.mapNotNull { it.hit(po, pd) }.minOrNull()
    }

    /** A camera at [centre] (board mm) looking at [target], with the image's top toward [up]. */
    fun lookAt(centre: DoubleArray, target: DoubleArray, up: DoubleArray = doubleArrayOf(0.0, 1.0, 0.0)): Pose {
        val z = norm(sub(target, centre))
        var x = norm(cross(z, up))
        if (x.all { it.isNaN() }) x = doubleArrayOf(1.0, 0.0, 0.0)
        val y = cross(z, x)
        // Image y runs down, so camera y is the cross of z and x.
        val r = doubleArrayOf(x[0], x[1], x[2], y[0], y[1], y[2], z[0], z[1], z[2])
        val t = doubleArrayOf(-(r[0] * centre[0] + r[1] * centre[1] + r[2] * centre[2]), -(r[3] * centre[0] + r[4] * centre[1] + r[5] * centre[2]), -(r[6] * centre[0] + r[7] * centre[1] + r[8] * centre[2]))
        return Pose(r, t)
    }

    /** Camera above the board at [height] mm, [dist] mm out from the centre toward [azimuth] degrees, aimed at the centre. */
    fun orbit(azimuth: Double, dist: Double, height: Double, roll: Double = 0.0): Pose {
        val a = Math.toRadians(azimuth)
        val c = doubleArrayOf(dist * cos(a), dist * sin(a), height)
        val up = if (dist < 1) doubleArrayOf(cos(Math.toRadians(90 + roll)), sin(Math.toRadians(90 + roll)), 0.0)
        else doubleArrayOf(-cos(a), -sin(a), 0.0).let { b -> val rr = Math.toRadians(roll); doubleArrayOf(b[0] * cos(rr) - b[1] * sin(rr), b[0] * sin(rr) + b[1] * cos(rr), 0.0) }
        return lookAt(c, doubleArrayOf(0.0, 0.0, 0.0), up)
    }

    /** Renders a photo: gray 0..255, with 2×2 supersampling, optional distortion, blur-free, and noise. */
    fun photo(lens: Lens, pose: Pose, w: Int, h: Int, solids: List<Solid> = emptyList(), noise: Double = 2.0, seed: Long = 1, light: Double = 1.0, objectGray: Double = 0.15): Gray =
        colour(lens, pose, w, h, solids, noise, seed, light, doubleArrayOf(objectGray, objectGray, objectGray)).gray()

    /** The same photo in colour; the part is [part] (r, g, b from 0 to 1) with simple shading by its surface. */
    fun colour(lens: Lens, pose: Pose, w: Int, h: Int, solids: List<Solid> = emptyList(), noise: Double = 2.0, seed: Long = 1, light: Double = 1.0, part: DoubleArray = doubleArrayOf(0.15, 0.15, 0.15)): Rgb {
        val out = IntArray(w * h)
        val rnd = Random(seed)
        val c = pose.centre
        val r = pose.r
        for (py in 0 until h) for (px in 0 until w) {
            var sr = 0.0; var sg = 0.0; var sb = 0.0
            for (sy in 0..1) for (sx in 0..1) {
                val u = px + (sx + 0.5) / 2 - 0.5; val v = py + (sy + 0.5) / 2 - 0.5
                var a = (u - lens.cx) / lens.f; var b = (v - lens.cy) / lens.f
                if (lens.k1 != 0.0) { val a0 = a; val b0 = b; repeat(8) { val d = 1 + lens.k1 * (a * a + b * b); a = a0 / d; b = b0 / d } }
                // Ray in board coordinates: Rᵀ·(a, b, 1).
                val d = doubleArrayOf(r[0] * a + r[3] * b + r[6], r[1] * a + r[4] * b + r[7], r[2] * a + r[5] * b + r[8])
                var tBest = if (d[2] < 0) -c[2] / d[2] else Double.MAX_VALUE
                var hitSolid = false
                for (s in solids) { val t = s.hit(c, d); if (t != null && t < tBest) { tBest = t; hitSolid = true } }
                if (hitSolid) { sr += part[0]; sg += part[1]; sb += part[2] }
                else { val v = if (tBest == Double.MAX_VALUE) 0.3 else board(c[0] + tBest * d[0], c[1] + tBest * d[1]); sr += v; sg += v; sb += v * 0.97 }
            }
            val shade = light * (0.92 + 0.08 * (1 - (px.toDouble() / w)))
            val n = rnd.nextGaussian() * noise
            fun ch(v: Double) = (v / 4 * 235 * shade + 10 + n).toInt().coerceIn(0, 255)
            out[py * w + px] = (0xFF shl 24) or (ch(sr) shl 16) or (ch(sg) shl 8) or ch(sb)
        }
        return Rgb(w, h, out)
    }

    private fun sub(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[0] - b[0], a[1] - b[1], a[2] - b[2])
    private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
    private fun norm(a: DoubleArray): DoubleArray { val n = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]); return doubleArrayOf(a[0] / n, a[1] / n, a[2] / n) }
}
