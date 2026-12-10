package com.jondude.partforge.scan

import kotlin.math.hypot

/** Looks at one photo as soon as it arrives, so the phone can say at once whether it will do. */
object PhotoCheck {
    class Checked(
        val rest: Scan.Rest,
        /** Ready to build from, or null if the photo can't be used. */
        val view: Scan.View?,
        val ok: Boolean,
        /** One plain sentence for the person holding the phone. */
        val message: String,
        val markers: Int,
        /** Where the phone was, in board mm, so a moved holder can be noticed. */
        val cameraAt: DoubleArray?,
    )

    /**
     * [focal] is the lens's focal length in pixels for this image size, if the phone sent it.
     * [boardScale] is the printed board's size against its drawing, from the check bars.
     */
    fun check(img: Rgb, rest: Scan.Rest, focal: Double?, boardScale: Double = 1.0): Checked {
        val found = Markers.detect(img.gray())
        if (found.size < 4) {
            val m = if (found.isEmpty()) "I can't see the board. Keep the whole board in the picture, with even light." else
                "I can only see ${found.size} of the board's 12 markers. Keep the whole board in the picture and nothing over the markers."
            return Checked(rest, null, false, m, found.size, null)
        }
        val solved = Camera.solve(listOf(found), img.w, img.h, focal, boardScale)
        val pose = solved?.poses?.get(0)
        if (solved == null || pose == null || solved.rms[0] > 3.0) {
            return Checked(rest, null, false, "The board looks bent or blurred. Lay it flat and hold the phone still.", found.size, null)
        }
        val sil = Silhouette.find(img, solved.lens, pose)
        val c = pose.centre
        val message: String
        val ok: Boolean
        when {
            sil.pixels < 200 -> { ok = false; message = "I can't find the part. Set it in the middle of the board. A part the same colour as the paper won't show." }
            sil.touchesEdge -> { ok = false; message = "The part reaches the edge of the open area. Move it toward the middle of the board." }
            else -> { ok = true; message = "Got it: board and part found." }
        }
        return Checked(rest, Scan.View(rest, solved.lens, pose, sil), ok, message, found.size, c)
    }

    /** How far the phone moved between two photos, in mm. */
    fun moved(a: DoubleArray, b: DoubleArray) = hypot(hypot(a[0] - b[0], a[1] - b[1]), a[2] - b[2])
}
