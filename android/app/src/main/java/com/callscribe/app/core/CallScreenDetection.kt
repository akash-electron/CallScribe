package com.callscribe.app.core

import java.util.Locale

data class CallScreenNode(val text: String = "", val description: String = "", val viewId: String = "", val clickable: Boolean = false,
                          val visible: Boolean = true, val parentIndex: Int? = null)
data class DetectedCall(val app: CallApp, val caller: CallerIdentity, val connectedAtMs: Long? = null, val ringing: Boolean = false)
data class CallConnectionEvidence(val ringing: Boolean, val connected: Boolean, val ended: Boolean, val durationMs: Long? = null)

/** No Android dependencies: package-specific controls and caller extraction can be regression tested. */
object CallScreenDetection {
    private val ringingLabels = setOf("calling", "ringing", "connecting", "incoming call", "incoming voice call", "incoming video call",
        "whatsapp voice call", "whatsapp video call", "आने वाली कॉल", "आने वाली वॉइस कॉल", "आने वाला वॉइस कॉल", "आने वाली वीडियो कॉल",
        "इनकमिंग कॉल", "इनकमिंग वॉइस कॉल", "इनकमिंग वीडियो कॉल", "whatsapp वॉइस कॉल", "कॉल आ रही है", "रिंग हो रही है",
        "घंटी बज रही है", "कॉल की जा रही है", "कॉल कर रहे हैं", "कनेक्ट हो रहा है", "कनेक्ट किया जा रहा है")
    private val endedLabels = setOf("missed call", "call info", "call ended", "meeting ended", "call declined", "declined", "no answer", "unanswered",
        "not answered", "call not answered", "call failed", "couldn't connect", "busy", "मिस्ड कॉल", "कॉल समाप्त", "कॉल समाप्त हुई",
        "जवाब नहीं मिला", "कॉल अस्वीकार की गई", "कॉल नहीं उठाई गई", "कॉल विफल")
    private val timer = Regex("(?:([0-9]{1,2}):)?([0-9]{1,3}):([0-5][0-9])")

    /** Controls identify a call screen, not an answer. Explicit ringing always vetoes audio mode. */
    fun connection(packageName: String?, nodes: List<CallScreenNode>): CallConnectionEvidence {
        val labels = nodes.filter { it.visible }.flatMap { listOf(clean(it.text), clean(it.description)) }.map { it.trimEnd('.', '…', ' ') }
        val ended = labels.any { it in endedLabels }
        val duration = labels.firstNotNullOfOrNull { label -> timer.matchEntire(label)?.let {
            ((it.groupValues[1].toLongOrNull() ?: 0) * 3_600 + it.groupValues[2].toLong() * 60 + it.groupValues[3].toLong()) * 1_000
        } }
        val answer = nodes.any { it.visible && (viewId(it) in setOf("accept_call", "accept_call_button", "answer_call", "answer_call_button", "answer_button", "accept_button") ||
            listOf(clean(it.text), clean(it.description)).any { label -> label in setOf("answer", "answer call", "accept", "accept call", "जवाब दें", "कॉल का जवाब दें", "स्वीकार करें") }) }
        val ringing = answer || (duration == null && labels.any { it in ringingLabels })
        val connected = !ended && !ringing && detect(packageName, nodes) != null && (duration != null ||
            labels.any { it in setOf("connected", "ongoing call", "कनेक्ट हो गया", "कनेक्टेड", "कॉल जारी है") })
        return CallConnectionEvidence(ringing, connected, ended, duration)
    }

    fun isRingingLabel(value: String): Boolean = clean(value).trimEnd('.', '…', ' ') in ringingLabels
    private val endControls = mapOf(
        CallApp.WHATSAPP to setOf("end call", "hang up", "leave call", "कॉल समाप्त करें", "कॉल काटें", "कॉल छोड़ें"),
        CallApp.WHATSAPP_BUSINESS to setOf("end call", "hang up", "leave call", "कॉल समाप्त करें", "कॉल काटें", "कॉल छोड़ें"),
        CallApp.TELEGRAM to setOf("end call", "hang up", "कॉल समाप्त करें"),
        CallApp.MEET to setOf("leave call", "leave meeting", "end call", "leave", "कॉल छोड़ें", "मीटिंग छोड़ें"),
        CallApp.SIGNAL to setOf("end call", "hang up", "कॉल समाप्त करें")
    )
    private val controls = setOf("mute", "unmute", "speaker", "speakerphone", "audio", "video", "camera", "switch camera", "turn off video", "turn on video", "microphone", "more options", "add participant", "म्यूट", "अनम्यूट", "स्पीकर")
    private val status = setOf("voice call", "video call", "ongoing call", "calling", "ringing", "connecting", "connected", "whatsapp", "whatsapp business", "telegram", "signal", "google meet", "meet", "encrypted", "end-to-end encrypted", "unknown caller", "incoming call", "outgoing call", "वॉइस कॉल", "वीडियो कॉल")
    private fun clean(value: String) = value.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ")
    private fun viewId(node: CallScreenNode) = node.viewId.substringAfterLast('/').lowercase(Locale.ROOT)
    private fun titleCaller(node: CallScreenNode): String? = CallerLabels.titleName(node.description) ?: CallerLabels.titleName(node.text)
    private fun identityNode(node: CallScreenNode): Boolean {
        val id = viewId(node)
        return titleCaller(node) != null || id in setOf("title", "call_title", "name") ||
            listOf("contact_name", "caller_name", "display_name", "participant_name", "peer_name", "call_name", "contact_number", "phone_number", "title_text", "voip_name").any(id::contains)
    }

    fun detect(packageName: String?, nodes: List<CallScreenNode>): DetectedCall? {
        val visible = nodes.filter { it.visible }
        val app = CallApp.fromPackage(packageName) ?: return null
        val ends = endControls[app] ?: return null // Telephony uses the protected phone-state broadcast.
        val labels = visible.flatMap { listOf(clean(it.text), clean(it.description)) }.filter { it.isNotEmpty() }
        if (labels.any { it.trimEnd('.', '…', ' ') in endedLabels }) return null
        // Plain chat/history text saying "Mute / End call" is not an interactive call screen.
        // Descriptions label controls even when the clickable container is their parent.
        val controlLabels = visible.flatMap { node ->
            listOf(clean(node.description)) + if (node.clickable) listOf(clean(node.text)) else emptyList()
        }.filter(String::isNotEmpty)
        val interactiveIds = visible.filter { it.clickable }.map(::viewId)
        // WhatsApp's new controls can expose IDs on children of the clickable container.
        val ids = visible.map(::viewId).toSet()
        val whatsAppControls = app in setOf(CallApp.WHATSAPP, CallApp.WHATSAPP_BUSINESS) &&
            "end_call_button" in ids && ids.any { it in setOf("mute_button", "audio_route_button", "camera_button") }
        val hasEnd = controlLabels.any { it in ends || ends.any { end -> it == "$end button" } } ||
            interactiveIds.any { it in setOf("voip_end_call", "end_call", "hangup", "hang_up", "end_call_button") }
        val hasControl = controlLabels.any { it in controls || it.startsWith("mute microphone") || it.startsWith("turn off camera") } ||
            interactiveIds.any { it in setOf("voip_mute", "mute", "mute_button", "speaker", "speaker_button", "voip_speaker") }
        val ongoingBar = visible.any { node -> node.clickable &&
            (clean(node.text) in returnLabels || clean(node.description) in returnLabels) }
        if ((!hasEnd || !hasControl) && !whatsAppControls && !ongoingBar) return null
        return DetectedCall(app, caller(nodes, ends))
    }

    private val returnLabels = setOf("tap to return to call", "return to call", "कॉल पर वापस जाएं", "कॉल पर वापस जाएँ", "कॉल पर लौटने के लिए टैप करें")

    /** Ringing screens supply identity, never permission to save audio. */
    fun incoming(packageName: String?, nodes: List<CallScreenNode>): DetectedCall? {
        val app = CallApp.fromPackage(packageName) ?: return null
        val ends = endControls[app] ?: return null
        val visible = nodes.filter { it.visible }
        val labels = visible.flatMap { listOf(clean(it.text), clean(it.description)) }.toSet()
        val ids = visible.map(::viewId)
        val answer = labels.any { it in setOf("answer", "answer call", "accept", "accept call", "जवाब दें", "कॉल का जवाब दें", "स्वीकार करें") } ||
            ids.any { it in setOf("accept_call", "accept_call_button", "answer_call", "answer_call_button", "answer_button", "accept_button") }
        val decline = labels.any { it in setOf("decline", "decline call", "reject", "अस्वीकार करें", "कॉल काटें") } ||
            ids.any { it in setOf("decline_call", "decline_call_button", "reject_call", "decline_button", "reject_button") }
        val callRoot = ids.any { it in setOf("call_screen_root", "call_screen", "voip_activity", "incoming_call") }
        val incomingStatus = labels.any { it in setOf("incoming call", "incoming voice call", "incoming video call", "whatsapp voice call", "whatsapp video call",
            "आने वाली कॉल", "आने वाली वॉइस कॉल", "इनकमिंग वॉइस कॉल", "इनकमिंग कॉल", "whatsapp वॉइस कॉल") }
        if (!(answer && decline) && !(callRoot && incomingStatus)) return null
        if (labels.any { it in setOf("missed call", "call ended", "मिस्ड कॉल", "कॉल समाप्त") }) return null
        return DetectedCall(app, caller(nodes, ends))
    }

    private fun caller(nodes: List<CallScreenNode>, ends: Set<String>): CallerIdentity {
        val nonCaller = controls + status + ends
        fun candidate(node: CallScreenNode): String? {
            if (!node.visible) return null
            val value = titleCaller(node) ?: node.text.trim().ifBlank { node.description.trim() }
            val normalized = clean(value)
            if (normalized.isEmpty() || normalized in nonCaller || value.length > 120 || '\n' in value) return null
            if (PhoneNumbers.normalize(value) != null) return value
            if (CallerLabels.isStatus(value)) return null
            if (node.clickable && !identityNode(node)) return null
            if (normalized.matches(Regex("[\\d: .]+")) || normalized.contains("encrypted") || normalized.startsWith("call duration") || normalized.startsWith("call with ")) return null
            return value.takeIf { normalizedCallerName(it) != null }
        }
        val identityNodes = nodes.filter(::identityNode)
        val statusIndices = nodes.indices.filter { nodes[it].visible &&
            (CallerLabels.isStatus(nodes[it].text) || CallerLabels.isStatus(nodes[it].description)) }
        val nearby = nodes.filterIndexed { index, node -> statusIndices.any { statusIndex ->
            kotlin.math.abs(statusIndex - index) <= 3 && node.parentIndex == nodes[statusIndex].parentIndex } }
        val candidates = (identityNodes.mapNotNull(::candidate).ifEmpty { nearby.mapNotNull(::candidate) })
            .distinctBy(::clean)
        val numbers = candidates.mapNotNull { PhoneNumbers.normalize(it) }.distinct()
        // Ambiguous group/meeting screens remain unknown rather than matching an unrelated participant.
        val names = candidates.filter { PhoneNumbers.normalize(it) == null }
        return if (numbers.size > 1 || names.size > 1) CallerIdentity()
            else CallerIdentity(numbers.singleOrNull(), names.singleOrNull())
    }
}
