package com.callscribe.app.core

import java.util.Locale

/** Shared by call screens and call notifications; status/control text is never an identity. */
object CallerLabels {
    fun clean(value: String) = value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")

    private val statuses = setOf(
        "voice call", "video call", "ongoing call", "incoming call", "outgoing call", "incoming voice call", "incoming video call",
        "calling", "ringing", "connecting", "connected", "reconnecting", "on hold", "call ended", "missed call", "call info", "meeting ended",
        "whatsapp", "whatsapp business", "telegram", "signal", "google meet", "meet", "encrypted", "end-to-end encrypted",
        "whatsapp voice call", "whatsapp video call", "whatsapp business voice call", "whatsapp business video call",
        "वॉइस कॉल", "वॉयस कॉल", "वीडियो कॉल", "इनकमिंग कॉल", "इनकमिंग वॉइस कॉल", "इनकमिंग वॉयस कॉल", "इनकमिंग वीडियो कॉल",
        "आने वाली कॉल", "आने वाला वॉइस कॉल", "आने वाली वॉइस कॉल", "आने वाला वीडियो कॉल", "आने वाली वीडियो कॉल",
        "कॉल आ रही है", "रिंग हो रही है", "घंटी बज रही है", "कॉल की जा रही है", "कॉल कर रहे हैं", "कनेक्ट हो रहा है", "कनेक्ट किया जा रहा है",
        "कनेक्ट हो गया", "कनेक्टेड", "कॉल जारी है", "जारी कॉल", "कॉल समाप्त", "कॉल समाप्त हुई", "मिस्ड कॉल", "एंड-टू-एंड एन्क्रिप्टेड",
        "whatsapp वॉइस कॉल", "whatsapp वॉयस कॉल", "whatsapp वीडियो कॉल", "व्हाट्सऐप वॉइस कॉल", "व्हाट्सऐप वीडियो कॉल",
        "mute", "unmute", "speaker", "speakerphone", "audio", "video", "camera", "microphone", "more options", "more menu",
        "switch camera", "turn off video", "turn on video", "add participant", "add people to this call", "start screen sharing", "minimize call",
        "end", "end call", "hang up", "leave call", "leave meeting", "leave", "answer", "answer call", "accept", "accept call", "decline", "decline call", "reject",
        "म्यूट", "अनम्यूट", "स्पीकर", "कॉल समाप्त करें", "कॉल काटें", "कॉल छोड़ें", "मीटिंग छोड़ें", "जवाब दें", "कॉल का जवाब दें", "स्वीकार करें", "अस्वीकार करें",
        "tap to return to call", "return to call", "कॉल पर वापस जाएं", "कॉल पर वापस जाएँ", "कॉल पर लौटने के लिए टैप करें"
    )
    private val englishTitle = Regex("(?:End-to-end encrypted\\s+)?(?:voice|video) call with\\s+(.+)", RegexOption.IGNORE_CASE)
    private val hindiTitle = Regex("(.+?) के साथ (?:एंड-टू-एंड एन्क्रिप्टेड )?(?:वॉइस|वॉयस|वीडियो) कॉल")

    fun titleName(value: String): String? = englishTitle.matchEntire(value.trim())?.groupValues?.get(1)?.trim()
        ?: hindiTitle.matchEntire(value.trim())?.groupValues?.get(1)?.trim()

    fun isStatus(value: String): Boolean {
        val text = clean(value).trimEnd('.', '…')
        return text in statuses || text.matches(Regex("[\\d: .]+")) || text.contains("encrypted") || text.contains("एन्क्रिप्ट") ||
            text.startsWith("call duration") || text.startsWith("call with ") || text.startsWith("turn speaker phone ") ||
            text.startsWith("mute microphone") || text.startsWith("turn off camera")
    }

    fun identity(value: String?): CallerIdentity {
        val text = value?.let { titleName(it) ?: it.trim() } ?: return CallerIdentity()
        if (text.length > 120 || '\n' in text) return CallerIdentity()
        PhoneNumbers.normalize(text)?.let { return CallerIdentity(number = it) }
        return CallerIdentity(name = text.takeIf { normalizedCallerName(it) != null })
    }
}
