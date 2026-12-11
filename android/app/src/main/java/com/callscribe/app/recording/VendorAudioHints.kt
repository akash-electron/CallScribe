package com.callscribe.app.recording

import android.content.Context
import android.media.AudioManager
import com.callscribe.app.core.AudioHintLease
import java.io.File

/** Public AudioManager API only. OEMs may ignore these hints; listening decides the result. */
object VendorAudioHints {
    private fun marker(context: Context) = File(context.noBackupFilesDir, "audio-hal-hints.pending")

    fun lease(context: Context): AutoCloseable {
        val audio = checkNotNull(context.getSystemService(AudioManager::class.java))
        val pending = marker(context)
        val lease = AudioHintLease(audio::setParameters,
            markDirty = { pending.writeText("restore both hints to OFF") },
            markClean = { check(!pending.exists() || pending.delete()) })
        lease.enable()
        return lease
    }

    /** A killed process cannot run finally/onDestroy; recover its durable marker at next startup. */
    fun restoreAbandoned(context: Context) {
        val pending = marker(context)
        if (!pending.exists()) return
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        var restored = true
        AudioHintLease.KEYS.forEach { key -> runCatching { audio.setParameters("$key=OFF") }.onFailure { restored = false } }
        if (restored) pending.delete()
    }
}
