package com.callscribe.app.core

/** Monotonic call-end timers. Foreground apps and microphone routing never affect these timers. */
class VoipCallEnd {
    private var leftCommunicationAt: Long? = null
    private var normalSilenceAt: Long? = null

    fun modeChanged(communicating: Boolean, nowMs: Long) {
        if (communicating) leftCommunicationAt = null
        else if (leftCommunicationAt == null) leftCommunicationAt = nowMs
    }

    fun debounceRemaining(nowMs: Long): Long? = leftCommunicationAt?.let { (DEBOUNCE_MS - (nowMs - it)).coerceAtLeast(0) }

    /** The independent silence cap also works if an OEM drops the mode-change callback. */
    fun shouldFinish(nowMs: Long, normalMode: Boolean, silent: Boolean): Boolean {
        if (!normalMode || !silent) normalSilenceAt = null
        else if (normalSilenceAt == null) normalSilenceAt = nowMs
        return debounceRemaining(nowMs) == 0L || normalSilenceAt?.let { nowMs - it >= SILENCE_CAP_MS } == true
    }

    companion object {
        const val DEBOUNCE_MS = 3_000L
        const val SILENCE_CAP_MS = 30_000L
    }
}
