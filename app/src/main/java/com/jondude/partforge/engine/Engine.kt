package com.jondude.partforge.engine

import android.content.Context
import com.jondude.partforge.core.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Gets the SolidCraft engine onto the tablet once: a 98 MB download that resumes if it's cut off,
 * checked against its SHA-256, then unpacked into the app's private files.
 */
object Engine {
    sealed class State {
        data object Missing : State()
        data class Downloading(val done: Long, val total: Long) : State()
        data object Verifying : State()
        data class Unpacking(val files: Int) : State()
        data class Ready(val dir: File) : State()
        data class Failed(val message: String) : State()
    }

    val state = MutableStateFlow<State>(State.Missing)

    private fun root(ctx: Context) = File(ctx.filesDir, "engine")
    fun dir(ctx: Context) = File(root(ctx), EngineSpec.VERSION)
    private fun marker(ctx: Context) = File(dir(ctx), ".pf-ok")

    fun isReady(ctx: Context) = marker(ctx).isFile && File(dir(ctx), EngineSpec.ENTRY).isFile

    fun refresh(ctx: Context) {
        state.value = if (isReady(ctx)) State.Ready(dir(ctx)) else state.value.let { if (it is State.Ready) State.Missing else it }
    }

    /** Downloads, checks and unpacks the engine. Safe to call again after a failure: it resumes. */
    suspend fun install(ctx: Context) = withContext(Dispatchers.IO) {
        if (isReady(ctx)) { state.value = State.Ready(dir(ctx)); return@withContext }
        val root = root(ctx).apply { mkdirs() }
        val part = File(root, "solidcraft-web-${EngineSpec.VERSION}.zip.part")
        try {
            download(part)
            state.value = State.Verifying
            val sum = EngineFiles.sha256(part)
            if (sum != EngineSpec.SHA256) {
                part.delete()
                throw IllegalStateException("The engine download was damaged (checksum didn't match). Try again.")
            }
            val tmp = File(root, "${EngineSpec.VERSION}.tmp")
            if (tmp.exists()) tmp.deleteRecursively()
            var count = 0
            part.inputStream().use { EngineFiles.unzip(it, tmp, EngineSpec.TOP) { count++; if (count % 5 == 0) state.value = State.Unpacking(count) } }
            if (!File(tmp, EngineSpec.ENTRY).isFile) throw IllegalStateException("The engine package was missing its start page.")
            val dest = dir(ctx)
            if (dest.exists()) dest.deleteRecursively()
            if (!tmp.renameTo(dest)) throw IllegalStateException("Couldn't move the engine into place.")
            File(dest, ".pf-ok").writeText(EngineSpec.SHA256)
            part.delete()
            // Older engine versions are no longer used.
            root.listFiles()?.filter { it.isDirectory && it.name != EngineSpec.VERSION }?.forEach { it.deleteRecursively() }
            state.value = State.Ready(dest)
        } catch (e: Exception) {
            state.value = State.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun download(part: File) {
        var have = if (part.isFile) part.length() else 0L
        if (have > EngineSpec.SIZE) { part.delete(); have = 0 }
        if (have == EngineSpec.SIZE) return
        state.value = State.Downloading(have, EngineSpec.SIZE)
        val conn = Http.open(EngineSpec.URL, have)
        try {
            // A server that ignores the range starts again from the first byte.
            val append = have > 0 && conn.responseCode == 206
            if (!append) have = 0
            conn.inputStream.use { input ->
                FileOutputStream(part, append).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var last = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        have += n
                        if (have - last > 512 * 1024) { last = have; state.value = State.Downloading(have, EngineSpec.SIZE) }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        if (have != EngineSpec.SIZE) throw IllegalStateException("The download stopped early. Tap Try again to pick up where it left off.")
    }
}
