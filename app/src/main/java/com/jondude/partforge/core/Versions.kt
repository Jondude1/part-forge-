package com.jondude.partforge.core

/** Release tags are v1.0.<run>, and the run number is the app's versionCode. */
object Versions {
    fun tagNumber(tag: String): Int =
        Regex("(\\d+)\\D*$").find(tag.trim())?.groupValues?.get(1)?.toIntOrNull() ?: -1

    fun isNewer(tag: String, versionCode: Int): Boolean = tagNumber(tag) > versionCode
}
