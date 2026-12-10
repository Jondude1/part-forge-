package com.jondude.partforge.scanui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.jondude.partforge.scan.Rgb
import java.io.ByteArrayInputStream
import kotlin.math.hypot
import kotlin.math.max

/** Turns a photo's JPEG bytes into what the scan reads, at a size the tablet handles quickly. */
object Photos {
    /** The longest side the scan works at. Markers and outlines are plenty sharp at this size. */
    private const val LONG_SIDE = 2400

    class Decoded(val rgb: Rgb, val thumb: Bitmap, val focal: Double?)

    /**
     * [focal] is the lens's focal length in pixels for an image [w] × [h] as the phone saw it.
     * Without it, the 35 mm focal length in the photo's own data is used where it has one.
     */
    fun decode(jpeg: ByteArray, focal: Double?, w: Int, h: Int): Decoded? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= LONG_SIDE) sample *= 2
        var bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply {
            inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: return null
        val exif = runCatching { ExifInterface(ByteArrayInputStream(jpeg)) }.getOrNull()
        val turn = when (exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (turn != 0f) {
            val m = Matrix().apply { postRotate(turn) }
            val r = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (r !== bmp) bmp.recycle()
            bmp = r
        }
        // The focal length in pixels scales with the image: work it out for the size we kept.
        val longNow = max(bmp.width, bmp.height).toDouble()
        val f = when {
            focal != null && focal > 0 && max(w, h) > 0 -> focal * longNow / max(w, h)
            else -> exif?.getAttributeInt(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, 0)?.takeIf { it > 0 }
                ?.let { f35 -> f35 * hypot(bmp.width.toDouble(), bmp.height.toDouble()) / 43.27 }
        }
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val rgb = Rgb(bmp.width, bmp.height, px)
        val tw = 360; val th = (bmp.height * tw.toDouble() / bmp.width).toInt().coerceAtLeast(1)
        val thumb = Bitmap.createScaledBitmap(bmp, tw, th, true)
        if (thumb !== bmp) bmp.recycle()
        return Decoded(rgb, thumb, f)
    }
}
