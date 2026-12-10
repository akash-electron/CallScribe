package com.callscribe.app.core

import java.util.Locale

/** Never interpolate the manufacturer into advice or diagnostics. */
enum class BatteryBrand {
    XIAOMI, OPPO, VIVO, REALME, ONEPLUS, SAMSUNG, HUAWEI, GENERIC;

    companion object {
        fun from(manufacturer: String): BatteryBrand = when (manufacturer.trim().lowercase(Locale.ROOT)) {
            "xiaomi", "redmi", "poco" -> XIAOMI
            "oppo" -> OPPO
            "vivo", "iqoo" -> VIVO
            "realme" -> REALME
            "oneplus" -> ONEPLUS
            "samsung" -> SAMSUNG
            "huawei", "honor" -> HUAWEI
            else -> GENERIC
        }
    }
}

/** Only typed component/permission state can enter the copyable report. */
data class DiagnosticStatus(
    val sdk: Int,
    val brand: BatteryBrand,
    val microphone: Boolean,
    val phone: Boolean,
    val notifications: Boolean,
    val accessibility: Boolean,
    val batteryExempt: Boolean,
    val paired: Boolean,
    val shizuku: ShizukuStatus
) {
    fun report(appVersion: String): String {
        val version = appVersion.takeIf { it.matches(Regex("[0-9]+(?:\\.[0-9]+){0,3}(?:-[a-zA-Z]+)?")) } ?: "unknown"
        return listOf(
            "CallScribe $version", "Android SDK: ${sdk.coerceIn(1, 999)}",
            "Device: ${brand.name} Android phone", "Audio devices: system microphone / call audio",
            "Microphone permission: $microphone", "Phone permission: $phone", "Notifications permission: $notifications",
            "Accessibility call detection: $accessibility", "Battery unrestricted: $batteryExempt",
            "Desktop securely paired: $paired", "Shizuku: ${shizuku.name}",
            "Personal data, custom device names and device identifiers are excluded."
        ).joinToString("\n")
    }
}
