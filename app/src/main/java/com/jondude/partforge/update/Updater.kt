package com.jondude.partforge.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.jondude.partforge.BuildConfig
import com.jondude.partforge.core.Http
import com.jondude.partforge.core.Versions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Checks this repo's latest GitHub Release and installs its APK, so Jon never opens GitHub. */
object Updater {
    private const val REPO = "Jondude1/part-forge-"

    data class Release(val tag: String, val url: String)

    val available = MutableStateFlow<Release?>(null)
    /** -1 idle, 0..1 downloading */
    val progress = MutableStateFlow(-1f)
    val status = MutableStateFlow("")
    private var lastCheck = 0L

    suspend fun check(force: Boolean = false): Release? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!force && now - lastCheck < 30 * 60_000) return@withContext available.value
        lastCheck = now
        try {
            val conn = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            if (conn.responseCode != 200) {
                status.value = "Update check failed (${conn.responseCode})"
                conn.disconnect()
                return@withContext null
            }
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            conn.disconnect()
            val tag = json.optString("tag_name")
            var apk: String? = null
            json.optJSONArray("assets")?.let { assets ->
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) { apk = a.optString("browser_download_url"); break }
                }
            }
            val url = apk
            val rel = if (url != null && Versions.isNewer(tag, BuildConfig.VERSION_CODE)) Release(tag, url) else null
            available.value = rel
            status.value = if (rel == null) "Up to date (${BuildConfig.VERSION_NAME})" else "Update $tag available"
            rel
        } catch (e: Exception) {
            status.value = "Update check failed"
            null
        }
    }

    suspend fun downloadAndInstall(ctx: Context, rel: Release) {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            status.value = "Allow installs from PartForge, then tap Update again"
            return
        }
        val file = withContext(Dispatchers.IO) {
            try {
                progress.value = 0f
                val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val out = File(dir, "PartForge-${rel.tag}.apk")
                val conn = Http.open(rel.url)
                val total = conn.contentLengthLong
                conn.inputStream.use { input ->
                    out.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            if (total > 0) progress.value = done.toFloat() / total
                        }
                    }
                }
                conn.disconnect()
                out
            } catch (e: Exception) {
                status.value = "Download failed: ${e.message}"
                null
            } finally {
                progress.value = -1f
            }
        } ?: return
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", file)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
