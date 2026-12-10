package com.jondude.partforge.engine

import android.util.Base64
import android.webkit.WebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Talks to SolidCraft's browser API (window.solidcraft) through host.js. */
class Bridge(private val web: WebView, private val exportDir: File) {
    class EngineError(message: String) : Exception(message)

    private val pending = ConcurrentHashMap<Int, CompletableDeferred<Any?>>()
    private val ids = AtomicInteger(1)

    val ready = MutableStateFlow(false)
    /** Set when the engine has stopped (a Rust panic); everything after that needs a reload. */
    val crashed = MutableStateFlow<String?>(null)
    val usedWebGpu = MutableStateFlow<Boolean?>(null)
    /** Files the engine saved (exports, designs), already written to [exportDir]. */
    val files = MutableSharedFlow<File>(extraBufferCapacity = 16)

    private class Incoming(val name: String, val size: Long, val part: File, val out: FileOutputStream, var written: Long = 0)
    private val incoming = HashMap<Int, Incoming>()

    /** What the S Pen just drew (assets/pf/pen.js): label, command, params, or error. */
    val pen = MutableSharedFlow<JSONObject>(extraBufferCapacity = 8)
    /** Taps on the coach's guide rings and the guide finishing (assets/pf/guide.js). */
    val guide = MutableSharedFlow<JSONObject>(extraBufferCapacity = 8)

    /** Every message from host.js, on the main thread. */
    fun onMessage(raw: String) {
        val m = try { JSONObject(raw) } catch (e: Exception) { return }
        when (m.optString("t")) {
            "ready" -> { crashed.value = null; ready.value = true; Diag.line("ready after ${m.optLong("ms") / 1000} s") }
            "renderer" -> { usedWebGpu.value = m.optBoolean("webgpu"); Diag.line(if (m.optBoolean("webgpu")) "drawing with WebGPU" else "drawing with WebGL") }
            "log" -> Diag.line("page: " + m.optString("msg"))
            "pen" -> {
                Diag.line("pen drew: " + m.optString("label").ifBlank { m.optString("what") } + m.optString("error").let { if (it.isBlank()) "" else " (failed: $it)" })
                pen.tryEmit(m)
            }
            "guide" -> {
                Diag.line("guide: " + (m.optString("tapped").ifBlank { null }?.let { "tapped $it" } ?: "cleared ${m.optString("cleared")}"))
                guide.tryEmit(m)
            }
            "crash" -> {
                Diag.line("crash: " + m.optString("msg"))
                crashed.value = m.optString("msg").ifBlank { "the engine stopped" }
                ready.value = false
                failAll("The modeler stopped: ${crashed.value}")
            }
            "reply" -> {
                val d = pending.remove(m.optInt("id")) ?: return
                if (m.optBoolean("ok")) d.complete(if (m.isNull("data")) null else m.opt("data"))
                else d.completeExceptionally(EngineError(m.optString("error")))
            }
            "fb" -> synchronized(incoming) {
                val size = m.optLong("size")
                if (size < 0 || size > MAX_FILE) return
                exportDir.mkdirs()
                val part = File(exportDir, ".incoming-${m.optInt("fid")}")
                incoming[m.optInt("fid")] = Incoming(m.optString("name"), size, part, FileOutputStream(part))
            }
            "fc" -> synchronized(incoming) {
                val f = incoming[m.optInt("fid")] ?: return
                val bytes = Base64.decode(m.optString("b64"), Base64.DEFAULT)
                f.written += bytes.size
                if (f.written > f.size) { drop(m.optInt("fid")); return }
                f.out.write(bytes)
            }
            "fe" -> synchronized(incoming) {
                val f = incoming.remove(m.optInt("fid")) ?: return
                f.out.close()
                if (f.written != f.size) { f.part.delete(); return }
                // A new export of the same name replaces the old one.
                val dest = File(exportDir, safeName(f.name))
                if (dest.exists()) dest.delete()
                if (f.part.renameTo(dest)) files.tryEmit(dest) else f.part.delete()
            }
            "fx" -> synchronized(incoming) { drop(m.optInt("fid")) }
        }
    }

    private fun drop(fid: Int) {
        incoming.remove(fid)?.let { runCatching { it.out.close() }; it.part.delete() }
    }

    private fun failAll(msg: String) {
        val all = pending.values.toList()
        pending.clear()
        all.forEach { it.completeExceptionally(EngineError(msg)) }
    }

    /** Forgets everything in flight, for when the page is reloaded. */
    fun reset() {
        ready.value = false
        failAll("The modeler restarted")
        synchronized(incoming) { incoming.keys.toList().forEach { drop(it) } }
    }

    suspend fun call(kind: String, name: String = "", params: JSONObject = JSONObject(), timeoutMs: Long = 120_000): Any? {
        if (crashed.value != null) throw EngineError("The modeler stopped. Reload it first.")
        if (!ready.value) throw EngineError("The modeler is still starting")
        val id = ids.getAndIncrement()
        val d = CompletableDeferred<Any?>()
        pending[id] = d
        val js = "window.__pf && __pf.call($id, ${JSONObject.quote(kind)}, ${JSONObject.quote(name)}, ${JSONObject.quote(params.toString())})"
        withContext(Dispatchers.Main) { web.evaluateJavascript(js, null) }
        return try {
            withTimeout(timeoutMs) { d.await() }
        } catch (e: TimeoutCancellationException) {
            pending.remove(id)
            throw EngineError("The modeler didn't answer within ${timeoutMs / 1000} seconds")
        }
    }

    suspend fun execute(cmd: String, params: JSONObject = JSONObject(), timeoutMs: Long = 120_000) = call("execute", cmd, params, timeoutMs)
    suspend fun request(method: String, params: JSONObject = JSONObject()) = call("request", method, params)
    suspend fun inspect(measure: Boolean = true): JSONObject =
        call("inspect", "", JSONObject().put("measure", measure)) as? JSONObject ?: JSONObject()
    /**
     * Brings the mesh file at [url] (on the app's own origin) into the model, as if it were dropped
     * on the canvas. Returns the names of the bodies that appeared.
     */
    suspend fun importMesh(url: String, file: String): List<String> {
        val r = call("importMesh", "", JSONObject().put("url", url).put("file", file), 90_000) as? JSONObject
            ?: throw EngineError("The modeler didn't say what it added")
        val names = r.optJSONArray("bodies") ?: JSONArray()
        return (0 until names.length()).map { names.getString(it) }
    }
    suspend fun commands(): JSONArray = call("commands", "", JSONObject(), 30_000) as? JSONArray ?: JSONArray()

    companion object {
        private const val MAX_FILE = 512L * 1024 * 1024
        fun safeName(name: String): String {
            val n = name.replace('\\', '/').substringAfterLast('/').replace(Regex("[^A-Za-z0-9 ._()-]"), "_").trim().trimStart('.')
            return n.take(80).ifBlank { "export" }
        }
        fun uniqueFile(dir: File, name: String): File {
            var f = File(dir, name)
            if (!f.exists()) return f
            val base = name.substringBeforeLast('.', name)
            val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
            var i = 2
            while (f.exists()) { f = File(dir, "$base ($i)$ext"); i++ }
            return f
        }
    }
}
