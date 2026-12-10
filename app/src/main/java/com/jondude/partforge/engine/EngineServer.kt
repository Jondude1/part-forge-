package com.jondude.partforge.engine

import android.content.Context
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream

/**
 * Serves the engine and PartForge's own pages from https://appassets.androidplatform.net, so the
 * page is a secure context (SolidCraft needs that for its file storage and WebGPU) without any server.
 */
class EngineServer(ctx: Context, private val engineDir: File) {
    companion object {
        const val HOST = "appassets.androidplatform.net"
        const val ORIGIN = "https://$HOST"
        const val BOOT = "$ORIGIN/pf/boot.html"
    }

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found",
        mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(ByteArray(0)))

    private val engineHandler = WebViewAssetLoader.PathHandler { path ->
        // No service worker: every file is already on the tablet.
        if (path == "sw.js" || path.endsWith("/sw.js")) return@PathHandler notFound()
        val f = EngineFiles.resolve(engineDir, path) ?: return@PathHandler notFound()
        val mime = EngineFiles.mimeOf(f.name)
        val enc = if (mime.startsWith("text/") || mime.endsWith("json") || mime.endsWith("javascript") || mime.endsWith("+xml")) "utf-8" else null
        WebResourceResponse(mime, enc, 200, "OK",
            mapOf("Content-Length" to f.length().toString(), "Cache-Control" to "no-cache", "Access-Control-Allow-Origin" to ORIGIN),
            FileInputStream(f))
    }

    val loader: WebViewAssetLoader = WebViewAssetLoader.Builder()
        .setDomain(HOST)
        .addPathHandler("/engine/", engineHandler)
        .addPathHandler("/pf/", WebViewAssetLoader.AssetsPathHandler(ctx))
        .build()
}
