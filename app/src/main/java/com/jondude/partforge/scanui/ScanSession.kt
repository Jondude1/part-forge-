package com.jondude.partforge.scanui

import android.graphics.Bitmap
import com.jondude.partforge.core.Prefs
import com.jondude.partforge.engine.Diag
import com.jondude.partforge.scan.Link
import com.jondude.partforge.scan.PhotoCheck
import com.jondude.partforge.scan.Scan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * One photo scan: the photos so far, the phone's connection, and the part built from them.
 *
 * The tablet listens on the home Wi-Fi only while the scan screen is open. The phone finds it from
 * the QR code, which also carries a one-time key; a connection without that key is closed.
 */
object ScanSession {
    enum class State { EMPTY, CHECKING, OK, BAD }

    class Slot(val rest: Scan.Rest, val state: State = State.EMPTY, val message: String = "", val thumb: Bitmap? = null, val view: Scan.View? = null, val viaPhone: Boolean = false)

    /** What the QR code holds, and where the tablet can be reached. */
    class Pairing(val qr: String, val hosts: List<String>, val port: Int)

    val slots = MutableStateFlow(Scan.ORDER.associateWith { Slot(it) })
    val pairing = MutableStateFlow<Pairing?>(null)
    /** The phone that's connected now, by the name it gave. */
    val phone = MutableStateFlow<String?>(null)
    val problem = MutableStateFlow<String?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val checking = Mutex()
    private var server: ServerSocket? = null
    private var serverJob: Job? = null
    @Volatile private var client: Socket? = null
    @Volatile private var out: DataOutputStream? = null
    private var key = ""

    val required = Scan.REQUIRED
    fun ready(s: Map<Scan.Rest, Slot> = slots.value) = required.all { s[it]?.state == State.OK }

    /** Starts listening for the phone, if it isn't already. */
    fun open() {
        if (server != null) return
        val hosts = localAddresses()
        if (hosts.isEmpty()) { problem.value = "The tablet isn't on Wi-Fi, so the phone can't reach it. You can still add photos from the gallery."; return }
        val ss = try { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(0)) } } catch (e: Exception) {
            problem.value = "The tablet couldn't open a connection for the phone (${e.message})."; return
        }
        server = ss
        key = randomKey()
        val qr = JSONObject().put("pfscan", Link.VERSION).put("hosts", JSONArray(hosts)).put("port", ss.localPort).put("key", key).toString()
        pairing.value = Pairing(qr, hosts, ss.localPort)
        problem.value = null
        serverJob = scope.launch {
            while (!ss.isClosed) {
                val s = try { ss.accept() } catch (e: Exception) { break }
                // One phone at a time: a new connection replaces the old one.
                runCatching { client?.close() }
                client = s
                launch { serve(s) }
            }
        }
        Diag.line("scan: listening on ${hosts.joinToString()}:${ss.localPort}")
    }

    /** Stops listening; the photos stay until [clear]. */
    fun close() {
        runCatching { client?.close() }
        runCatching { server?.close() }
        serverJob?.cancel()
        client = null; out = null; server = null; serverJob = null
        pairing.value = null
        phone.value = null
    }

    fun clear() {
        slots.value = Scan.ORDER.associateWith { Slot(it) }
        sendStatus()
    }

    fun remove(rest: Scan.Rest) {
        slots.value = slots.value + (rest to Slot(rest))
        sendStatus()
    }

    /** A photo from the gallery for one step. */
    fun addFromGallery(rest: Scan.Rest, jpeg: ByteArray) {
        scope.launch { accept(rest, jpeg, null, 0, 0, viaPhone = false) }
    }

    private suspend fun serve(s: Socket) {
        try {
            s.tcpNoDelay = true
            s.soTimeout = 0
            val inp = DataInputStream(BufferedInputStream(s.getInputStream(), 1 shl 16))
            val o = DataOutputStream(BufferedOutputStream(s.getOutputStream(), 1 shl 14))
            s.soTimeout = 15_000
            val hello = JSONObject(Link.read(inp).header)
            if (hello.optString("t") != "hello" || !same(hello.optString("key"), key)) {
                Link.write(o, JSONObject().put("t", "refused").put("why", "This isn't the code on the tablet's screen. Scan the QR code again.").toString())
                s.close(); return
            }
            s.soTimeout = 0
            out = o
            phone.value = hello.optString("device").take(60).ifBlank { "your phone" }
            Diag.line("scan: ${phone.value} connected")
            val steps = JSONArray()
            for (r in Scan.ORDER) steps.put(JSONObject().put("id", r.name).put("label", r.label).put("how", r.how).put("required", r in required))
            Link.write(o, JSONObject().put("t", "welcome").put("tablet", android.os.Build.MODEL).put("steps", steps).toString())
            sendStatus()
            while (!s.isClosed) {
                val f = Link.read(inp)
                val h = JSONObject(f.header)
                when (h.optString("t")) {
                    "photo" -> {
                        val rest = runCatching { Scan.Rest.valueOf(h.optString("step")) }.getOrNull()
                        if (rest == null || f.payload.isEmpty()) {
                            Link.write(o, JSONObject().put("t", "checked").put("step", h.optString("step")).put("ok", false).put("message", "The tablet didn't understand that photo. Take it again.").toString())
                            continue
                        }
                        accept(rest, f.payload, h.optDouble("focal", 0.0).takeIf { it > 0 }, h.optInt("w"), h.optInt("h"), viaPhone = true)
                    }
                    "remove" -> runCatching { Scan.Rest.valueOf(h.optString("step")) }.getOrNull()?.let { remove(it) }
                    "bye" -> break
                }
            }
        } catch (e: Exception) {
            Diag.line("scan: phone connection ended (${e.message})")
        } finally {
            runCatching { s.close() }
            if (client === s) { client = null; out = null; phone.value = null }
        }
    }

    private suspend fun accept(rest: Scan.Rest, jpeg: ByteArray, focal: Double?, w: Int, h: Int, viaPhone: Boolean) {
        slots.value = slots.value + (rest to Slot(rest, State.CHECKING, "Checking the photo…", viaPhone = viaPhone))
        sendStatus()
        val slot = checking.withLock {
            try {
                val d = Photos.decode(jpeg, focal, w, h)
                if (d == null) Slot(rest, State.BAD, "That file isn't a photo the tablet can read.", viaPhone = viaPhone)
                else {
                    val c = PhotoCheck.check(d.rgb, rest, d.focal, Prefs.boardScale.toDouble())
                    val msg = if (c.ok && d.focal == null) c.message + " The photo doesn't say its lens size, so heights may be off a little." else c.message
                    Slot(rest, if (c.ok) State.OK else State.BAD, msg, d.thumb, c.view, viaPhone)
                }
            } catch (e: OutOfMemoryError) {
                Slot(rest, State.BAD, "The photo was too big for the tablet to check.", viaPhone = viaPhone)
            } catch (e: Exception) {
                Diag.line("scan: checking ${rest.name} failed: ${e.message}")
                Slot(rest, State.BAD, "The tablet couldn't check that photo. Take it again.", viaPhone = viaPhone)
            }
        }
        slots.value = slots.value + (rest to slot)
        Diag.line("scan: ${rest.name} ${slot.state}: ${slot.message}")
        out?.let { o -> runCatching { Link.write(o, JSONObject().put("t", "checked").put("step", rest.name).put("ok", slot.state == State.OK).put("message", slot.message).toString()) } }
        sendStatus()
    }

    private fun sendStatus() {
        val o = out ?: return
        val s = slots.value
        val steps = JSONObject()
        for ((r, slot) in s) steps.put(r.name, when (slot.state) { State.EMPTY -> "missing"; State.CHECKING -> "checking"; State.OK -> "ok"; State.BAD -> "retake" })
        scope.launch { runCatching { Link.write(o, JSONObject().put("t", "status").put("steps", steps).put("ready", ready(s)).toString()) } }
    }

    /** Tells the phone the part was built, so it can say so and stop. */
    fun sendBuilt(message: String) {
        val o = out ?: return
        scope.launch { runCatching { Link.write(o, JSONObject().put("t", "built").put("message", message).toString()) } }
    }

    private fun localAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }
            .map { it.hostAddress ?: "" }
            .filter { it.isNotBlank() }
            .distinct()
    }.getOrDefault(emptyList())

    private fun randomKey(): String {
        val b = ByteArray(12); SecureRandom().nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    private fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
}
