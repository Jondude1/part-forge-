package com.jondude.partforge.core

import org.json.JSONObject
import java.io.File

/**
 * Jon's saved designs, kept as SolidCraft's own document text so they open again exactly.
 * One file per design: <name>.json with {name, text, saved}. The autosave is a separate file.
 */
class Designs(private val dir: File, private val autosaveFile: File) {
    data class Entry(val name: String, val file: File, val saved: Long)

    fun list(): List<Entry> = (dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: emptyArray())
        .mapNotNull { f -> runCatching { JSONObject(f.readText()) }.getOrNull()?.let { Entry(it.optString("name", f.nameWithoutExtension), f, it.optLong("saved")) } }
        .sortedByDescending { it.saved }

    fun fileName(name: String): String = name.replace(Regex("[^A-Za-z0-9 ._()-]"), "_").trim().trimStart('.').take(60).ifBlank { "Design" } + ".json"

    fun save(name: String, text: String): File {
        dir.mkdirs()
        val f = File(dir, fileName(name))
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeText(JSONObject().put("name", name).put("text", text).put("saved", System.currentTimeMillis()).toString())
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        return f
    }

    fun read(e: Entry): Pair<String, String>? = runCatching {
        val o = JSONObject(e.file.readText()); o.optString("name", e.name) to o.getString("text")
    }.getOrNull()

    fun delete(e: Entry) = e.file.delete()

    /** Crash and restart recovery: the design on screen, written whenever it changes. */
    fun autosave(name: String, revision: Long, text: String) {
        autosaveFile.parentFile?.mkdirs()
        val tmp = File(autosaveFile.path + ".tmp")
        tmp.writeText(JSONObject().put("name", name).put("revision", revision).put("text", text).put("saved", System.currentTimeMillis()).toString())
        if (!tmp.renameTo(autosaveFile)) { autosaveFile.delete(); tmp.renameTo(autosaveFile) }
    }

    fun lastAutosave(): Pair<String, String>? = runCatching {
        val o = JSONObject(autosaveFile.readText()); o.optString("name", "Recovered design") to o.getString("text")
    }.getOrNull()

    /** True when a document's text holds at least one feature, so there is something worth restoring. */
    fun hasFeatures(text: String): Boolean = runCatching {
        (JSONObject(text).optJSONArray("features")?.length() ?: 0) > 0
    }.getOrDefault(false)
}
