package com.jondude.partforge.engine

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Plain-JVM file work for installing the engine, kept apart from Android so it can be unit tested. */
object EngineFiles {

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * The path an entry unpacks to, or null to skip it. Strips [top], and refuses anything that would
     * land outside [dest] (zip slip), absolute paths and parent references.
     */
    fun target(dest: File, entryName: String, top: String): File? {
        val name = entryName.replace('\\', '/')
        if (!name.startsWith(top)) return null
        val rel = name.removePrefix(top)
        if (rel.isEmpty()) return null
        if (rel.startsWith("/") || rel.split('/').any { it == ".." }) return null
        val out = File(dest, rel)
        val root = dest.canonicalPath + File.separator
        return if (out.canonicalPath.startsWith(root)) out else null
    }

    /** Unpacks [zip] into [dest] (which is emptied first). Returns how many files were written. */
    fun unzip(zip: InputStream, dest: File, top: String, onFile: (String) -> Unit = {}): Int {
        if (dest.exists()) dest.deleteRecursively()
        dest.mkdirs()
        var count = 0
        ZipInputStream(zip.buffered(1 shl 16)).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                val out = target(dest, e.name, top)
                if (out != null) {
                    if (e.isDirectory) out.mkdirs()
                    else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zin.copyTo(it, 1 shl 16) }
                        count++
                        onFile(out.name)
                    }
                }
                zin.closeEntry()
            }
        }
        return count
    }

    private val MIME = mapOf(
        "html" to "text/html", "js" to "text/javascript", "mjs" to "text/javascript", "css" to "text/css",
        "wasm" to "application/wasm", "json" to "application/json", "webmanifest" to "application/manifest+json",
        "svg" to "image/svg+xml", "png" to "image/png", "ico" to "image/x-icon", "ttf" to "font/ttf",
        "otf" to "font/otf", "woff" to "font/woff", "woff2" to "font/woff2", "txt" to "text/plain", "md" to "text/plain"
    )

    fun mimeOf(path: String): String = MIME[path.substringAfterLast('.', "").lowercase()] ?: "application/octet-stream"

    /** A request path under the engine folder, or null if it tries to leave it. */
    fun resolve(root: File, path: String): File? {
        val clean = path.substringBefore('?').substringBefore('#').trimStart('/').ifEmpty { "index.html" }
        if (clean.split('/').any { it == ".." }) return null
        val f = File(root, clean)
        return if (f.canonicalPath.startsWith(root.canonicalPath + File.separator) && f.isFile) f else null
    }

    /** Removes the page's `<link rel="preload">` of the wasm, leaving everything else as it is. */
    fun dropWasmPreload(html: String): String =
        html.replace(Regex("""<link\s+rel="preload"[^>]*?_bg\.wasm"[^>]*>"""), "")

    /**
     * The engine page as PartForge serves it. The web build's offline support keeps its own copy of
     * the 220 MB wasm (read into memory, hashed and stored again) and installs a service worker;
     * on the tablet every file is already local, so both only cost memory and time.
     */
    fun prepareIndex(html: String): String =
        dropWasmPreload(html).replace("""if ("serviceWorker" in navigator) {""", "if (false) {")

    /** The asset that serves /pf/[path], or null for a path that would leave assets/pf/. */
    fun pfAsset(path: String): String? {
        val p = path.substringBefore('?').substringBefore('#').trimStart('/')
        if (p.isEmpty() || p.contains('\\') || p.split('/').any { it == ".." || it.isEmpty() }) return null
        return "pf/$p"
    }
}
