package com.jondude.partforge.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class ScanTest {
    private val w = 1200; private val h = 1600
    private val lens = Lens(860.0, (w - 1) / 2.0, (h - 1) / 2.0)
    // The phone in its holder, a touch off straight down.
    private val pose = Synth.lookAt(doubleArrayOf(2.0, -3.0, 245.0), doubleArrayOf(4.0, 3.0, 0.0), doubleArrayOf(0.02, 1.0, 0.0))

    private class Shot(val rest: Scan.Rest, val turn: Double, val x: Double, val y: Double)

    /** Photographs [parts] (part mm, base on z = 0) set down as each shot says, then rebuilds it. */
    private fun run(name: String, parts: List<Synth.Solid>, bbox: Pair<DoubleArray, DoubleArray>, shots: List<Shot>, colour: DoubleArray = doubleArrayOf(0.15, 0.15, 0.18)): Scan.Result {
        val size = DoubleArray(3) { bbox.second[it] - bbox.first[it] }
        val centre = DoubleArray(3) { (bbox.second[it] + bbox.first[it]) / 2 }
        val t0 = System.currentTimeMillis()
        val views = shots.mapIndexed { i, s ->
            val solid = Synth.placed(parts, s.rest, s.turn, s.x, s.y, size, centre)
            val img = Synth.colour(lens, pose, w, h, listOf(solid), seed = i.toLong(), part = colour)
            val found = Markers.detect(img.gray())
            val cam = Camera.solve(listOf(found), w, h, focalGuess = lens.f)!!
            Scan.View(s.rest, cam.lens, cam.poses[0]!!, Silhouette.find(img, cam.lens, cam.poses[0]!!))
        }
        val t1 = System.currentTimeMillis()
        val r = Scan.build(views, maxTriangles = System.getenv("PF_MAX_TRI")?.toInt() ?: Scan.MAX_TRIANGLES)
        val t2 = System.currentTimeMillis()
        println("$name: measured ${r.measured.joinToString(" x ") { "%.2f".format(it) }}, solid ${r.size.joinToString(" x ") { "%.2f".format(it) }} (true ${size.joinToString(" x ") { "%.2f".format(it) }}), volume ${"%.0f".format(Mesh.volume(r.triangles))} mm³, ${r.triangles.size / 9} triangles, photos ${t1 - t0} ms, build ${t2 - t1} ms")
        r.placements.forEachIndexed { i, p -> println("   ${shots[i].rest}: turn ${"%.2f".format(p.turn)} (${shots[i].turn}) at ${"%.2f".format(p.x)}, ${"%.2f".format(p.y)} (${shots[i].x}, ${shots[i].y})") }
        r.warnings.forEach { println("   warning: $it") }
        assertEquals("open or shared edges", 0, SimplifyTest.openEdges(r.triangles))
        // For trying the part in SolidCraft by hand: PF_STL_DIR=/some/dir gradle test
        System.getenv("PF_STL_DIR")?.let { java.io.File(it, name.replace(Regex("[^A-Za-z0-9]+"), "_") + ".stl").writeBytes(Mesh.stl(r.triangles, name)) }
        return r
    }

    private val four = listOf(
        Shot(Scan.Rest.TOP, 0.0, 0.0, 0.0),
        Shot(Scan.Rest.BOTTOM, 3.0, 4.0, -3.0),
        Shot(Scan.Rest.LEFT, -2.5, -3.0, 5.0),
        Shot(Scan.Rest.RIGHT, 1.5, 2.0, 2.0),
    )

    @Test fun plainBlock() {
        val r = run("block 40x30x20", listOf(Synth.box(0.0, 0.0, 40.0, 30.0, 20.0)), doubleArrayOf(-20.0, -15.0, 0.0) to doubleArrayOf(20.0, 15.0, 20.0), four)
        assertTrue(abs(r.measured[0] - 40) < 0.4 && abs(r.measured[1] - 30) < 0.4 && abs(r.measured[2] - 20) < 0.4)
        assertTrue(abs(r.size[0] - 40) < 2.0 && abs(r.size[1] - 30) < 2.0 && abs(r.size[2] - 20) < 2.0)
        val vol = Mesh.volume(r.triangles)
        assertTrue("volume $vol", abs(vol - 24000) < 24000 * 0.08)
    }

    private val six = four + listOf(
        Shot(Scan.Rest.FRONT, -1.0, 3.0, -4.0),
        Shot(Scan.Rest.BACK, 2.0, -2.0, 3.0),
    )

    @Test fun blockWithPeg() {
        // A block with a round peg off to one side, so each photo looks different.
        val parts = listOf(Synth.box(0.0, 0.0, 50.0, 26.0, 12.0), Synth.cylinder(14.0, 4.0, 6.0, 25.0))
        val r = run("block with peg, 6 photos", parts, doubleArrayOf(-25.0, -13.0, 0.0) to doubleArrayOf(25.0, 13.0, 25.0), six, colour = doubleArrayOf(0.85, 0.35, 0.1))
        assertTrue(abs(r.measured[0] - 50) < 0.5 && abs(r.measured[1] - 26) < 0.5 && abs(r.measured[2] - 25) < 0.5)
        assertTrue(abs(r.size[0] - 50) < 2.0 && abs(r.size[1] - 26) < 2.0 && abs(r.size[2] - 25) < 2.0)
        val vol = Mesh.volume(r.triangles)
        val truth = 50.0 * 26 * 12 + PI * 36 * 13
        assertTrue("volume $vol vs $truth", abs(vol - truth) < truth * 0.10)
    }

    @Test fun emptyBoardHasNoPart() {
        val img = Synth.colour(lens, pose, w, h, emptyList(), light = 0.8)
        val sil = Silhouette.find(img, lens, pose)
        println("empty board: ${sil.pixels} part pixels")
        assertTrue(sil.pixels < 30)
    }
}
