package com.jondude.partforge.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class PhotoCheckTest {
    private val w = 1200; private val h = 1600
    private val lens = Lens(860.0, (w - 1) / 2.0, (h - 1) / 2.0)
    private val pose = Synth.lookAt(doubleArrayOf(2.0, -3.0, 245.0), doubleArrayOf(4.0, 3.0, 0.0), doubleArrayOf(0.02, 1.0, 0.0))
    private val block = listOf(Synth.box(0.0, 0.0, 40.0, 30.0, 20.0))
    private val size = doubleArrayOf(40.0, 30.0, 20.0)
    private val centre = doubleArrayOf(0.0, 0.0, 10.0)

    @Test fun goodPhotoPasses() {
        val img = Synth.colour(lens, pose, w, h, listOf(Synth.placed(block, Scan.Rest.TOP, 0.0, 0.0, 0.0, size, centre)))
        val c = PhotoCheck.check(img, Scan.Rest.TOP, 860.0)
        println("good: ${c.message} markers ${c.markers} at ${c.cameraAt?.joinToString { "%.1f".format(it) }}")
        assertTrue(c.ok); assertEquals(12, c.markers)
        assertTrue(PhotoCheck.moved(c.cameraAt!!, doubleArrayOf(2.0, -3.0, 245.0)) < 0.5)
    }

    @Test fun emptyBoardSaysNoPart() {
        val c = PhotoCheck.check(Synth.colour(lens, pose, w, h, emptyList()), Scan.Rest.TOP, 860.0)
        println("empty: ${c.message}")
        assertFalse(c.ok); assertTrue(c.message.contains("can't find the part"))
    }

    @Test fun partAtEdgeIsCaught() {
        val img = Synth.colour(lens, pose, w, h, listOf(Synth.placed(block, Scan.Rest.TOP, 0.0, 55.0, 0.0, size, centre)))
        val c = PhotoCheck.check(img, Scan.Rest.TOP, 860.0)
        println("edge: ${c.message}")
        assertFalse(c.ok)
    }

    @Test fun framesRoundTrip() {
        val buf = ByteArrayOutputStream()
        val out = DataOutputStream(buf)
        Link.write(out, """{"t":"photo","step":"TOP"}""", byteArrayOf(1, 2, 3))
        Link.write(out, """{"t":"bye"}""")
        val inp = DataInputStream(ByteArrayInputStream(buf.toByteArray()))
        val a = Link.read(inp); val b = Link.read(inp)
        assertEquals("""{"t":"photo","step":"TOP"}""", a.header); assertEquals(3, a.payload.size)
        assertEquals("""{"t":"bye"}""", b.header); assertEquals(0, b.payload.size)
    }
}
