package com.jondude.partforge.scan

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/**
 * How PartForge Camera on the phone talks to PartForge on the tablet, over the home Wi-Fi.
 *
 * The tablet listens on a TCP port and shows a QR code holding
 * `{"pfscan":1,"hosts":["192.168.1.20"],"port":40123,"key":"…"}`. The phone scans it, connects,
 * and from then on both sides send frames: a 4-byte length and a JSON header in UTF-8, then a
 * 4-byte length and that many bytes of payload (0 for none). Lengths are big-endian.
 *
 * Phone to tablet:
 *  - `{"t":"hello","key":"…","device":"Pixel 9 Pro XL","app":"1.0.3"}`
 *  - `{"t":"photo","step":"TOP","focal":2759.1,"w":4080,"h":3072}` with the JPEG as payload.
 *    `focal` is the lens's focal length in pixels for that image size (0 if unknown).
 *  - `{"t":"bye"}`
 *
 * Tablet to phone:
 *  - `{"t":"welcome","tablet":"Galaxy Tab S9","steps":[…]}` or `{"t":"refused","why":"…"}`
 *  - `{"t":"checked","step":"TOP","ok":true,"message":"…"}` after each photo
 *  - `{"t":"status","steps":{"TOP":"ok","BOTTOM":"missing",…},"ready":false}` whenever it changes
 *
 * `steps` lists the photos in order, each `{"id":"TOP","label":"Top","how":"…","required":true}`.
 */
object Link {
    const val VERSION = 1
    private const val MAX_HEADER = 64 * 1024
    private const val MAX_PAYLOAD = 40 * 1024 * 1024

    class Frame(val header: String, val payload: ByteArray)

    fun write(out: DataOutputStream, header: String, payload: ByteArray = ByteArray(0)) {
        val h = header.toByteArray(Charsets.UTF_8)
        synchronized(out) {
            out.writeInt(h.size); out.write(h)
            out.writeInt(payload.size); out.write(payload)
            out.flush()
        }
    }

    fun read(inp: DataInputStream): Frame {
        val hl = inp.readInt()
        if (hl !in 0..MAX_HEADER) throw IOException("bad header length $hl")
        val h = ByteArray(hl); inp.readFully(h)
        val pl = inp.readInt()
        if (pl !in 0..MAX_PAYLOAD) throw IOException("bad payload length $pl")
        val p = ByteArray(pl); inp.readFully(p)
        return Frame(String(h, Charsets.UTF_8), p)
    }
}
