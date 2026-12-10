package com.jondude.partforge.coach

import org.json.JSONArray
import org.json.JSONObject

/**
 * The coach's "guide": what to tap, lit up with a pulsing ring, and a see-through preview of the
 * shape a step will make. SolidCraft's buttons, fields and the ghosts are drawn in the page
 * (assets/pf/guide.js); PartForge's own tool rail is native, so its buttons glow here instead.
 */
object Guide {
    /** What to light up on the rail (tool ids) and what to hand to the page. */
    data class Split(val rail: Set<String>, val page: JSONObject, val notes: List<String>)

    /**
     * Splits the coach's guide [args] into rail buttons and the page's part. A "cmd:" target for a
     * tool on the rail glows on the rail when the rail is showing, since that is the easiest
     * button to reach with the S Pen. [rail] maps rail tool ids to their labels.
     */
    fun split(args: JSONObject, rail: Map<String, String>, railShown: Boolean): Split {
        val railIds = linkedSetOf<String>()
        val notes = mutableListOf<String>()
        val pageTargets = JSONArray()
        val byLabel = rail.entries.associate { (id, label) -> label.lowercase() to id }
        val targets = args.optJSONArray("targets") ?: args.optString("target").takeIf { it.isNotBlank() }?.let { JSONArray().put(it) } ?: JSONArray()
        for (i in 0 until minOf(targets.length(), 6)) {
            val t = targets.optString(i).trim()
            if (t.isEmpty()) continue
            when {
                t.startsWith("rail:") -> {
                    val id = byLabel[t.removePrefix("rail:").trim().lowercase()] ?: t.removePrefix("rail:").trim().takeIf { it in rail }
                    when {
                        id == null -> notes += "$t isn't a rail button (rail: ${rail.values.joinToString()})"
                        railShown -> railIds += id
                        else -> pageTargets.put("cmd:$id")
                    }
                }
                t.startsWith("cmd:") && t.removePrefix("cmd:") in rail && railShown -> railIds += t.removePrefix("cmd:")
                else -> pageTargets.put(t)
            }
        }
        val page = JSONObject()
        if (pageTargets.length() > 0) page.put("targets", pageTargets)
        args.optJSONArray("ghosts")?.let { page.put("ghosts", it) }
        args.optJSONObject("ghost")?.let { page.put("ghosts", JSONArray().put(it)) }
        args.optJSONArray("points")?.let { page.put("points", it) }
        args.optString("label").takeIf { it.isNotBlank() }?.let { page.put("label", it.take(60)) }
        return Split(railIds, page, notes)
    }

    /** True when the coach asked to take the guide down. */
    fun isClear(args: JSONObject): Boolean =
        args.optBoolean("clear") || (args.length() == 0)

    /** A line for the coach about what is showing, from the page's state and the rail. */
    fun describe(state: JSONObject?, rail: Set<String>, railLabels: Map<String, String>, notes: List<String>): String = buildString {
        val shown = mutableListOf<String>()
        rail.forEach { shown += "rail button ${railLabels[it] ?: it}" }
        val missing = mutableListOf<String>()
        state?.optJSONArray("targets")?.let { a ->
            for (i in 0 until a.length()) {
                val t = a.optJSONObject(i) ?: continue
                if (t.optBoolean("found")) shown += t.optString("target") else missing += t.optString("target")
            }
        }
        val ghosts = state?.optInt("ghosts") ?: 0
        if (ghosts > 0) shown += "$ghosts ghost shape(s)"
        append(if (shown.isEmpty()) "nothing is showing" else "showing " + shown.joinToString(", "))
        if (missing.isNotEmpty()) append("; not on screen right now: ").append(missing.joinToString())
            .append(" (it may be on another tab or the tool isn't open yet; point at what Jon taps first)")
        state?.optJSONArray("errors")?.let { e -> if (e.length() > 0) append("; problems: ").append((0 until e.length()).joinToString { e.optString(it) }) }
        notes.forEach { append("; ").append(it) }
    }
}
