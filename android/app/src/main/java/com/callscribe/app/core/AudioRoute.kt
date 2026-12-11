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
data class AudioRouteChange(val offsetMs: Long, val route: AudioRoute)

object AudioRouteTimeline {
    fun append(changes: List<AudioRouteChange>, route: AudioRoute, offsetMs: Long): List<AudioRouteChange> {
        val last = changes.lastOrNull()
        if (last?.route == route) return changes
        val offset = if (last == null) 0L else offsetMs.coerceAtLeast(last.offsetMs)
        return changes + AudioRouteChange(offset, route)
    }
}
