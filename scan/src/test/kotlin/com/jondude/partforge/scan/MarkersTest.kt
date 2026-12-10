package com.jondude.partforge.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class MarkersTest {
    // A Pixel's main camera at half size, held upright: about 70° across.
    private val w = 1200; private val h = 1600
    private val lens = Lens(860.0, (w - 1) / 2.0, (h - 1) / 2.0)

    private fun check(pose: Pose, name: String, minFound: Int = 12, tol: Double = 0.5) {
        val g = Synth.photo(lens, pose, w, h)
        val found = Markers.detect(g)
        var worst = 0.0
        for (m in found) {
            val bm = Board.marker(m.id)!!
            val truth = bm.corners().map { Camera.project(lens, pose, it[0], it[1], 0.0) }
            for (k in 0 until 4) worst = maxOf(worst, hypot(truth[k][0] - m.corners[k][0], truth[k][1] - m.corners[k][1]))
        }
        println("$name: found ${found.map { it.id }.sorted()} worst corner error ${"%.3f".format(worst)} px")
        assertTrue("$name found ${found.size}", found.size >= minFound)
        assertEquals("$name duplicate ids", found.size, found.map { it.id }.toSet().size)
        assertTrue("$name corner error $worst", worst < tol)
    }

    @Test fun straightDown() = check(Synth.orbit(0.0, 0.0, 260.0), "straight down")
    @Test fun turned() = check(Synth.orbit(0.0, 0.0, 260.0, roll = 37.0), "turned 37°")
    @Test fun tiltedFromBottom() = check(Synth.orbit(-90.0, 180.0, 230.0), "tilted from the bottom", minFound = 10)
    @Test fun tiltedFromLeft() = check(Synth.orbit(180.0, 160.0, 240.0), "tilted from the left", minFound = 10)
    @Test fun upsideDown() = check(Synth.orbit(0.0, 0.0, 260.0, roll = 180.0), "upside down")
}
