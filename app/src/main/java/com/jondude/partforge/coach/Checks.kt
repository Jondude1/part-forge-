package com.jondude.partforge.coach

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * A check of Jon's own work against the live design (SolidCraft's inspect answer). Lessons use it,
 * and the coach writes one with ACTION expect so that "Check my work" can say exactly what's off.
 *
 * Spec keys (all optional):
 *   bodies: n                       exactly n solid bodies
 *   features: {"FilletFeature": 1}  at least that many of each feature type in the history
 *   size: [x, y, z]                 the largest body's size in mm, in any orientation
 *   tol: 0.5                        mm allowed on size (default 0.5)
 *   sketch_defined: true            the newest sketch is fully defined (no degrees of freedom left)
 *   params: ["W"]                   these named parameters exist
 *   volume: [min, max]              the largest body's volume in mm³
 *   faces_min: n                    the largest body has at least n faces
 */
object Checks {
    data class Line(val ok: Boolean, val text: String)
    data class Result(val lines: List<Line>) {
        val passed get() = lines.isNotEmpty() && lines.all { it.ok }
        fun summary(): String = lines.joinToString("\n") { (if (it.ok) "✓ " else "✗ ") + it.text }
    }

    private val FEATURE_NAMES = mapOf(
        "Sketch" to "sketch", "ExtrudeFeature" to "extrude", "RevolveFeature" to "revolve", "FilletFeature" to "fillet",
        "ChamferFeature" to "chamfer", "ShellFeature" to "shell", "HoleFeature" to "hole", "BoxFeature" to "box",
        "CylinderFeature" to "cylinder", "PatternFeature" to "pattern", "MirrorFeature" to "mirror"
    )

    fun featureName(type: String) = FEATURE_NAMES[type] ?: type.removeSuffix("Feature").lowercase()

    private fun arr(a: JSONArray?): List<JSONObject> =
        if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    fun fmt(v: Double): String = if (abs(v - Math.rint(v)) < 0.005) Math.rint(v).toLong().toString() else "%.2f".format(v)

    /** Sorted extents of a body's bounding box, largest first. */
    fun extents(body: JSONObject): List<Double>? {
        val bb = body.optJSONObject("bbox") ?: return null
        val mn = bb.optJSONArray("min") ?: return null
        val mx = bb.optJSONArray("max") ?: return null
        if (mn.length() < 3 || mx.length() < 3) return null
        return (0 until 3).map { mx.getDouble(it) - mn.getDouble(it) }.sortedDescending()
    }

    fun largestBody(inspect: JSONObject): JSONObject? =
        arr(inspect.optJSONArray("bodies")).maxByOrNull { it.optDouble("volume_mm3", 0.0) }

    fun run(spec: JSONObject, inspect: JSONObject): Result {
        val out = mutableListOf<Line>()
        val bodies = arr(inspect.optJSONArray("bodies")).filter { it.optBoolean("closed", true) }
        val timeline = arr(inspect.optJSONArray("timeline")).filter { !it.optBoolean("suppressed") && !it.optBoolean("rolled_back") }
        val big = largestBody(inspect)

        val broken = timeline.filter { it.has("error") && !it.isNull("error") }
        if (broken.isNotEmpty()) out += Line(false, "${broken.first().optString("name")} has an error in the history. Open it and fix it, or undo it.")

        if (spec.has("bodies")) {
            val want = spec.optInt("bodies")
            out += Line(bodies.size == want, "$want solid bod${if (want == 1) "y" else "ies"} (you have ${bodies.size})")
        }
        spec.optJSONObject("features")?.let { f ->
            for (type in f.keys()) {
                val want = f.optInt(type, 1)
                val have = timeline.count { it.optString("type") == type }
                out += Line(have >= want, "${if (want > 1) "$want " else "a "}${featureName(type)}${if (want > 1) "s" else ""} in the history (found $have)")
            }
        }
        spec.optJSONArray("size")?.let { s ->
            val tol = spec.optDouble("tol", 0.5)
            val want = (0 until s.length()).map { s.getDouble(it) }.sortedDescending()
            val have = big?.let { extents(it) }
            if (have == null) out += Line(false, "a part that is ${want.joinToString(" × ") { fmt(it) }} mm (there is no body yet)")
            else {
                val ok = want.size == 3 && want.indices.all { abs(want[it] - have[it]) <= tol }
                out += Line(ok, "size ${want.joinToString(" × ") { fmt(it) }} mm (yours is ${have.joinToString(" × ") { fmt(it) }})")
            }
        }
        if (spec.optBoolean("sketch_defined")) {
            val sk = arr(inspect.optJSONArray("sketches")).maxByOrNull { it.optInt("id") }
            if (sk == null) out += Line(false, "a fully defined sketch (there is no sketch yet)")
            else {
                val dof = sk.optInt("dof", -1)
                out += Line(dof == 0, if (dof == 0) "${sk.optString("name")} is fully defined" else
                    "${sk.optString("name")} still has $dof degree${if (dof == 1) "" else "s"} of freedom: add dimensions or constraints until it reads 0")
            }
        }
        spec.optJSONArray("params")?.let { p ->
            val names = arr(inspect.optJSONArray("params")).map { it.optString("name").lowercase() }.toSet()
            for (i in 0 until p.length()) {
                val n = p.optString(i)
                out += Line(n.lowercase() in names, "a parameter named $n")
            }
        }
        spec.optJSONArray("volume")?.let { v ->
            val vol = big?.optDouble("volume_mm3", 0.0) ?: 0.0
            val lo = v.optDouble(0, 0.0)
            val hi = v.optDouble(1, Double.MAX_VALUE)
            out += Line(vol in lo..hi, "volume between ${fmt(lo)} and ${fmt(hi)} mm³ (yours is ${fmt(vol)})")
        }
        if (spec.has("faces_min")) {
            val want = spec.optInt("faces_min")
            val have = big?.optInt("faces", 0) ?: 0
            out += Line(have >= want, "at least $want faces on the part (it has $have)")
        }
        if (out.isEmpty()) out += Line(bodies.isNotEmpty(), if (bodies.isNotEmpty()) "there is a solid part" else "there is no solid part yet")
        return Result(out)
    }

    /** A short plain-text picture of the design for the coach's context. */
    fun describe(inspect: JSONObject): String = buildString {
        append("Design \"${inspect.optString("name", "Untitled")}\", units ${inspect.optString("units", "mm")}\n")
        val tl = arr(inspect.optJSONArray("timeline"))
        append("History (${tl.size}): ")
        append(tl.joinToString(", ") { t ->
            t.optString("name") + (if (t.optBoolean("suppressed")) " (suppressed)" else "") +
                (if (t.has("error") && !t.isNull("error")) " (ERROR: ${t.opt("error")})" else "")
        }.ifEmpty { "empty" })
        append('\n')
        val bodies = arr(inspect.optJSONArray("bodies"))
        if (bodies.isEmpty()) append("Bodies: none\n")
        bodies.forEach { b ->
            val bb = b.optJSONObject("bbox")
            val mn = bb?.optJSONArray("min"); val mx = bb?.optJSONArray("max")
            val box = if (mn != null && mx != null && mn.length() == 3 && mx.length() == 3)
                " from [${(0..2).joinToString(",") { fmt(mn.getDouble(it)) }}] to [${(0..2).joinToString(",") { fmt(mx.getDouble(it)) }}]" else ""
            append("Body ${b.optString("name")}: ${if (b.optBoolean("closed", true)) "solid" else "open"}, ${b.optInt("faces")} faces, " +
                "volume ${fmt(b.optDouble("volume_mm3", 0.0))} mm³$box\n")
        }
        arr(inspect.optJSONArray("sketches")).forEach { s ->
            append("Sketch ${s.optString("name")}: ${s.optInt("curves")} curves, ${s.optInt("profiles")} closed profiles, dof ${s.optInt("dof")}, ${s.optString("status")}\n")
        }
        val params = arr(inspect.optJSONArray("params"))
        if (params.isNotEmpty()) append("Parameters: " + params.joinToString(", ") { "${it.optString("name")} = ${it.optString("expression")}" } + "\n")
        val active = inspect.optJSONObject("active_sketch")
        if (active != null && active.length() > 0) append("Jon is editing a sketch right now: ${active}\n".take(300))
        val sel = inspect.optJSONArray("selection")
        if (sel != null && sel.length() > 0) append("Selected: ${sel.toString().take(300)}\n")
        append("Undo steps: ${inspect.optInt("undo")}\n")
    }
}
