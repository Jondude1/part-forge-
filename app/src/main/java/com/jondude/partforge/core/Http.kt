package com.jondude.partforge.core

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Small blocking HTTP helpers; call them from Dispatchers.IO. */
object Http {
    class HttpError(val code: Int, val body: String) : IOException("HTTP $code: ${body.take(200)}")

    fun postJson(url: String, body: JSONObject, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 60_000): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = minOf(timeoutMs, 10_000)
            conn.readTimeout = timeoutMs
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw HttpError(code, text)
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    fun getJson(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 15_000): JSONObject {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = minOf(timeoutMs, 10_000)
            conn.readTimeout = timeoutMs
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw HttpError(code, text)
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Opens [start] and follows redirects by hand, since GitHub sends release files to a CDN on
     * another host. [from] > 0 asks for the rest of a partly downloaded file.
     */
    fun open(start: String, from: Long = 0): HttpURLConnection {
        var url = start
        repeat(8) {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            if (from > 0) conn.setRequestProperty("Range", "bytes=$from-")
            val code = conn.responseCode
            when {
                code in 300..399 -> {
                    url = URL(URL(url), conn.getHeaderField("Location") ?: throw IOException("Redirect without a location")).toString()
                    conn.disconnect()
                }
                code == 200 || code == 206 -> return conn
                else -> { conn.disconnect(); throw IOException("HTTP $code") }
            }
        }
        throw IOException("Too many redirects")
    }
}
