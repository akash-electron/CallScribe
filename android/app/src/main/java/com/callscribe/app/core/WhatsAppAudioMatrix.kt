package com.callscribe.app.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class WhatsAppAudioSetup(val source: Int, val hints: Boolean, val gain: Int = 1) {
    init {
        require(source in AudioSources.fallbackOrder(true))
        require(gain == 1 || gain == 2 || gain == 4)
    }
}

/** Source-major order. Gain and speaker are deliberately not matrix dimensions. */
object WhatsAppAudioMatrix {
    const val SEGMENT_MS = 6_000L

    fun setups(supportsUnprocessed: Boolean, gain: Int = 1): List<WhatsAppAudioSetup> =
        AudioSources.fallbackOrder(supportsUnprocessed).flatMap { source ->
            listOf(WhatsAppAudioSetup(source, false, gain), WhatsAppAudioSetup(source, true, gain))
        }

    fun sourceName(source: Int): String = when (source) {
        AudioSources.VOICE_RECOGNITION -> "VOICE_RECOGNITION"
        AudioSources.VOICE_COMMUNICATION -> "VOICE_COMMUNICATION"
        AudioSources.MIC -> "MIC"
        AudioSources.CAMCORDER -> "CAMCORDER"
        AudioSources.UNPROCESSED -> "UNPROCESSED"
        else -> error("Not an ordinary audio source")
    }

    fun fileName(index: Int, setup: WhatsAppAudioSetup): String {
        require(index in 1..99)
        return String.format(Locale.ROOT, "%02d_%s_hints-%s.m4a", index, sourceName(setup.source), if (setup.hints) "on" else "off")
    }
}

/** Unity preserves the old PCM exactly. Higher gains have a continuous, bounded soft knee. */
object PcmGain {
    fun sample(value: Short, gain: Int): Short {
        require(gain == 1 || gain == 2 || gain == 4)
        if (gain == 1) return value
        val amplified = abs(value.toInt()).toDouble() * gain
        val knee = 24_576.0
        val headroom = 32_767.0 - knee
        val magnitude = if (amplified <= knee) amplified else knee + headroom * (amplified - knee) / (headroom + amplified - knee)
        return (magnitude.roundToInt().coerceAtMost(32_767) * if (value < 0) -1 else 1).toShort()
    }
}

class PcmStatistics {
    private var squares = 0.0
    @Volatile var count = 0L
        private set
    @Volatile var peak = 0
        private set
    @Volatile var rms = 0.0
        private set

    fun add(value: Short) {
        val sample = value.toInt()
        squares += sample.toDouble() * sample
        count++
        peak = maxOf(peak, abs(sample))
        rms = sqrt(squares / count)
    }
}

/** Both OFF writes are attempted even after a partial ON failure. close() is idempotent. */
class AudioHintLease(private val setParameter: (String) -> Unit,
                     private val markDirty: () -> Unit = {}, private val markClean: () -> Unit = {}) : AutoCloseable {
    private var dirty = false

    @Synchronized fun enable() {
        check(!dirty)
        markDirty() // Durable recovery marker must precede the first HAL mutation.
        dirty = true
        try {
            KEYS.forEach { setParameter("$it=ON") }
        } catch (failure: Exception) {
            close()
            throw failure
        }
    }

    @Synchronized override fun close() {
        if (!dirty) return
        var restored = true
        KEYS.forEach { key -> runCatching { setParameter("$key=OFF") }.onFailure { restored = false } }
        if (restored) {
            runCatching { markClean() }.onSuccess { dirty = false }
        }
    }

    companion object { val KEYS = listOf("INCALL_RECORDING_MODE", "VOICE_RECORDING_MODE") }
}
