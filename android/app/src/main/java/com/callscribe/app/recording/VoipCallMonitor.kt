package com.callscribe.app.recording

import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.callscribe.app.core.VoipCallEnd

/** Lives with the microphone foreground service, independently of Accessibility's lifecycle. */
internal class VoipCallMonitor(
    private val audio: AudioManager,
    private val level: () -> Int,
    private val onEnded: () -> Unit,
    private val handler: Handler = Handler(Looper.getMainLooper())
) : AutoCloseable {
    private val end = VoipCallEnd()
    private var active = false
    private var listener: AudioManager.OnModeChangedListener? = null
    private val debounce = Runnable { if (active) sample(updateMode = true) }
    private val poll = object : Runnable {
        override fun run() {
            if (!active) return
            sample(updateMode = listener == null)
            if (active) handler.postDelayed(this, 1_000)
        }
    }

    fun start() {
        if (active) return
        active = true
        if (Build.VERSION.SDK_INT >= 31) {
            val callback = AudioManager.OnModeChangedListener { mode -> if (active) modeChanged(mode) }
            try {
                audio.addOnModeChangedListener({ handler.post(it) }, callback)
                listener = callback
            } catch (_: RuntimeException) { /* Fall back to the same 1 s poll on restricted OEMs. */ }
        }
        sample(updateMode = true)
        if (active) handler.postDelayed(poll, 1_000)
    }

    private fun modeChanged(mode: Int) {
        val now = SystemClock.elapsedRealtime()
        end.modeChanged(mode == AudioManager.MODE_IN_COMMUNICATION, now)
        handler.removeCallbacks(debounce)
        if (end.shouldFinish(now, mode == AudioManager.MODE_NORMAL, level() <= SILENT_LEVEL)) finish()
        else end.debounceRemaining(now)?.let { handler.postDelayed(debounce, it) }
    }

    private fun sample(updateMode: Boolean) {
        val mode = try { audio.mode } catch (_: RuntimeException) { return }
        if (updateMode || mode == AudioManager.MODE_IN_COMMUNICATION) modeChanged(mode)
        else if (end.shouldFinish(SystemClock.elapsedRealtime(), mode == AudioManager.MODE_NORMAL, level() <= SILENT_LEVEL)) finish()
    }

    private fun finish() {
        close()
        onEnded()
    }

    override fun close() {
        active = false
        handler.removeCallbacks(poll)
        handler.removeCallbacks(debounce)
        if (Build.VERSION.SDK_INT >= 31) listener?.let {
            try { audio.removeOnModeChangedListener(it) } catch (_: RuntimeException) { /* Already removed by the system. */ }
        }
        listener = null
    }

    companion object { private const val SILENT_LEVEL = 32 }
}
