package com.callscribe.app.recording

import android.os.SystemClock
import com.callscribe.app.core.PcmPreRollBuffer

/** Warm the microphone without a codec/file; transfer the same input to the connected recorder. */
internal class PreRollPcmInput(private val source: PcmInput, sampleRate: Int,
    private val nowMs: () -> Long = { SystemClock.elapsedRealtime() }) : PcmInput {
    override val channels = source.channels
    private val history = PcmPreRollBuffer(sampleRate, channels)
    @Volatile private var buffering = true
    @Volatile private var stopped = false
    @Volatile private var failed = false
    private var closed = false
    private val worker = Thread({
        val pcm = ShortArray(1_024 * channels)
        try {
            while (buffering && !stopped) {
                val count = source.read(pcm)
                check(count >= 0) { "Microphone stopped" }
                if (stopped) break
                if (count > 0) history.append(pcm, count, nowMs()) else Thread.sleep(5)
            }
        } catch (_: Exception) { failed = true }
        finally { pcm.fill(0) }
    }, "callscribe-pre-roll").apply { start() }

    fun connect(atMs: Long): PcmInput {
        buffering = false
        worker.join(1_000)
        check(!worker.isAlive && !stopped && !failed) { "Microphone preparation failed" }
        history.trimTo(atMs)
        return this
    }

    override fun read(buffer: ShortArray): Int {
        if (stopped) return 0
        val count = history.read(buffer)
        return if (count > 0) count else source.read(buffer)
    }

    override fun stop() { stopped = true; buffering = false; source.stop() }
    @Synchronized override fun close() {
        if (closed) return
        closed = true
        stop()
        worker.join(1_000)
        try { source.close() } finally { history.clear() }
    }
}
