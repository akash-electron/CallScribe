package com.callscribe.app.recording

import android.media.AudioManager
import android.media.AudioDeviceInfo
import android.os.Build
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioRouteChange
import com.callscribe.app.core.AudioDeviceSnapshot
import com.callscribe.app.core.AudioDeviceLabels
import com.callscribe.app.core.CallType
import com.callscribe.app.core.EarbudsWarning

internal object ActiveAudioRoute {
    @Suppress("DEPRECATION")
    fun device(audio: AudioManager?, bluetoothNames: Boolean): AudioDeviceSnapshot {
        val route = current(audio)
        if (audio == null) return AudioDeviceSnapshot(route)
        val selected = if (Build.VERSION.SDK_INT >= 31) runCatching { audio.communicationDevice }.getOrNull() else null
        // On older Android, only use a connected product if it matches the active legacy route
        // and is unambiguous. Never report an idle connected headset as the selected route.
        val outputs = if (selected == null) runCatching { audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrDefault(emptyList())
            else emptyList()
        val device = selected ?: outputs.filter { AudioRoute.fromDeviceType(it.type) == route }.singleOrNull()
        val usb = device?.type in setOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_USB_HEADSET)
        val name = if (route == AudioRoute.BLUETOOTH && !bluetoothNames) null
            else runCatching { AudioDeviceLabels.cleanName(device?.productName?.toString()) }.getOrNull()
        return AudioDeviceSnapshot(route, name.takeIf { route in setOf(AudioRoute.BLUETOOTH, AudioRoute.WIRED_HEADSET) }, usb)
    }

    @Suppress("DEPRECATION")
    fun current(audio: AudioManager?): AudioRoute {
        if (audio == null) return AudioRoute.UNKNOWN
        return try {
            // communicationDevice is the selected route, unlike getDevices(), which lists connections.
            val active = if (Build.VERSION.SDK_INT >= 31) audio.communicationDevice?.type else null
            active?.let(AudioRoute::fromDeviceType) ?: AudioRoute.legacy(
                audio.isSpeakerphoneOn, audio.isBluetoothScoOn || audio.isBluetoothA2dpOn, audio.isWiredHeadsetOn)
        } catch (_: RuntimeException) { AudioRoute.UNKNOWN }
    }

    fun earbudsNote(type: CallType, audio: AudioManager?): String? =
        EarbudsWarning.note(type, listOf(AudioRouteChange(0, current(audio))))
}
