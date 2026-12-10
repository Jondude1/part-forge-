package com.jondude.partforge.engine

/**
 * The SolidCraft web build PartForge runs. It is pinned to one release and checked by SHA-256,
 * because 0.60.0 crashes on fillets and chamfers in a browser (it tries to start a thread).
 * SolidCraft is MIT/Apache-2.0 by Tangency Labs; its name and logo stay theirs.
 */
object EngineSpec {
    const val VERSION = "0.58.0"
    const val URL = "https://github.com/tangency-labs/solidcraft/releases/download/v0.58.0/solidcraft-web-0.58.0.zip"
    const val SHA256 = "dbe8ce5a5e09e1f4cb52e49ffbeee5b8b429dcf7070f5f9acb90fe9b677eecbf"
    const val SIZE = 97_785_339L
    /** Every entry in the zip sits under this folder; it is stripped when unpacking. */
    const val TOP = "solidcraft-web-0.58.0/"
    /** The file that must exist for an unpacked engine to count as whole. */
    const val ENTRY = "index.html"
}
