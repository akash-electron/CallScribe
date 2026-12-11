package com.callscribe.app.core

object EarbudsWarning {
    const val NOTE = "Earbuds were connected: the other person was not recorded"

    fun note(type: CallType, activeOutputType: Int?, legacyHeadsetActive: Boolean = false): String? {
        val headset = activeOutputType?.let { AudioRoute.fromDeviceType(it).earbuds } ?: legacyHeadsetActive
        return NOTE.takeIf { type == CallType.WHATSAPP && headset }
    }

    fun note(type: CallType, timeline: List<AudioRouteChange>): String? =
        NOTE.takeIf { type == CallType.WHATSAPP && timeline.any { it.route.earbuds } }
}
