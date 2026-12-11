package com.callscribe.app.recording

import android.media.AudioManager
import android.os.Build
import com.callscribe.app.core.CallType
import com.callscribe.app.core.EarbudsWarning

internal object ActiveAudioRoute {
    @Suppress("DEPRECATION")
    fun earbudsNote(type: CallType, audio: AudioManager?): String? {
        if (audio == null) return null
        return try {
            // communicationDevice is the selected route, unlike getDevices(), which lists connections.
            val active = if (Build.VERSION.SDK_INT >= 31) audio.communicationDevice?.type else null
            EarbudsWarning.note(type, active, audio.isBluetoothScoOn || audio.isBluetoothA2dpOn || audio.isWiredHeadsetOn)
        } catch (_: RuntimeException) { null }
    }
}
