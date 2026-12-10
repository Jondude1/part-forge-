package com.jondude.partforge.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class SimplifyTest {
    /** A rounded-corner block as a signed distance field, meshed fine. */
    private fun block(step: Double): FloatArray {
        val lo = doubleArrayOf(-25.0, -20.0, -15.0)
        val n = intArrayOf((50 / step).toInt() + 1, (40 / step).toInt() + 1, (30 / step).toInt() + 1)
        val f = FloatArray(n[0] * n[1] * n[2])
        for (k in 0 until n[2]) for (j in 0 until n[1]) for (i in 0 until n[0]) {
            val x = lo[0] + i * step; val y = lo[1] + j * step; val z = lo[2] + k * step
            val dx = abs(x) - 20; val dy = abs(y) - 15; val dz = abs(z) - 10
            val out = sqrt(maxOf(dx, 0.0).let { it * it } + maxOf(dy, 0.0).let { it * it } + maxOf(dz, 0.0).let { it * it })
            f[(k * n[1] + j) * n[0] + i] = (out + minOf(maxOf(dx, maxOf(dy, dz)), 0.0)).toFloat()
        }
        return Mesh.surfaceNets(f, n, lo, step)
    }

    companion object {
    fun openEdges(t: FloatArray): Int {
        val id = HashMap<Triple<Float, Float, Float>, Int>()
        val e = HashMap<Pair<Int, Int>, Int>()
        val m = t.size / 9
        for (f in 0 until m) {
            val v = IntArray(3) { c -> id.getOrPut(Triple(t[f * 9 + c * 3], t[f * 9 + c * 3 + 1], t[f * 9 + c * 3 + 2])) { id.size } }
            for (c in 0 until 3) { val k = v[c] to v[(c + 1) % 3]; e[k] = (e[k] ?: 0) + 1 }
        }
        return e.count { (k, cnt) -> cnt != 1 || e[k.second to k.first] != 1 }
    }
    }

    @Test fun keepsBlockClosedAndTrue() {
        val fine = block(0.25)
        val t0 = System.currentTimeMillis()
        val small = Simplify.simplify(fine, 3000)
        val ms = System.currentTimeMillis() - t0
        val v0 = Mesh.volume(fine); val v1 = Mesh.volume(small)
        var lo = FloatArray(3) { Float.MAX_VALUE }; var hi = FloatArray(3) { -Float.MAX_VALUE }
        for (i in small.indices) { val a = i % 3; lo[a] = minOf(lo[a], small[i]); hi[a] = maxOf(hi[a], small[i]) }
        println("simplify: ${fine.size / 9} -> ${small.size / 9} triangles in $ms ms, volume $v0 -> $v1, size ${(0..2).joinToString(" x ") { "%.2f".format(hi[it] - lo[it]) }}, open edges ${openEdges(small)}")
        assertTrue(small.size / 9 <= 3000)
        assertEquals(0, openEdges(small))
        assertTrue(abs(v1 - v0) < v0 * 0.005)
        assertTrue(abs(hi[0] - lo[0] - 40) < 0.3 && abs(hi[1] - lo[1] - 30) < 0.3 && abs(hi[2] - lo[2] - 20) < 0.3)
    }
}
