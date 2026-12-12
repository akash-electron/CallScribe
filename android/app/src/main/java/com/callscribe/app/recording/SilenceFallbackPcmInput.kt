package com.callscribe.app.recording

import com.callscribe.app.core.WhatsAppRecording

/** Replaces only the mono PCM input; its owner keeps one AAC encoder, timeline and output file. */
class SilenceFallbackPcmInput(
    private val sources: List<Int>,
    private val open: (Int) -> PcmInput,
    private val onSilenceSwitch: (Int, Int) -> Unit = { _, _ -> },
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L }
) : PcmInput {
    private val lock = Any()
    @Volatile private var input: PcmInput? = null
    @Volatile private var stopped = false
    private var index = -1
    private var startedAt = 0L
    private var heardAudio = false
    @Volatile var source: Int = -1
        private set
    override val channels = 1

    init {
        require(sources.isNotEmpty())
        advance()
    }

    override fun read(buffer: ShortArray): Int {
        val current = input ?: return 0
        val count = current.read(buffer)
        if (count < 0 || stopped) return count
        if (!heardAudio) {
            heardAudio = (0 until count).any { buffer[it] != 0.toShort() }
            if (!heardAudio && index < sources.lastIndex && nowMs() - startedAt >= WhatsAppRecording.SILENCE_WINDOW_MS) {
                val previous = source
                synchronized(lock) {
                    if (stopped) return count
                    input = null
                    current.close() // Release the old mic and restore its hints before opening the next.
                }
                advance()
                if (!stopped) onSilenceSwitch(previous, source)
            }
        }
        return count
    }

    private fun advance() {
        var failure: Exception? = null
        while (++index < sources.size && !stopped) {
            val next = try { open(sources[index]) }
            catch (unavailable: Exception) { failure = unavailable; continue }
            synchronized(lock) {
                if (stopped) { next.close(); return }
                if (next.channels != channels) {
                    next.close()
                    error("Fallback audio must remain mono")
                }
                input = next
                source = sources[index]
                startedAt = nowMs()
                heardAudio = false
            }
            return
        }
        check(stopped) { failure?.message ?: "No microphone source is available" }
    }

    override fun stop(): Unit = synchronized(lock) {
        stopped = true
        input?.stop()
    }

    /** Ringback/preparation must not consume the connected call's silence watchdog. */
    fun resetSilenceWindow() { startedAt = nowMs(); heardAudio = false }

    override fun close(): Unit = synchronized(lock) {
        stopped = true
        val current = input
        input = null
        current?.close()
    }
}
