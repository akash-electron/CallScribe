package com.callscribe.app.core

import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/** MediaStore paths, relative to shared storage. Add OEM folders here, with a test. */
object BuiltInRecordings {
    val folders = listOf(
        "Recordings/Record/Call/", // vivo / iQOO
        "MIUI/sound_recorder/call_rec/", // Xiaomi
        "Recordings/Call/", "Call/", // Samsung
        "Music/Recordings/Call Recordings/", "Record/PhoneRecord/" // OnePlus / Oppo / Realme
    )

    fun matchesFolder(relativePath: String?): Boolean = relativePath != null &&
        folders.any { it.trim('/').equals(relativePath.trim('/'), ignoreCase = true) }

    /** A MediaStore row ID / DATE_ADDED may change after a rescan of the same OEM file. */
    fun sourceKey(volume: String, folder: String, name: String): String =
        "$volume/${folder.trim('/').lowercase(java.util.Locale.ROOT)}/$name"

    data class Filename(val caller: String, val time: Long)
    private val vivo = Regex("^(.+) (\\d{4}-\\d{2}-\\d{2} \\d{2}-\\d{2}-\\d{2})\\.[^.]+$")
    private val format = DateTimeFormatter.ofPattern("uuuu-MM-dd HH-mm-ss").withResolverStyle(ResolverStyle.STRICT)

    fun parseFilename(name: String, zone: ZoneId = ZoneId.systemDefault()): Filename? {
        val match = vivo.matchEntire(name) ?: return null
        val caller = match.groupValues[1].trim().takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            Filename(caller, LocalDateTime.parse(match.groupValues[2], format).atZone(zone).toInstant().toEpochMilli())
        }.getOrNull()
    }

    /** Fixed at enable time, with DATE_ADDED's second precision. Older history stays opt-in. */
    fun isOlder(addedAt: Long, enabledAt: Long, presentWhenEnabled: Boolean): Boolean =
        presentWhenEnabled || addedAt <= 0 || addedAt < enabledAt - enabledAt % 1_000 - 24 * 60 * 60 * 1_000L
}
