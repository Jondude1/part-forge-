package com.jondude.partforge.coach

import org.json.JSONObject

/** How much of the modeling the coach may do this turn. */
enum class Mode(val label: String, val maxModelingCommands: Int) {
    /** Jon does every step; the coach only reads the design, points at things and checks Jon's work. */
    TEACH("Teach me", 0),
    /** The coach does one small step at a time and explains it, so Jon can copy it next time. */
    SHOW("Show me", 6),
    /** The coach builds what Jon asks for. */
    BUILD("Do it", 40);
}

/** Which SolidCraft commands the coach may run, and how their file paths are kept inside the app. */
object Policy {
    sealed class Verdict {
        data class Allow(val cmd: String, val params: JSONObject, val modeling: Boolean) : Verdict()
        data class Deny(val reason: String) : Verdict()
    }

    /** Commands that only look: they change the view, the selection or an on-screen analysis, never the design. */
    private val LOOK_PREFIXES = listOf("view.", "inspect.", "select.", "tab.", "canvas.", "browser.")
    private val LOOK_EXACT = setOf("edit.checkpoint", "file.slicers", "parameters.list")

    /** Never: these reach outside the app (uploads, other programs, plugins) or touch files and settings. */
    private val BLOCKED_PREFIXES = listOf("plugin.", "storage.", "settings.", "diagnostics.", "window.", "engine.", "document.")
    private val BLOCKED_EXACT = setOf(
        "file.open_in_easyprint", "file.send_to_slicer", "file.trash", "file.move", "file.copy", "file.package",
        "file.revert_saved", "file.save", "file.save_as", "file.save_all", "file.locks", "file.verify", "file.gpg_keys",
        "file.import_cache_clear", "file.import", "file.insert_gerber", "file.gerber_files", "inspect.where_used",
        "inspect.compare_picture", "edit.restore_checkpoint", "ui.screenshot"
    )
    /** The file commands the coach may use; their output always goes to the tablet's export list. */
    private val EXPORTS = setOf(
        "file.export", "file.export_stl", "file.export_3mf", "file.export_obj", "file.export_step", "file.save_mesh"
    )
    private val SAFE_NAME = Regex("[^A-Za-z0-9 ._-]")

    fun isLookOnly(cmd: String) = cmd in LOOK_EXACT || LOOK_PREFIXES.any { cmd.startsWith(it) }

    fun check(cmd: String, params: JSONObject, mode: Mode): Verdict {
        val c = cmd.trim()
        if (!Regex("^[a-z0-9_]+(\\.[a-z0-9_]+)+$").matches(c)) return Verdict.Deny("`$c` is not a command id")
        if (c in BLOCKED_EXACT || BLOCKED_PREFIXES.any { c.startsWith(it) }) return Verdict.Deny("`$c` is not available to the coach")
        if (c.startsWith("file.") && c !in EXPORTS && c != "file.new" && c != "file.slicers")
            return Verdict.Deny("`$c` is not available to the coach")
        if (isLookOnly(c)) return Verdict.Allow(c, params, modeling = false)
        if (mode == Mode.TEACH) return Verdict.Deny("Teach mode: Jon makes this change, so give Jon the step instead of running `$c`")
        val p = JSONObject(params.toString())
        if (c in EXPORTS) {
            val name = exportName(p.optString("path"), c, p.optString("format"))
            p.put("path", "/downloads/$name")
        }
        return Verdict.Allow(c, p, modeling = c !in EXPORTS && c != "edit.undo" && c != "edit.redo")
    }

    /** Keeps only a plain file name and makes sure it has the right extension. */
    fun exportName(path: String, cmd: String, format: String = ""): String {
        val ext = when (cmd) {
            "file.export_stl" -> "stl"
            "file.export_3mf" -> "3mf"
            "file.export_obj" -> "obj"
            "file.export_step" -> "step"
            else -> format.ifBlank { path.substringAfterLast('.', "") }.lowercase().let {
                when (it) { "3mf-tagged" -> "3mf"; "stla" -> "stl"; "" -> "3mf"; else -> it }
            }
        }
        var base = path.replace('\\', '/').substringAfterLast('/').substringBeforeLast('.')
        base = SAFE_NAME.replace(base, "").trim().trim('.').take(60)
        if (base.isEmpty()) base = "part"
        return "$base.$ext"
    }
}
