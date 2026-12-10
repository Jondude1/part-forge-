package com.jondude.partforge.engine

import android.content.Context
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import java.io.BufferedInputStream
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
        val f = EngineFiles.resolve(engineDir, path)
        if (f == null) { Diag.line("not found: /engine/$path"); return@PathHandler notFound() }
        val mime = EngineFiles.mimeOf(f.name)
        val enc = if (mime.startsWith("text/") || mime.endsWith("json") || mime.endsWith("javascript") || mime.endsWith("+xml")) "utf-8" else null
        val headers = mapOf("Cache-Control" to "no-cache", "Access-Control-Allow-Origin" to ORIGIN)
        if (f.name == EngineSpec.ENTRY) {
            // Served without the wasm preload (which reads the 220 MB file a second time) and
            // without the web build's offline copy and service worker; see EngineFiles.prepareIndex.
            val html = EngineFiles.prepareIndex(f.readText())
            Diag.line("serving the engine page")
            return@PathHandler WebResourceResponse(mime, enc, 200, "OK", headers, ByteArrayInputStream(html.toByteArray()))
        }
        val big = f.length() > 8L * 1024 * 1024
        if (big) {
            Diag.line("serving ${f.name} (${f.length() / 1_000_000} MB)")
            Diag.wasmTotal.value = f.length()
        }
        val raw = BufferedInputStream(FileInputStream(f), 1 shl 20)
        val stream = if (big) Diag.Counting(raw) { n -> Diag.wasmServed.value = n } else raw
        WebResourceResponse(mime, enc, 200, "OK", headers + ("Content-Length" to f.length().toString()), stream)
    }

    // PartForge's own pages live in assets/pf/. The loader hands a handler only the part of the path
    // after /pf/, so AssetsPathHandler would look for them at the top of assets/ and find nothing.
    private val assets = ctx.assets
    private val pfHandler = WebViewAssetLoader.PathHandler { path ->
        val asset = EngineFiles.pfAsset(path)
        if (asset == null) { Diag.line("not found: /pf/$path"); return@PathHandler notFound() }
        try {
            val mime = EngineFiles.mimeOf(asset)
            val enc = if (mime.startsWith("text/") || mime.endsWith("javascript")) "utf-8" else null
            WebResourceResponse(mime, enc, 200, "OK", mapOf("Cache-Control" to "no-cache"), assets.open(asset))
        } catch (e: java.io.IOException) {
            Diag.line("not found: /pf/$path")
            notFound()
        }
    }

    val loader: WebViewAssetLoader = WebViewAssetLoader.Builder()
        .setDomain(HOST)
        .addPathHandler("/engine/", engineHandler)
        .addPathHandler("/pf/", pfHandler)
        .build()
}
