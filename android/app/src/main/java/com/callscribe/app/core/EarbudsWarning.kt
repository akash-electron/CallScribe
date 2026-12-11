package com.callscribe.app.core

object EarbudsWarning {
    const val NOTE = "Earbuds were connected: the other person was not recorded"

    // Android TYPE_WIRED_HEADSET, WIRED_HEADPHONES, BLUETOOTH_SCO/A2DP, USB_HEADSET, BLE_HEADSET.
    private val headsetOutputs = setOf(3, 4, 7, 8, 22, 26)

    fun note(type: CallType, activeOutputType: Int?, legacyHeadsetActive: Boolean = false): String? {
        val headset = activeOutputType?.let { it in headsetOutputs } ?: legacyHeadsetActive
        return NOTE.takeIf { type == CallType.WHATSAPP && headset }
    }
}
