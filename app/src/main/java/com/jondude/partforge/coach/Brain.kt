package com.jondude.partforge.coach

import android.util.Base64
import com.jondude.partforge.core.Http
import com.jondude.partforge.core.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The coach's model. Like Life OS: Nexus (ATLAS on Jon's own machine, over Tailscale) and Claude
 * with Jon's API key, the first that answers wins. A turn with a picture goes to Claude, since the
 * Nexus endpoint takes text only.
 */
object Brain {
    private val FALLBACK_MODELS = setOf("claude-opus-5-5", "claude-opus-5", "claude-fable-5-2", "claude-fable-5-1", "claude-sonnet-5-5")

    data class Turn(val role: String, val text: String, val jpeg: ByteArray? = null)

    val nexusConfigured get() = Prefs.atlasUrl.isNotBlank()
    val claudeConfigured get() = Prefs.claudeKey.isNotBlank()
    val configured get() = nexusConfigured || claudeConfigured
    val canSee get() = claudeConfigured

    var lastRoute = ""
        private set

    suspend fun ask(system: String, turns: List<Turn>): String = withContext(Dispatchers.IO) {
        val hasImage = turns.any { it.jpeg != null }
        val order = if (hasImage || Prefs.brainOrder == "claude") listOf("claude", "nexus") else listOf("nexus", "claude")
        val errors = mutableListOf<String>()
        for (b in order) {
            try {
                val r = when (b) {
                    "nexus" -> if (nexusConfigured) nexus(system, turns) else null
                    else -> if (claudeConfigured) claude(system, turns) else null
                }
                if (!r.isNullOrBlank()) { lastRoute = if (b == "nexus") "Nexus" else "Claude"; return@withContext r }
            } catch (e: Exception) {
                errors += (if (b == "nexus") "Nexus: " else "Claude: ") + (e.message ?: e.javaClass.simpleName).take(120)
            }
        }
        throw IllegalStateException(
            if (errors.isEmpty()) "No AI is set up yet. Add your Nexus address or a Claude API key in Settings."
            else "I couldn't reach an AI. " + errors.joinToString("; ")
        )
    }

    private fun nexus(system: String, turns: List<Turn>): String {
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        turns.forEach {
            val text = if (it.jpeg != null) it.text + "\n[A picture was attached, but this brain can't see pictures.]" else it.text
            msgs.put(JSONObject().put("role", if (it.role == "user") "user" else "assistant").put("content", text))
        }
        val headers = if (Prefs.nexusToken.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer ${Prefs.nexusToken}")
        val r = Http.postJson("${Prefs.atlasUrl}/atlas/ask-claude", JSONObject().put("messages", msgs), headers, 240_000)
        return r.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty().trim()
    }

    private fun claude(system: String, turns: List<Turn>): String {
        // Claude wants alternating roles starting with the user, so neighbours with the same role are merged.
        val msgs = JSONArray()
        var lastRole = ""
        for (t in turns.dropWhile { it.role != "user" }) {
            val role = if (t.role == "user") "user" else "assistant"
            val blocks = if (role == lastRole) msgs.getJSONObject(msgs.length() - 1).getJSONArray("content")
                else JSONArray().also { msgs.put(JSONObject().put("role", role).put("content", it)) }
            if (t.jpeg != null && role == "user") blocks.put(JSONObject().put("type", "image").put("source", JSONObject()
                .put("type", "base64").put("media_type", "image/jpeg").put("data", Base64.encodeToString(t.jpeg, Base64.NO_WRAP))))
            blocks.put(JSONObject().put("type", "text").put("text", t.text.ifBlank { "(no text)" }))
            lastRole = role
        }
        val model = Prefs.claudeModel
        val body = JSONObject().put("model", model).put("max_tokens", 16000).put("system", system).put("messages", msgs)
            // Opus 5.5 defaults to medium effort; say so explicitly so a model change keeps the same depth.
            .put("output_config", JSONObject().put("effort", "medium"))
        val headers = mutableMapOf("x-api-key" to Prefs.claudeKey, "anthropic-version" to "2023-06-01")
        if (model in FALLBACK_MODELS) {
            // If a safety check declines the request, the server retries it on a suitable model.
            body.put("fallbacks", "default")
            headers["anthropic-beta"] = "server-side-fallback-2026-07-01"
        }
        val r = Http.postJson("https://api.anthropic.com/v1/messages", body, headers, 240_000)
        if (r.optString("stop_reason") == "refusal")
            throw IllegalStateException("Claude declined this request" + (r.optJSONObject("stop_details")?.optString("explanation")?.let { ": $it" } ?: ""))
        val content = r.optJSONArray("content") ?: return ""
        return (0 until content.length()).mapNotNull { content.optJSONObject(it) }
            .filter { it.optString("type") == "text" }.joinToString("") { it.optString("text") }.trim()
    }
}
