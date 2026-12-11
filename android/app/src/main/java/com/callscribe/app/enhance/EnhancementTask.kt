package com.callscribe.app.enhance

import android.content.Context
import com.callscribe.app.core.CallType
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.EnhancementStatus
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import java.io.File

internal object EnhancementPolicy {
    fun eligible(recording: Recording) = recording.callType == CallType.WHATSAPP && recording.callApp != "PHONE" && !recording.audioDeleted
    fun needed(recording: Recording, enabled: Boolean) = enabled && eligible(recording) && recording.enhancedFilePath == null
}

/** Injectable decode boundary lets JVM tests exercise the real DSP and encrypted publication. */
internal class EnhancementTask(
    private val context: Context,
    private val decode: (File, File, () -> Unit) -> Unit = AndroidAudioDecoder::toWav
) {
    fun run(id: String, checkCancelled: () -> Unit = {}) {
        val store = RecordingStore(context)
        val current = store.all().find { it.id == id } ?: return
        if (!EnhancementPolicy.needed(current, AppSettings(context).smartEnhance)) {
            store.update(id) { it.copy(enhancementStatus = if (it.enhancedFilePath == null) EnhancementStatus.NONE else EnhancementStatus.READY) }
            return
        }
        store.update(id) { it.copy(enhancementStatus = EnhancementStatus.PENDING) }
        val directory = File(context.noBackupFilesDir, "enhance-staging").apply { mkdirs() }
        val work = File(directory, java.util.UUID.randomUUID().toString()).apply { mkdirs() }
        var original: File? = null
        try {
            original = store.exportAudio(current, original = true)
            val decoded = File(work, "decoded.wav")
            decode(original, decoded, checkCancelled)
            val enhanced = File(work, "enhanced.wav")
            SmartEnhance.processWav(decoded, enhanced, RouteGainHint(current.routeTimeline), checkCancelled)
            checkCancelled()
            if (AppSettings(context).smartEnhance) store.saveEnhanced(id, enhanced)
            else store.update(id) { it.copy(enhancementStatus = EnhancementStatus.NONE) }
        } finally {
            original?.delete()
            work.listFiles()?.forEach { it.delete() }
            work.delete()
        }
    }
}
