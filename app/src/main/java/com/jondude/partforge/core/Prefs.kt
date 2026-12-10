package com.jondude.partforge.core

import android.content.Context
import android.content.SharedPreferences

/** Settings kept on the tablet. The keys never leave it except in the requests they authorize. */
object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("partforge", Context.MODE_PRIVATE)
    }

    private fun s(k: String, d: String = "") = sp.getString(k, d) ?: d
    private fun put(k: String, v: String) = sp.edit().putString(k, v).apply()

    /** Nexus over Tailscale, as in Life OS: the host, or a full ATLAS URL that overrides it. */
    var nexusHost: String get() = s("nexusHost", "100.65.202.81"); set(v) = put("nexusHost", v.trim())
    var atlasUrlOverride: String get() = s("atlasUrl"); set(v) = put("atlasUrl", v.trim())
    var nexusToken: String get() = s("nexusToken"); set(v) = put("nexusToken", v.trim())
    var claudeKey: String get() = s("claudeKey"); set(v) = put("claudeKey", v.trim())
    var claudeModel: String get() = s("claudeModel", "claude-opus-5-5"); set(v) = put("claudeModel", v.trim())
    /** Which brain answers first: "nexus" or "claude". */
    var brainOrder: String get() = s("brainOrder", "nexus"); set(v) = put("brainOrder", v)

    /** auto, webgpu or webgl. Auto picks WebGPU when the tablet's WebView has it. */
    var renderer: String get() = s("renderer", "auto"); set(v) = put("renderer", v)
    var coachMode: String get() = s("coachMode", "TEACH"); set(v) = put("coachMode", v)
    var lessonId: String get() = s("lessonId"); set(v) = put("lessonId", v)
    var lessonStep: Int get() = sp.getInt("lessonStep", 0); set(v) = sp.edit().putInt("lessonStep", v).apply()
    var doneLessons: Set<String>
        get() = sp.getStringSet("doneLessons", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("doneLessons", v).apply()
    var panelOpen: Boolean get() = sp.getBoolean("panelOpen", true); set(v) = sp.edit().putBoolean("panelOpen", v).apply()
    var lastDesign: String get() = s("lastDesign"); set(v) = put("lastDesign", v)

    val atlasUrl: String
        get() = atlasUrlOverride.ifBlank { if (nexusHost.isBlank()) "" else "http://$nexusHost:8765" }.trimEnd('/')
}
