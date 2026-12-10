package com.jondude.partforge.scan

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

class CameraTest {
    private val w = 1200; private val h = 1600

    @Test fun fixedPhoneFourPhotos() {
        val lens = Lens(860.0, (w - 1) / 2.0, (h - 1) / 2.0, k1 = -0.03)
        // The holder isn't perfect: a couple of degrees off straight down, centred a little off.
        val pose = Synth.lookAt(doubleArrayOf(6.0, -4.0, 240.0), doubleArrayOf(12.0, 3.0, 0.0), doubleArrayOf(0.03, 1.0, 0.0))
        val photos = (0 until 4).map { Synth.photo(lens, pose, w, h, listOf(Synth.box(0.0, 0.0, 40.0 + 5 * it, 30.0, 20.0)), seed = it.toLong()) }
        val found = photos.map { Markers.detect(it) }
        val s = Camera.solve(found, w, h, focalGuess = 860.0)!!
        val c = s.poses[0]!!.centre
        println("focal ${"%.1f".format(s.lens.f)} (given 860) k1 ${"%.4f".format(s.lens.k1)} centre ${c.joinToString { "%.2f".format(it) }} rms ${s.rms.joinToString { "%.3f".format(it) }}")
        assertTrue(abs(s.lens.f - 860) < 10)
        assertTrue(hypot(c[0] - 6, c[1] + 4) < 1.5 && abs(c[2] - 240) < 3)
        assertTrue(s.rms.all { it < 0.5 })
    }

    @Test fun focalFromPhoneIsKept() {
        val lens = Lens(860.0, (w - 1) / 2.0, (h - 1) / 2.0)
        val pose = Synth.orbit(0.0, 0.0, 250.0)
        val found = listOf(Markers.detect(Synth.photo(lens, pose, w, h)))
        val s = Camera.solve(found, w, h, focalGuess = 860.0)!!
        val c = s.poses[0]!!.centre
        println("one photo, focal given: centre ${c.joinToString { "%.2f".format(it) }}")
        assertTrue(hypot(c[0], c[1]) < 1.5 && abs(c[2] - 250) < 2)
    }
}
