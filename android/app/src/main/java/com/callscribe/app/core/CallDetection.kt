package com.callscribe.app.core

object CallDetection {
    private val callControls = setOf(
        "end call", "hang up", "mute", "unmute", "switch camera", "turn off video",
        "turn on video", "speakerphone", "म्यूट", "अनम्यूट", "कॉल समाप्त करें", "कॉल काटें"
    )

    fun isWhatsAppPackage(packageName: String?): Boolean =
        packageName == "com.whatsapp" || packageName == "com.whatsapp.w4b"

    /** True for the stable labels used on WhatsApp's in-call window, not a chat message. */
    fun isOngoingWhatsAppCall(packageName: String?, windowText: String): Boolean {
        if (!isWhatsAppPackage(packageName)) return false
        val normalized = windowText.lowercase().replace(Regex("\\s+"), " ").trim()
        if (normalized.isBlank()) return false
        if (normalized.contains("missed call") || normalized.contains("call info")) return false
        return callControls.any(normalized::contains)
    }

    fun isPhoneCallActive(state: String?): Boolean =
        state == "OFFHOOK" || state == "RINGING"
}
