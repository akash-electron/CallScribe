package com.callscribe.app.recording

import android.content.Context
import android.media.AudioManager
import com.callscribe.app.core.AudioSources
import com.callscribe.app.core.ShizukuSources
import com.callscribe.app.R

object AudioSourceSupport {
    fun label(source: Int): Int = when (source) {
        com.callscribe.app.importing.BuiltInRecorderImport.BUILT_IN_SOURCE -> R.string.builtin_title
        AudioSources.MIC -> R.string.permission_microphone
        AudioSources.VOICE_RECOGNITION -> R.string.source_voice_recognition
        AudioSources.VOICE_COMMUNICATION -> R.string.source_voice_communication
        AudioSources.CAMCORDER -> R.string.source_camcorder
        AudioSources.UNPROCESSED -> R.string.source_unprocessed
        ShizukuSources.VOICE_CALL -> R.string.source_voice_call
        ShizukuSources.UPLINK_DOWNLINK -> R.string.source_voice_downlink
        ShizukuSources.REMOTE_SUBMIX -> R.string.source_remote_submix
        ShizukuSources.PLAYBACK -> R.string.source_playback
        else -> R.string.source_unknown
    }

    fun available(context: Context): List<Int> {
        val audioManager = context.getSystemService(AudioManager::class.java)
        val supportsUnprocessed = audioManager
            ?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        return AudioSources.fallbackOrder(supportsUnprocessed)
    }
}
