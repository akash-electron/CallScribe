package com.callscribe.app.recording

import android.media.AudioManager
import android.os.Build
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioRouteChange
import com.callscribe.app.core.CallType
import com.callscribe.app.core.EarbudsWarning

internal object ActiveAudioRoute {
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
