package com.callscribe.app.core

enum class CallType(val label: String) {
    PHONE("Normal phone call"), WHATSAPP("WhatsApp call");

    companion object {
        fun fromName(name: String?): CallType = entries.firstOrNull { it.name == name } ?: PHONE
    }
}

enum class ShizukuStatus(val label: String) {
    NOT_INSTALLED("Shizuku not installed"), NOT_RUNNING("Shizuku not running"),
    PERMISSION_NEEDED("Shizuku permission needed"), READY("Shizuku ready");

    companion object {
        fun from(installed: Boolean, running: Boolean, granted: Boolean): ShizukuStatus = when {
            running && granted -> READY
            running -> PERMISSION_NEEDED
            !installed -> NOT_INSTALLED
            else -> NOT_RUNNING
        }
    }
}

/** App source IDs, deliberately distinct from Android's unprivileged audio source IDs. */
object ShizukuSources {
    const val VOICE_CALL = 104
    const val UPLINK_DOWNLINK = 123
    const val REMOTE_SUBMIX = 108
    const val PLAYBACK = 110
    val all = listOf(VOICE_CALL, UPLINK_DOWNLINK, REMOTE_SUBMIX, PLAYBACK)

    fun isShizuku(source: Int): Boolean = source in all
    fun supported(source: Int, sdk: Int): Boolean = source in all && (source != PLAYBACK || sdk >= 33)

    fun name(source: Int): String = when (source) {
        VOICE_CALL -> "Shizuku · VOICE_CALL"
        UPLINK_DOWNLINK -> "Shizuku · VOICE_DOWNLINK + VOICE_UPLINK"
        REMOTE_SUBMIX -> "Shizuku · REMOTE_SUBMIX + mic"
        PLAYBACK -> "Shizuku · AudioPlaybackCapture + mic"
        else -> "Unknown source"
    }

    fun description(source: Int): String = when (source) {
        VOICE_CALL -> "Combined telephony audio. Both channels contain the call."
        UPLINK_DOWNLINK -> "Separate telephony streams: left = You, right = Them."
        REMOTE_SUBMIX -> "Device output plus voice-communication mic: left = You, right = Them. Output capture may affect playback on some phones."
        PLAYBACK -> "Shell playback capture including voice communication, plus mic. Left = You, right = Them. Android 13+."
        else -> ""
    }

    /** vivo's direct WhatsApp VoIP route exposes no call output to shell playback capture. */
    fun availableFor(type: CallType, sdk: Int, manufacturer: String): List<Int> =
        if (type == CallType.WHATSAPP && manufacturer.lowercase(java.util.Locale.ROOT) in setOf("vivo", "iqoo")) emptyList()
        else all.filter { supported(it, sdk) }

    fun fallbackOrder(type: CallType, preferred: Int?, sdk: Int, manufacturer: String = ""): List<Int> {
        val defaults = if (type == CallType.WHATSAPP) listOf(VOICE_CALL, REMOTE_SUBMIX, PLAYBACK, UPLINK_DOWNLINK) else all
        return (listOfNotNull(preferred) + defaults).filter { it in availableFor(type, sdk, manufacturer) }.distinct()
    }
}

object ShizukuRecordingDecision {
    const val SILENCE_WINDOW_MS = 5_000L
    const val SILENCE_PEAK = 64 // ~-54 dBFS for signed 16-bit PCM

    fun useShizuku(enabled: Boolean, status: ShizukuStatus, savedSource: Int? = null): Boolean =
        enabled && status == ShizukuStatus.READY && (savedSource == null || ShizukuSources.isShizuku(savedSource))

    fun normalOrder(preferred: Int?, available: List<Int>): List<Int> =
        (listOfNotNull(preferred) + available).filter { it in available }.distinct()

    /** Use the remote stream's maximum since start, never a mixed mic peak or just the latest block. */
    fun shouldFallback(elapsedMs: Long, themPeak: Int, failed: Boolean = false): Boolean =
        failed || (elapsedMs >= SILENCE_WINDOW_MS && themPeak <= SILENCE_PEAK)
}
