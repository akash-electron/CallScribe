package com.callscribe.app.recording

import android.content.Context
import android.media.AudioManager
import com.callscribe.app.core.AudioSources

object AudioSourceSupport {
    fun available(context: Context): List<Int> {
        val audioManager = context.getSystemService(AudioManager::class.java)
        val supportsUnprocessed = audioManager
            ?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        return AudioSources.fallbackOrder(supportsUnprocessed)
    }
}
