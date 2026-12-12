package com.callscribe.app.core

enum class AudioRoute {
    EARPIECE, SPEAKER, BLUETOOTH, WIRED_HEADSET, UNKNOWN;

    val earbuds: Boolean get() = this == BLUETOOTH || this == WIRED_HEADSET

    companion object {
        /** Android output device types. Connected devices alone do not establish the route. */
        fun fromDeviceType(type: Int): AudioRoute = when (type) {
            1 -> EARPIECE
            2, 24, 27 -> SPEAKER // Includes safe speaker and a room-audible BLE speaker.
            7, 8, 26 -> BLUETOOTH // SCO, A2DP, LE headset.
            3, 4, 11, 12, 22 -> WIRED_HEADSET // Wired and USB outputs.
            else -> UNKNOWN
        }

        fun legacy(speaker: Boolean, bluetooth: Boolean, wired: Boolean): AudioRoute = when {
            speaker -> SPEAKER
            bluetooth -> BLUETOOTH
            wired -> WIRED_HEADSET
            else -> EARPIECE
        }
    }
}

/** Start offsets use the recording's monotonic clock, never the wall clock. */
data class AudioRouteChange(val offsetMs: Long, val route: AudioRoute, val deviceName: String? = null, val usb: Boolean = false)

data class AudioDeviceSnapshot(val route: AudioRoute, val productName: String? = null, val usb: Boolean = false)

object AudioDeviceLabels {
    fun cleanName(name: String?): String? = name?.filterNot(Char::isISOControl)?.trim()?.take(160)?.takeIf { it.isNotEmpty() }

    fun label(route: AudioRoute, name: String? = null, usb: Boolean = false, language: String = "en"): String {
        val product = cleanName(name)
        val hi = language == "hi"
        return when (route) {
            AudioRoute.EARPIECE -> if (hi) "ईयरपीस" else "Earpiece"
            AudioRoute.SPEAKER -> if (hi) "स्पीकर" else "Speaker"
            AudioRoute.BLUETOOTH -> product?.let { "Bluetooth: $it" } ?: if (hi) "Bluetooth ईयरबड्स" else "Bluetooth earbuds"
            AudioRoute.WIRED_HEADSET -> if (usb) (if (hi) "USB हेडसेट" else "USB headset") + (product?.let { ": $it" } ?: "")
                else if (hi) "तार वाले ईयरफ़ोन" else "Wired earphones"
            AudioRoute.UNKNOWN -> if (hi) "उपलब्ध नहीं" else "Unavailable"
        }
    }

    fun timeline(changes: List<AudioRouteChange>, language: String = "en"): String =
        changes.joinToString(" → ") { label(it.route, it.deviceName, it.usb, language) }
}

object AudioRouteTimeline {
    fun append(changes: List<AudioRouteChange>, route: AudioRoute, offsetMs: Long, deviceName: String? = null, usb: Boolean = false): List<AudioRouteChange> {
        val last = changes.lastOrNull()
        val name = AudioDeviceLabels.cleanName(deviceName)
        if (last?.route == route && last.deviceName == name && last.usb == usb) return changes
        val offset = if (last == null) 0L else offsetMs.coerceAtLeast(last.offsetMs)
        return changes + AudioRouteChange(offset, route, name, usb)
    }
}
