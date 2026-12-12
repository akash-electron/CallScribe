package com.callscribe.app.accessibility

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import com.callscribe.app.core.CallApp

/** The mode listener is immediate on 31+; the service signal poll covers older releases. */
class CallAudioSignals(private val context: Context, private val handler: Handler, changed: () -> Unit) : AutoCloseable {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var modeListener: AudioManager.OnModeChangedListener? = null
    private var lastMode: Int? = null
    private var lastAttribution: Boolean? = null
    init {
        if (Build.VERSION.SDK_INT >= 31) {
            val listener = AudioManager.OnModeChangedListener { changed() }
            modeListener = listener
            audio.addOnModeChangedListener({ handler.post(it) }, listener)
        }
    }
    val communicating: Boolean get() {
        val mode = runCatching { audio.mode }.getOrDefault(AudioManager.MODE_NORMAL)
        if (lastMode != mode) {
            DetectionDiagnostics.record(if (mode == AudioManager.MODE_IN_COMMUNICATION) DetectionEvent.COMMUNICATION_MODE else DetectionEvent.NORMAL_MODE)
            lastMode = mode
        }
        return mode == AudioManager.MODE_IN_COMMUNICATION
    }
    fun activeApps(): Set<CallApp> {
        // Android normally anonymizes other apps' configurations. Never require a hidden API to succeed.
        val configurations = runCatching { audio.activePlaybackConfigurations + audio.activeRecordingConfigurations }.getOrDefault(emptyList())
        val uids = configurations.mapNotNull { config -> runCatching {
            (config.javaClass.getMethod("getClientUid").invoke(config) as Int).takeIf { it >= 0 }
        }.getOrNull() }.toSet()
        val visible = uids.isNotEmpty()
        if (lastAttribution != visible) {
            DetectionDiagnostics.record(if (visible) DetectionEvent.AUDIO_UID_VISIBLE else DetectionEvent.AUDIO_UID_HIDDEN)
            lastAttribution = visible
        }
        return uids.flatMap { context.packageManager.getPackagesForUid(it).orEmpty().toList() }
            .mapNotNull(CallPackageResolver::fromPackage).toSet()
    }
    override fun close() { if (Build.VERSION.SDK_INT >= 31) modeListener?.let(audio::removeOnModeChangedListener); modeListener = null }
}
