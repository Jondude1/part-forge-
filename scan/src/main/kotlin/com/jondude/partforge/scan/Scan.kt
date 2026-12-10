package com.jondude.partforge.scan

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns photos of a part into a solid. The phone and board stay still; between photos the part is
 * set down on a different face. Each photo's outline, seen through the phone's known lens and
 * position, cuts away everything that can't be part; what all of them leave is the part's shape.
 *
 * The part's own frame is the first (top) photo's: x to the board's right, y to its top edge,
 * z up, with the base on z = 0.
 */
object Scan {
    /** Which face of the part is up in a photo, and how its own axes then lie on the board. */
    enum class Rest(val label: String, val how: String, val matrix: DoubleArray, val up: Int) {
        TOP("Top", "Stand it on its base, front edge toward you.", doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0), 2),
        BOTTOM("Bottom", "Flip it over, rolling it to the right, so the bottom faces up.", doubleArrayOf(-1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, -1.0), 2),
        LEFT("Left side", "Lay it on its right side, so the left side faces up. Keep the front toward you.", doubleArrayOf(0.0, 0.0, 1.0, 0.0, 1.0, 0.0, -1.0, 0.0, 0.0), 0),
        RIGHT("Right side", "Lay it on its left side, so the right side faces up. Keep the front toward you.", doubleArrayOf(0.0, 0.0, -1.0, 0.0, 1.0, 0.0, 1.0, 0.0, 0.0), 0),
        FRONT("Front", "Tip it back so the front faces up.", doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, -1.0, 0.0), 1),
        BACK("Back", "Tip it forward so the back faces up.", doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0, -1.0, 0.0, 1.0, 0.0), 1);

        /** How high the part's centre sits above the board in this rest, for a part of [size]. */
        fun lift(size: DoubleArray) = size[up] / 2

        /** Which part axis lies along the board's x and y in this rest (before any turn), and its sign. */
        internal fun axisAlong(boardAxis: Int): Pair<Int, Double> {
            for (j in 0..2) { val v = matrix[boardAxis * 3 + j]; if (v != 0.0) return j to v }
            error("bad rest")
        }
    }

    /** The photos the phone app asks for, in order; the first four are required. */
    val ORDER = listOf(Rest.TOP, Rest.BOTTOM, Rest.LEFT, Rest.RIGHT, Rest.FRONT, Rest.BACK)
    val REQUIRED = setOf(Rest.TOP, Rest.BOTTOM, Rest.LEFT, Rest.RIGHT)

    class View(val rest: Rest, val lens: Lens, val pose: Pose, val sil: Silhouette.Result) {
        internal val sd: FloatArray = Silhouette.signedDistance(sil.mask, sil.w, sil.h)
    }

    /**
     * Where the part sat on the board in one photo: turned by [turn] degrees, centred at ([x], [y])
     * mm, with its centre [lift] mm above the board.
     */
    class Placement(var turn: Double, var x: Double, var y: Double, var lift: Double)

    class Result(
        /** Triangles as x, y, z for each corner, in millimeters. */
        val triangles: FloatArray,
        /** The size of the solid along x, y and z, in millimeters. */
        val size: DoubleArray,
        /**
         * The part's size measured from where each photo's outline grazes the part. Usually closer
         * than the solid's own size, which can bulge a little midway up straight walls.
         */
        val measured: DoubleArray,
        val placements: List<Placement>,
        val warnings: List<String>,
    )

    /** The most triangles a built part has. */
    const val MAX_TRIANGLES = 8000

    /** Builds the part from [views]. [progress] gets a fraction from 0 to 1. */
    fun build(views: List<View>, progress: (Double) -> Unit = {}, maxTriangles: Int = MAX_TRIANGLES): Result {
        require(views.isNotEmpty() && views[0].rest == Rest.TOP) { "the first photo must show the top" }
        val warnings = ArrayList<String>()
        for (v in views) {
            if (v.sil.pixels < 200) warnings.add("I couldn't find the part in the ${v.rest.label.lowercase()} photo.")
            else if (v.sil.touchesEdge) warnings.add("The part reaches the edge of the open area in the ${v.rest.label.lowercase()} photo, so some of it may be cut off.")
        }

        // 1. A first guess at size and placement from each outline laid flat on the board.
        var size = DoubleArray(3)
        val boxes = arrayOfNulls<Box>(views.size)
        val heights = DoubleArray(views.size)
        repeat(3) {
            for ((i, v) in views.withIndex()) boxes[i] = outlineBox(v, heights[i])
            size = sizesFrom(views, boxes)
            for ((i, v) in views.withIndex()) heights[i] = size[v.rest.up]
        }
        // The app shows how to set the part down, so start from no quarter turn.
        val place = views.mapIndexed { i, v -> val b = boxes[i] ?: Box(0.0, 0.0, 0.0, 10.0, 10.0); Placement(b.turn, b.cx, b.cy, v.rest.lift(size)) }
        progress(0.1)

        // 2. Settle which way round each photo's part lies: try each quarter turn against the photos
        //    already settled, keeping the one whose cut solid best matches every outline.
        fun grid() = Grid(DoubleArray(3) { -size[it] * 0.6 - 4 }, DoubleArray(3) { size[it] * 0.6 + 4 }, max(1.0, size.max() / 36))
        var coarse = grid()
        for (i in 1 until views.size) {
            val vs = views.subList(0, i + 1); val ps = place.subList(0, i + 1)
            val start = place[i].turn
            var bestTurn = start; var bestFit = -1e9
            // Back to front is an easy slip; a quarter turn goes against the app's picture, so it
            // has to fit clearly better to be believed.
            for (q in listOf(0, 2, 1, 3)) {
                place[i].turn = start + 90.0 * q
                val fit = coarse.agreement(vs, ps) - if (q % 2 == 1) 0.12 else 0.0
                if (fit > bestFit + 1e-4) { bestFit = fit; bestTurn = place[i].turn }
            }
            place[i].turn = bestTurn
        }
        // With the turns known, each outline's sides can be matched to the right axes.
        size = sizesFrom(views, boxes, parities(boxes, place))
        for ((i, v) in views.withIndex()) place[i].lift = v.rest.lift(size)
        coarse = grid()
        progress(0.25)

        // 3. Slide and turn each placement a little at a time while the cuts keep more in common,
        //    then measure the part where each outline grazes it, and sit each photo's part on the
        //    board by that height. Twice round is enough for the two to settle.
        var measured = size
        for (round in 0 until 3) {
            refine(coarse, views, place)
            measured = measure(coarse, views, place) ?: measured
            for ((i, v) in views.withIndex()) place[i].lift = v.rest.lift(measured)
            progress(0.25 + 0.2 * (round + 1))
        }

        // 5. The fine cut, then the surface.
        val occ = coarse.bounds(coarse.field(views, place))
        val lo = DoubleArray(3) { (occ?.first?.get(it) ?: coarse.lo[it]) - 2 * coarse.step - 1 }
        val hi = DoubleArray(3) { (occ?.second?.get(it) ?: (coarse.lo[it] + (coarse.n[it] - 1) * coarse.step)) + 2 * coarse.step + 1 }
        val span = (0..2).maxOf { hi[it] - lo[it] }
        val fine = Grid(lo, hi, max(0.25, span / 180))
        val field = fine.field(views, place)
        progress(0.9)
        Mesh.makeSimple(field, fine.n)
        val tris = Mesh.surfaceNets(field, fine.n, lo, fine.step)
        // Sit the part on z = 0, centred on x and y.
        var mn = doubleArrayOf(1e9, 1e9, 1e9); var mx = doubleArrayOf(-1e9, -1e9, -1e9)
        for (i in tris.indices step 3) for (a in 0..2) { mn[a] = min(mn[a], tris[i + a].toDouble()); mx[a] = max(mx[a], tris[i + a].toDouble()) }
        if (tris.isEmpty()) { mn = DoubleArray(3); mx = DoubleArray(3); warnings.add("Nothing was left after cutting. The photos may not match the steps.") }
        val shift = doubleArrayOf(-(mn[0] + mx[0]) / 2, -(mn[1] + mx[1]) / 2, -mn[2])
        for (i in tris.indices step 3) for (a in 0..2) tris[i + a] = (tris[i + a] + shift[a]).toFloat()
        progress(0.95)
        // Fewer, larger triangles: SolidCraft turns a mesh into a solid only up to a size, and
        // faster the smaller it is. Flat sides and sharp edges keep their place.
        val small = Simplify.simplify(tris, maxTriangles)
        progress(1.0)
        return Result(small, DoubleArray(3) { mx[it] - mn[it] }, measured, place, warnings)
    }

    private fun parities(boxes: Array<Box?>, place: List<Placement>) =
        IntArray(boxes.size) { i -> boxes[i]?.let { b -> ((((place[i].turn - b.turn) / 90.0).roundToInt() % 2) + 2) % 2 } ?: 0 }

    /** Coordinate search on each photo but the first: slide and turn while the soft volume grows. */
    private fun refine(g: Grid, views: List<View>, place: List<Placement>) {
        var best = g.score(views, place)
        for (i in 1 until views.size) {
            for (step in listOf(2.0, 1.0, 0.5, 0.25)) {
                var moved = true
                var guard = 0
                while (moved && guard++ < 40) {
                    moved = false
                    for (d in 0 until 6) {
                        val p = place[i]
                        val old = Triple(p.turn, p.x, p.y)
                        when (d) { 0 -> p.x += step; 1 -> p.x -= step; 2 -> p.y += step; 3 -> p.y -= step; 4 -> p.turn += step; 5 -> p.turn -= step }
                        val sc = g.score(views, place)
                        if (sc > best + 1e-6) { best = sc; moved = true } else { p.turn = old.first; p.x = old.second; p.y = old.third }
                    }
                }
            }
        }
    }

    /**
     * The part's size from the outlines themselves. Each outline edge pixel's ray touches the part
     * somewhere; that is where what the other photos leave comes closest to the ray. Those touch
     * points, taken back into the part's own frame, give its extent along the two axes lying flat
     * in that photo; the middle value over the photos is kept.
     */
    private fun measure(g: Grid, views: List<View>, place: List<Placement>): DoubleArray? {
        val per = views.indices.map { g.viewField(views[it], place[it]) }
        val est = Array(3) { ArrayList<Double>() }
        for ((vi, v) in views.withIndex()) {
            val others = FloatArray(per[0].size) { Float.NEGATIVE_INFINITY }
            for (k in views.indices) if (k != vi) { val f = per[k]; for (j in others.indices) if (f[j] > others[j]) others[j] = f[j] }
            val pl = place[vi]
            val s = v.sil; val w = s.w; val h = s.h
            val lo = DoubleArray(3) { 1e9 }; val hi = DoubleArray(3) { -1e9 }
            var hits = 0
            val top = 2 * pl.lift + 2
            val dz = g.step / 3
            for (y in 1 until h - 1) for (x in 1 until w - 1) {
                val i = y * w + x
                if (!s.mask[i] || (s.mask[i - 1] && s.mask[i + 1] && s.mask[i - w] && s.mask[i + w])) continue
                // Along the ray, the stretch inside what the other photos leave holds the touch
                // point; the rest of the stretch is slack around the part. The touch point is
                // the end of the stretch nearest the part's middle on each flat axis.
                val (ax, _) = v.rest.axisAlong(0); val (ay, _) = v.rest.axisAlong(1)
                var bestV = Double.MAX_VALUE; var bestP: DoubleArray? = null
                val cmin = doubleArrayOf(1e9, 1e9, 1e9); val cmax = doubleArrayOf(-1e9, -1e9, -1e9)
                var inside = false
                var z = top
                while (z >= -2) {
                    val b = toPlane(v.lens, v.pose, x.toDouble(), y.toDouble(), z)
                    if (b != null) {
                        val p = g.toPart(v, pl, b[0], b[1], z)
                        val f = g.sample(others, p)
                        if (f < bestV) { bestV = f; bestP = p }
                        if (f <= 0.2) { inside = true; for (a in 0..2) { cmin[a] = min(cmin[a], p[a]); cmax[a] = max(cmax[a], p[a]) } }
                    }
                    z -= dz
                }
                if (!inside) {
                    val bp = bestP ?: continue
                    if (bestV > 1.5 * g.step) continue
                    for (a in 0..2) { cmin[a] = bp[a]; cmax[a] = bp[a] }
                }
                for (a in listOf(ax, ay)) {
                    val c = when { cmin[a] > 0 -> cmin[a]; cmax[a] < 0 -> cmax[a]; else -> continue }
                    lo[a] = min(lo[a], c); hi[a] = max(hi[a], c)
                }
                hits++
            }
            if (hits < 20) continue
            val depth = v.pose.depth(pl.x, pl.y, pl.lift)
            val pad = 0.5 * depth / v.lens.f
            val (ax, _) = v.rest.axisAlong(0); val (ay, _) = v.rest.axisAlong(1)
            est[ax].add(hi[ax] - lo[ax] + pad); est[ay].add(hi[ay] - lo[ay] + pad)
        }
        if (est.any { it.isEmpty() }) return null
        return DoubleArray(3) { k -> est[k].sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 } }
    }

    // ---- Outline boxes ------------------------------------------------------------------------

    internal class Box(val turn: Double, val cx: Double, val cy: Double, val a: Double, val b: Double)

    /** The smallest rectangle around the outline laid on a plane [z] mm above the board. */
    internal fun outlineBox(v: View, z: Double): Box? {
        val s = v.sil; val w = s.w; val h = s.h
        val pts = ArrayList<DoubleArray>()
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (!s.mask[i]) continue
            val edge = x == 0 || y == 0 || x == w - 1 || y == h - 1 || !s.mask[i - 1] || !s.mask[i + 1] || !s.mask[i - w] || !s.mask[i + w]
            if (!edge) continue
            // The pixel's outer corners, so the box covers whole pixels.
            for (c in 0 until 4) {
                val u = x + if (c % 2 == 0) -0.25 else 0.25; val vv = y + if (c < 2) -0.25 else 0.25
                pts.add(toPlane(v.lens, v.pose, u, vv, z) ?: continue)
            }
        }
        if (pts.size < 3) return null
        val hull = Markers.hull(pts)
        var best: Box? = null; var bestArea = Double.MAX_VALUE
        for (k in hull.indices) {
            val p = hull[k]; val q = hull[(k + 1) % hull.size]
            val ang = atan2(q[1] - p[1], q[0] - p[0])
            val c = cos(ang); val sn = sin(ang)
            var x0 = 1e18; var x1 = -1e18; var y0 = 1e18; var y1 = -1e18
            for (r in hull) { val u = r[0] * c + r[1] * sn; val vv = -r[0] * sn + r[1] * c; x0 = min(x0, u); x1 = max(x1, u); y0 = min(y0, vv); y1 = max(y1, vv) }
            val area = (x1 - x0) * (y1 - y0)
            if (area < bestArea) {
                bestArea = area
                var deg = Math.toDegrees(ang); var a = x1 - x0; var b = y1 - y0
                // Keep the turn within ±45°, swapping sides as needed.
                while (deg > 45) { deg -= 90; val t = a; a = b; b = t }
                while (deg <= -45) { deg += 90; val t = a; a = b; b = t }
                val uc = (x0 + x1) / 2; val vc = (y0 + y1) / 2
                best = Box(deg, uc * c - vc * sn, uc * sn + vc * c, a, b)
            }
        }
        return best
    }

    /** Where the ray through pixel (u, v) meets the plane [z] mm above the board. */
    internal fun toPlane(l: Lens, p: Pose, u: Double, v: Double, z: Double): DoubleArray? {
        var a = (u - l.cx) / l.f; var b = (v - l.cy) / l.f
        if (l.k1 != 0.0) { val a0 = a; val b0 = b; repeat(6) { val d = 1 + l.k1 * (a * a + b * b); a = a0 / d; b = b0 / d } }
        val r = p.r; val c = p.centre
        val d = doubleArrayOf(r[0] * a + r[3] * b + r[6], r[1] * a + r[4] * b + r[7], r[2] * a + r[5] * b + r[8])
        if (abs(d[2]) < 1e-9) return null
        val t = (z - c[2]) / d[2]
        if (t <= 0) return null
        return doubleArrayOf(c[0] + t * d[0], c[1] + t * d[1])
    }

    /**
     * The part's size along its own x, y and z from the outline boxes. With [parity], each box's
     * sides are matched to axes by its known turn; without it, by whichever way fits the top photo best.
     */
    private fun sizesFrom(views: List<View>, boxes: Array<Box?>, parity: IntArray? = null): DoubleArray {
        val est = Array(3) { ArrayList<Double>() }
        val top = boxes[0]
        if (top != null) { est[0].add(top.a); est[1].add(top.b) }
        val known = doubleArrayOf(top?.a ?: 0.0, top?.b ?: 0.0, 0.0)
        for ((i, v) in views.withIndex()) {
            if (i == 0) continue
            val b = boxes[i] ?: continue
            val (ax, _) = v.rest.axisAlong(0); val (ay, _) = v.rest.axisAlong(1)
            val straight = if (parity != null) parity[i] == 0 else fit(known, ax, b.a) + fit(known, ay, b.b) <= fit(known, ax, b.b) + fit(known, ay, b.a)
            if (straight) { est[ax].add(b.a); est[ay].add(b.b) } else { est[ax].add(b.b); est[ay].add(b.a) }
        }
        return DoubleArray(3) { k -> est[k].sorted().let { if (it.isEmpty()) 10.0 else if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 } }
    }

    private fun fit(known: DoubleArray, axis: Int, v: Double) = if (known[axis] > 0) abs(known[axis] - v) else 0.0

    // ---- The cut ------------------------------------------------------------------------------

    private const val FLOOR_SLACK = 0.3

    internal class Grid(val lo: DoubleArray, hi: DoubleArray, val step: Double) {
        val n = IntArray(3) { max(2, ceil((hi[it] - lo[it]) / step).toInt() + 1) }

        /** How much of the grid all the photos' outlines let stand, counted softly so small moves show. */
        fun score(views: List<View>, place: List<Placement>): Double {
            val f = field(views, place)
            val tau = step * 0.5
            var s = 0.0
            for (v in f) s += 1.0 / (1.0 + exp(v / tau))
            return s
        }

        /** The smallest and largest grid point (part mm) inside the solid, or null if it is empty. */
        fun bounds(f: FloatArray): Pair<DoubleArray, DoubleArray>? {
            val mn = doubleArrayOf(1e9, 1e9, 1e9); val mx = doubleArrayOf(-1e9, -1e9, -1e9)
            var any = false
            for (k in 0 until n[2]) for (j in 0 until n[1]) for (i in 0 until n[0]) {
                if (f[(k * n[1] + j) * n[0] + i] >= 0) continue
                any = true
                val p = doubleArrayOf(lo[0] + i * step, lo[1] + j * step, lo[2] + k * step)
                for (a in 0..2) { mn[a] = min(mn[a], p[a]); mx[a] = max(mx[a], p[a]) }
            }
            return if (any) mn to mx else null
        }

        /**
         * How well the cut solid, seen again from each photo's camera, covers that photo's outline
         * and nothing else: the overlap over the union, added up over the photos (1 each at best).
         */
        fun agreement(views: List<View>, place: List<Placement>): Double {
            val f = field(views, place)
            var total = 0.0
            val tmp = DoubleArray(2)
            for ((vi, v) in views.withIndex()) {
                val ds = 6
                val w = v.sil.w / ds; val h = v.sil.h / ds
                val seen = BooleanArray(w * h)
                val pl = place[vi]
                for (k in 0 until n[2]) for (j in 0 until n[1]) for (i in 0 until n[0]) {
                    if (f[(k * n[1] + j) * n[0] + i] >= 0) continue
                    val b = toBoard(v, pl, lo[0] + i * step, lo[1] + j * step, lo[2] + k * step)
                    val depth = v.pose.depth(b[0], b[1], b[2])
                    if (depth <= 1) continue
                    Camera.project(v.lens, v.pose, b[0], b[1], b[2], tmp)
                    val r = 0.6 * step * v.lens.f / depth / ds
                    val u = tmp[0] / ds; val vv = tmp[1] / ds
                    val ri = ceil(r).toInt()
                    for (dy in -ri..ri) for (dx in -ri..ri) {
                        if (dx * dx + dy * dy > r * r + 0.5) continue
                        val px = (u + dx).roundToInt(); val py = (vv + dy).roundToInt()
                        if (px in 0 until w && py in 0 until h) seen[py * w + px] = true
                    }
                }
                var inter = 0; var union = 0
                for (py in 0 until h) for (px in 0 until w) {
                    val idx = (py * ds + ds / 2) * v.sil.w + px * ds + ds / 2
                    if (!v.sil.known[idx]) continue
                    val a = v.sil.mask[idx]; val b = seen[py * w + px]
                    if (a && b) inter++
                    if (a || b) union++
                }
                total += if (union == 0) 0.0 else inter.toDouble() / union
            }
            return total
        }

        /** A part point (mm) as a board point for one photo. */
        fun toBoard(v: View, pl: Placement, x: Double, y: Double, z: Double): DoubleArray {
            val m = v.rest.matrix
            val c = cos(Math.toRadians(pl.turn)); val s = sin(Math.toRadians(pl.turn))
            val ax = m[0] * x + m[1] * y + m[2] * z; val ay = m[3] * x + m[4] * y + m[5] * z; val az = m[6] * x + m[7] * y + m[8] * z + pl.lift
            return doubleArrayOf(ax * c - ay * s + pl.x, ax * s + ay * c + pl.y, az)
        }

        /** A board point as a part point for one photo. */
        fun toPart(v: View, pl: Placement, bx: Double, by: Double, bz: Double): DoubleArray {
            val m = v.rest.matrix
            val c = cos(Math.toRadians(pl.turn)); val s = sin(Math.toRadians(pl.turn))
            val dx = bx - pl.x; val dy = by - pl.y
            val ax = dx * c + dy * s; val ay = -dx * s + dy * c; val az = bz - pl.lift
            return doubleArrayOf(m[0] * ax + m[3] * ay + m[6] * az, m[1] * ax + m[4] * ay + m[7] * az, m[2] * ax + m[5] * ay + m[8] * az)
        }

        /** The field's value at a part point, between grid points; outside the grid counts as outside. */
        fun sample(f: FloatArray, p: DoubleArray): Double {
            val gx = (p[0] - lo[0]) / step; val gy = (p[1] - lo[1]) / step; val gz = (p[2] - lo[2]) / step
            if (gx < 0 || gy < 0 || gz < 0 || gx > n[0] - 1 || gy > n[1] - 1 || gz > n[2] - 1) return 1e9
            val i = min(floor(gx).toInt(), n[0] - 2); val j = min(floor(gy).toInt(), n[1] - 2); val k = min(floor(gz).toInt(), n[2] - 2)
            val fx = gx - i; val fy = gy - j; val fz = gz - k
            fun at(a: Int, b: Int, c: Int) = f[((k + c) * n[1] + j + b) * n[0] + i + a].toDouble()
            val c00 = at(0, 0, 0) * (1 - fx) + at(1, 0, 0) * fx; val c10 = at(0, 1, 0) * (1 - fx) + at(1, 1, 0) * fx
            val c01 = at(0, 0, 1) * (1 - fx) + at(1, 0, 1) * fx; val c11 = at(0, 1, 1) * (1 - fx) + at(1, 1, 1) * fx
            return (c00 * (1 - fy) + c10 * fy) * (1 - fz) + (c01 * (1 - fy) + c11 * fy) * fz
        }

        /** Signed distance to the cut surface in mm at every grid point: below zero is part. */
        fun field(views: List<View>, place: List<Placement>): FloatArray {
            val out = FloatArray(n[0] * n[1] * n[2]) { Float.NEGATIVE_INFINITY }
            for ((vi, v) in views.withIndex()) {
                val f = viewField(v, place[vi])
                for (i in out.indices) if (f[i] > out[i]) out[i] = f[i]
            }
            return out
        }

        /** One photo's cut alone: signed distance (mm) to its outline's cone; unknown counts as inside. */
        fun viewField(v: View, pl: Placement): FloatArray {
            val out = FloatArray(n[0] * n[1] * n[2])
            val tmp = DoubleArray(2)
            val m = v.rest.matrix
            val c = cos(Math.toRadians(pl.turn)); val s = sin(Math.toRadians(pl.turn))
            val w = v.sil.w; val h = v.sil.h
            val r = v.pose.r; val t = v.pose.t; val f = v.lens.f
            for (k in 0 until n[2]) {
                val z = lo[2] + k * step
                for (j in 0 until n[1]) {
                    val y = lo[1] + j * step
                    for (i in 0 until n[0]) {
                        val x = lo[0] + i * step
                        val ax = m[0] * x + m[1] * y + m[2] * z; val ay = m[3] * x + m[4] * y + m[5] * z; val az = m[6] * x + m[7] * y + m[8] * z + pl.lift
                        val bx = ax * c - ay * s + pl.x; val by = ax * s + ay * c + pl.y
                        val depth = r[6] * bx + r[7] * by + r[8] * az + t[2]
                        var value = -1e9
                        if (depth > 1) {
                            Camera.project(v.lens, v.pose, bx, by, az, tmp)
                            val u = tmp[0]; val vv = tmp[1]
                            if (u >= 0 && vv >= 0 && u <= w - 1 && vv <= h - 1 && v.sil.known[vv.roundToInt() * w + u.roundToInt()])
                                value = sample(v.sd, w, u, vv) * depth / f
                        }
                        // Nothing sits below the board (with a little slack for the height guess).
                        if (-az - FLOOR_SLACK > value) value = -az - FLOOR_SLACK
                        out[(k * n[1] + j) * n[0] + i] = value.toFloat()
                    }
                }
            }
            return out
        }
    }

    private fun sample(g: FloatArray, w: Int, x: Double, y: Double): Double {
        val x0 = floor(x).toInt().coerceAtMost(w - 2); val y0 = floor(y).toInt().coerceAtMost(g.size / w - 2)
        val fx = x - x0; val fy = y - y0
        val i = y0 * w + x0
        return (g[i] * (1 - fx) + g[i + 1] * fx) * (1 - fy) + (g[i + w] * (1 - fx) + g[i + w + 1] * fx) * fy
    }

    @Suppress("unused") private fun len(a: DoubleArray) = sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2])
}
