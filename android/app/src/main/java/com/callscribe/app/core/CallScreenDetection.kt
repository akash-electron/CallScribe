package com.callscribe.app.core

import java.util.Locale

data class CallScreenNode(val text: String = "", val description: String = "", val viewId: String = "", val clickable: Boolean = false)
data class DetectedCall(val app: CallApp, val caller: CallerIdentity)

/** No Android dependencies: package-specific controls and caller extraction can be regression tested. */
object CallScreenDetection {
    private val endControls = mapOf(
        CallApp.WHATSAPP to setOf("end call", "hang up", "leave call", "कॉल समाप्त करें", "कॉल काटें", "कॉल छोड़ें"),
        CallApp.WHATSAPP_BUSINESS to setOf("end call", "hang up", "leave call", "कॉल समाप्त करें", "कॉल काटें", "कॉल छोड़ें"),
        CallApp.TELEGRAM to setOf("end call", "hang up", "कॉल समाप्त करें"),
        CallApp.MEET to setOf("leave call", "leave meeting", "end call", "leave", "कॉल छोड़ें", "मीटिंग छोड़ें"),
        CallApp.SIGNAL to setOf("end call", "hang up", "कॉल समाप्त करें")
    )
    private val controls = setOf("mute", "unmute", "speaker", "speakerphone", "audio", "video", "camera", "switch camera", "turn off video", "turn on video", "microphone", "more options", "add participant", "म्यूट", "अनम्यूट", "स्पीकर")
    private val status = setOf("voice call", "video call", "ongoing call", "calling", "ringing", "connecting", "connected", "whatsapp", "whatsapp business", "telegram", "signal", "google meet", "meet", "encrypted", "end-to-end encrypted", "unknown caller", "incoming call", "outgoing call", "वॉइस कॉल", "वीडियो कॉल")
    private val callTitle = Regex("(?:End-to-end encrypted\\s+)?(?:voice|video) call with\\s+(.+)", RegexOption.IGNORE_CASE)
    private fun clean(value: String) = value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
    private fun viewId(node: CallScreenNode) = node.viewId.substringAfterLast('/').lowercase(Locale.ROOT)
    private fun titleCaller(node: CallScreenNode): String? = if (viewId(node) == "title") {
        callTitle.matchEntire(node.description.trim())?.groupValues?.get(1)?.trim()
    } else null
    private fun identityNode(node: CallScreenNode): Boolean {
        val id = viewId(node)
        return titleCaller(node) != null || listOf("contact_name", "caller_name", "display_name", "participant_name", "peer_name", "call_name", "contact_number", "phone_number", "title_text", "voip_name").any(id::contains)
    }

    fun detect(packageName: String?, nodes: List<CallScreenNode>): DetectedCall? {
        val app = CallApp.fromPackage(packageName) ?: return null
        val ends = endControls[app] ?: return null // Telephony uses the protected phone-state broadcast.
        val labels = nodes.flatMap { listOf(clean(it.text), clean(it.description)) }.filter { it.isNotEmpty() }
        if (labels.any { it in setOf("missed call", "call info", "call ended", "meeting ended", "कॉल समाप्त") }) return null
        // Plain chat/history text saying "Mute / End call" is not an interactive call screen.
        // Descriptions label controls even when the clickable container is their parent.
        val controlLabels = nodes.flatMap { node ->
            listOf(clean(node.description)) + if (node.clickable) listOf(clean(node.text)) else emptyList()
        }.filter(String::isNotEmpty)
        val interactiveIds = nodes.filter { it.clickable }.map(::viewId)
        // WhatsApp's new controls can expose IDs on children of the clickable container.
        val ids = nodes.map(::viewId).toSet()
        val whatsAppControls = app in setOf(CallApp.WHATSAPP, CallApp.WHATSAPP_BUSINESS) &&
            "end_call_button" in ids && ids.any { it in setOf("mute_button", "audio_route_button", "camera_button") }
        val hasEnd = controlLabels.any { it in ends || ends.any { end -> it == "$end button" } } ||
            interactiveIds.any { it in setOf("voip_end_call", "end_call", "hangup", "hang_up", "end_call_button") }
        val hasControl = controlLabels.any { it in controls || it.startsWith("mute microphone") || it.startsWith("turn off camera") } ||
            interactiveIds.any { it in setOf("voip_mute", "mute", "mute_button", "speaker", "speaker_button", "voip_speaker") }
        val ongoingBar = nodes.any { node -> node.clickable &&
            (clean(node.text) in setOf("tap to return to call", "return to call", "कॉल पर वापस जाएं") ||
                clean(node.description) in setOf("tap to return to call", "return to call", "कॉल पर वापस जाएं")) }
        if ((!hasEnd || !hasControl) && !whatsAppControls && !ongoingBar) return null
        val nonCaller = controls + status + ends
        fun candidate(node: CallScreenNode): String? {
            val value = titleCaller(node) ?: node.text.trim().ifBlank { node.description.trim() }
            val normalized = clean(value)
            if (normalized.isEmpty() || normalized in nonCaller || value.length > 120 || '\n' in value ||
                normalized in setOf("tap to return to call", "return to call", "कॉल पर वापस जाएं")) return null
            if (PhoneNumbers.normalize(value) != null) return value
            if (node.clickable && !identityNode(node)) return null
            if (normalized.matches(Regex("[\\d: .]+")) || normalized.contains("encrypted") || normalized.startsWith("call duration") || normalized.startsWith("call with ")) return null
            return value
        }
        val identityNodes = nodes.filter(::identityNode)
        val candidates = (identityNodes.mapNotNull(::candidate).ifEmpty { nodes.mapNotNull(::candidate) }).distinct()
        val numbers = candidates.mapNotNull { PhoneNumbers.normalize(it) }.distinct()
        // Ambiguous group/meeting screens remain unknown rather than matching an unrelated participant.
        val names = candidates.filter { PhoneNumbers.normalize(it) == null }
        val caller = if (numbers.size > 1 || names.size > 1) CallerIdentity()
            else CallerIdentity(numbers.singleOrNull(), names.singleOrNull())
        return DetectedCall(app, caller)
    }
}
