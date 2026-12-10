package com.jondude.partforge.scan

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The printed photo board: a US Letter page with twelve square markers around its edge and a plain
 * middle where the item sits. Every size here is in millimeters, measured from the middle of the
 * page, with x to the right and y toward the top of the page as printed. The same numbers draw the
 * page (for printing) and find it again in photos, so the two can't drift apart.
 *
 * The markers are ArUco 4x4 markers (ids 0 to 11): a black square with a black border one cell
 * wide and a 4x4 pattern of black and white cells inside. Their ids tell PartForge which corner of
 * the board it is looking at, so the board can be turned any way between photos.
 */
object Board {
    const val PAGE_W = 215.9
    const val PAGE_H = 279.4
    /** Marker side, border included. */
    const val MARKER = 24.0
    const val CELLS = 6
    const val CELL = MARKER / CELLS

    data class Marker(val id: Int, val cx: Double, val cy: Double) {
        /** The four corners as printed: top left, top right, bottom right, bottom left. */
        fun corners(): List<DoubleArray> {
            val h = MARKER / 2
            return listOf(
                doubleArrayOf(cx - h, cy + h), doubleArrayOf(cx + h, cy + h),
                doubleArrayOf(cx + h, cy - h), doubleArrayOf(cx - h, cy - h),
            )
        }
    }

    private const val X_EDGE = 108.0 - 20.0 - 0.05 // 87.95: centre of the side columns
    private const val Y_EDGE = 139.7 - 20.0         // 119.7: centre of the top and bottom rows

    val MARKERS: List<Marker> = listOf(
        // Top row, left to right, then down the right side, along the bottom right to left, up the left.
        Marker(0, -X_EDGE, Y_EDGE), Marker(1, 0.0, Y_EDGE), Marker(2, X_EDGE, Y_EDGE),
        Marker(3, X_EDGE, 59.0), Marker(4, X_EDGE, 0.0), Marker(5, X_EDGE, -59.0),
        Marker(6, X_EDGE, -Y_EDGE), Marker(7, 0.0, -Y_EDGE), Marker(8, -X_EDGE, -Y_EDGE),
        Marker(9, -X_EDGE, -59.0), Marker(10, -X_EDGE, 0.0), Marker(11, -X_EDGE, 59.0),
    )

    /**
     * The plain area where the item goes. Anything inside it that isn't white paper counts as the
     * item; it stops a marker's width short of the markers so their black never counts.
     */
    const val ZONE_X = 68.0
    const val ZONE_Y = 96.0

    /** The items that fit: their footprint must stay inside the zone. */
    const val MAX_HEIGHT = 120.0

    /** Length of the two printed check bars, so a print at the wrong size can be corrected. */
    const val CHECK_BAR = 100.0

    /** ArUco DICT_4X4_50 ids 0..11, the 4x4 inner cells row by row from the top, 1 = white. */
    val CODES: List<String> = listOf(
        "1011010100110010", "0000111110011010", "0011001100101101", "1001100101000110",
        "0101010010011110", "0111100111001101", "1001111000101110", "1100010011110010",
        "1111111011011010", "1100111101010110", "1111100110010001", "0001000110100111",
    )

    /** The marker with [id], or null. */
    fun marker(id: Int): Marker? = MARKERS.firstOrNull { it.id == id }

    /** Something that can draw the board: an SVG writer in tests, a PDF page on the tablet. */
    interface Painter {
        /** A filled rectangle; [gray] is 0 for black up to 1 for white. Page millimeters, y down. */
        fun rect(x: Double, y: Double, w: Double, h: Double, gray: Double)
        fun line(x1: Double, y1: Double, x2: Double, y2: Double, width: Double, gray: Double)
        fun circle(cx: Double, cy: Double, r: Double, width: Double, gray: Double)
        fun text(x: Double, y: Double, size: Double, gray: Double, text: String, center: Boolean = false)
    }

    /** Converts board millimeters (middle origin, y up) to page millimeters (top left origin, y down). */
    fun px(x: Double) = x + PAGE_W / 2
    fun py(y: Double) = PAGE_H / 2 - y

    /** Draws the whole page. Light gray guides stay pale enough to read as paper in a photo. */
    fun draw(p: Painter) {
        val guide = 0.80
        // Placement guides in the item zone: a centre cross and rings at 25 and 50 mm.
        p.line(px(-ZONE_X), py(0.0), px(ZONE_X), py(0.0), 0.25, guide)
        p.line(px(0.0), py(-ZONE_Y), px(0.0), py(ZONE_Y), 0.25, guide)
        for (r in listOf(25.0, 50.0)) p.circle(px(0.0), py(0.0), r, 0.25, guide)
        // The zone's corners.
        for (sx in listOf(-1.0, 1.0)) for (sy in listOf(-1.0, 1.0)) {
            val x = sx * ZONE_X; val y = sy * ZONE_Y
            p.line(px(x), py(y), px(x - sx * 8), py(y), 0.35, 0.65)
            p.line(px(x), py(y), px(x), py(y - sy * 8), 0.35, 0.65)
        }
        // An arrow pointing to the top of the board.
        p.line(px(0.0), py(ZONE_Y - 3), px(0.0), py(ZONE_Y - 13), 0.4, 0.6)
        p.line(px(0.0), py(ZONE_Y - 3), px(-3.0), py(ZONE_Y - 7), 0.4, 0.6)
        p.line(px(0.0), py(ZONE_Y - 3), px(3.0), py(ZONE_Y - 7), 0.4, 0.6)
        // "Front" mark: the part's front edge faces the bottom of the board in every photo.
        p.text(px(0.0), py(-ZONE_Y + 4.0), 3.0, 0.72, "FRONT OF PART FACES THIS WAY", center = true)
        p.line(px(-4.0), py(-ZONE_Y + 9.0), px(0.0), py(-ZONE_Y + 6.5), 0.4, 0.72)
        p.line(px(4.0), py(-ZONE_Y + 9.0), px(0.0), py(-ZONE_Y + 6.5), 0.4, 0.72)
        MARKERS.forEach { drawMarker(p, it) }
        // Check bars: each should measure exactly 100 mm with a ruler.
        val by = -BAR_Y
        p.rect(px(-50.0), py(by) - 0.4, CHECK_BAR, 0.8, 0.0)
        p.rect(px(-50.0), py(by) - 2.0, 0.5, 4.0, 0.0); p.rect(px(50.0) - 0.5, py(by) - 2.0, 0.5, 4.0, 0.0)
        p.text(px(52.0), py(by) + 1.0, 2.6, 0.3, "A = 100 mm")
        p.rect(px(BAR_X) - 0.4, py(50.0), 0.8, CHECK_BAR, 0.0)
        p.rect(px(BAR_X) - 2.0, py(50.0), 4.0, 0.5, 0.0); p.rect(px(BAR_X) - 2.0, py(-50.0) - 0.5, 4.0, 0.5, 0.0)
        p.text(px(BAR_X), py(-50.0) + 4.0, 2.6, 0.3, "B", center = true)
        p.text(px(0.0), py(103.0), 2.8, 0.3, "PartForge photo board. Print at Actual size (100%) on plain white paper.", center = true)
        p.text(px(0.0), py(99.6), 2.4, 0.45, "Keep the board and phone still. Set the part in the middle, square to the lines, for each photo.", center = true)
            }

    /** Where the check bars sit: A across the bottom, B up the right side. */
    const val BAR_Y = 101.5
    const val BAR_X = 71.5

    private fun drawMarker(p: Painter, m: Marker) {
        val x0 = px(m.cx - MARKER / 2); val y0 = py(m.cy + MARKER / 2)
        p.rect(x0, y0, MARKER, MARKER, 0.0)
        val code = CODES[m.id]
        for (r in 0 until 4) for (c in 0 until 4) {
            if (code[r * 4 + c] == '1') p.rect(x0 + (c + 1) * CELL, y0 + (r + 1) * CELL, CELL, CELL, 1.0)
        }
        p.text(x0 + MARKER / 2, y0 + MARKER + 3.0, 2.2, 0.55, m.id.toString(), center = true)
    }

    /** The page as SVG, in millimeters. */
    fun svg(): String {
        val sb = StringBuilder()
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"${PAGE_W}mm\" height=\"${PAGE_H}mm\" viewBox=\"0 0 $PAGE_W $PAGE_H\">\n")
        sb.append("<rect x=\"0\" y=\"0\" width=\"$PAGE_W\" height=\"$PAGE_H\" fill=\"#fff\"/>\n")
        fun g(v: Double): String { val n = (v * 255).toInt().coerceIn(0, 255); return "rgb($n,$n,$n)" }
        draw(object : Painter {
            override fun rect(x: Double, y: Double, w: Double, h: Double, gray: Double) {
                sb.append("<rect x=\"${f(x)}\" y=\"${f(y)}\" width=\"${f(w)}\" height=\"${f(h)}\" fill=\"${g(gray)}\" shape-rendering=\"crispEdges\"/>\n")
            }
            override fun line(x1: Double, y1: Double, x2: Double, y2: Double, width: Double, gray: Double) {
                sb.append("<line x1=\"${f(x1)}\" y1=\"${f(y1)}\" x2=\"${f(x2)}\" y2=\"${f(y2)}\" stroke=\"${g(gray)}\" stroke-width=\"${f(width)}\"/>\n")
            }
            override fun circle(cx: Double, cy: Double, r: Double, width: Double, gray: Double) {
                sb.append("<circle cx=\"${f(cx)}\" cy=\"${f(cy)}\" r=\"${f(r)}\" fill=\"none\" stroke=\"${g(gray)}\" stroke-width=\"${f(width)}\"/>\n")
            }
            override fun text(x: Double, y: Double, size: Double, gray: Double, text: String, center: Boolean) {
                val esc = text.replace("&", "&amp;").replace("<", "&lt;")
                sb.append("<text x=\"${f(x)}\" y=\"${f(y)}\" font-family=\"sans-serif\" font-size=\"${f(size)}\" fill=\"${g(gray)}\"${if (center) " text-anchor=\"middle\"" else ""}>$esc</text>\n")
            }
        })
        sb.append("</svg>\n")
        return sb.toString()
    }

    private fun f(v: Double) = String.format(java.util.Locale.US, "%.3f", v)
}
