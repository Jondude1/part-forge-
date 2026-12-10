package com.jondude.partforge.engine

import kotlinx.coroutines.flow.MutableStateFlow
import java.io.FilterInputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the modeler has been doing while it starts: files served, the engine's console messages,
 * page loads and errors. The loading screen shows the latest lines, and Copy details puts all of
 * them on the clipboard, so a start that hangs can be traced.
 */
object Diag {
    private const val MAX = 300
    private val lines = ArrayDeque<String>()
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)

    /** The newest few lines, for the loading screen. */
    val recent = MutableStateFlow<List<String>>(emptyList())
    /** Bytes of the engine's wasm handed to the WebView so far. */
    val wasmServed = MutableStateFlow(0L)
    val wasmTotal = MutableStateFlow(0L)

    fun line(text: String) {
        val l = stamp.format(Date()) + " " + text.replace('\n', ' ').take(400)
        synchronized(lines) {
            lines.addLast(l)
            while (lines.size > MAX) lines.removeFirst()
            recent.value = lines.toList().takeLast(8)
        }
    }

    fun all(): String = synchronized(lines) { lines.joinToString("\n") }

    fun reset() {
        synchronized(lines) { lines.clear(); recent.value = emptyList() }
        wasmServed.value = 0
        wasmTotal.value = 0
    }

    /** Counts the bytes of a big file as the WebView reads them. */
    class Counting(input: InputStream, private val onBytes: (Long) -> Unit) : FilterInputStream(input) {
        private var total = 0L
        private var reported = 0L
        private fun add(n: Int) {
            if (n <= 0) return
            total += n
            if (total - reported >= 4L * 1024 * 1024) { reported = total; onBytes(total) }
        }
        override fun read(): Int = super.read().also { if (it >= 0) add(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { add(it) }
        override fun close() { onBytes(total); super.close() }
    }
}
