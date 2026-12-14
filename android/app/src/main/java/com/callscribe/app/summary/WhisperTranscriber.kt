package com.callscribe.app.summary

import com.callscribe.app.enhance.AndroidAudioDecoder
import com.callscribe.app.enhance.WavReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

internal class SpeechCallback(private val report: (Int) -> Unit) {
    fun update(percent: Int) = report(percent)
}

internal interface SpeechNative {
    fun init(modelPath: String): Long
    fun transcribe(handle: Long, pcm: FloatArray, language: String, threads: Int, callback: SpeechCallback): String
    fun free(handle: Long)
}

internal object WhisperNative : SpeechNative {
    private external fun load(path: String): Long
    private external fun run(handle: Long, pcm: FloatArray, language: String, threads: Int, callback: SpeechCallback): ByteArray
    external override fun free(handle: Long)

    override fun init(modelPath: String): Long {
        val file = File(modelPath)
        // Never give ggml an untrusted header. Some invalid tensor shapes trigger native assertions.
        check(SpeechModel.entries.any { ModelStore.verified(file, it) }) { "Missing or damaged speech model. Download it again." }
        try { System.loadLibrary("callscribe_whisper") }
        catch (failure: LinkageError) { throw IllegalStateException("Speech library unavailable", failure) }
        return load(modelPath)
    }

    override fun transcribe(handle: Long, pcm: FloatArray, language: String, threads: Int, callback: SpeechCallback) =
        run(handle, pcm, language, threads, callback).decodeToString()
}

internal fun speechLanguage(value: String) = when (value.lowercase()) {
    "hi", "hindi" -> "hi"
    "en", "english" -> "en"
    else -> "auto"
}

internal class WhisperTranscriber(private val model: File, private val native: SpeechNative = WhisperNative,
                                   private val durationMs: Long = 0, private val checkAllowed: () -> Unit = {}) : Transcriber {
    companion object {
        // Only one model resident even when several calls finish together.
        private val inference = Mutex()
        private const val RATE = 16_000
    }

    override suspend fun transcribe(file: File, language: String, onProgress: (Int) -> Unit): String = withContext(Dispatchers.IO) {
        inference.withLock {
            val job = coroutineContext
            var nextCheck = 0L
            fun checkRunning() {
                job.ensureActive()
                val now = System.nanoTime()
                if (now - nextCheck >= 0) {
                    checkAllowed()
                    nextCheck = now + 1_000_000_000L
                }
            }
            checkRunning()
            val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 4)
            val window = FloatArray(30 * RATE)
            val text = StringBuilder()
            var used = 0
            var processed = 0L
            var total = durationMs * RATE / 1000
            var last = -1
            fun report(p: Int) {
                checkRunning()
                if (p > last) { onProgress(p); last = p }
            }
            report(0)
            val handle = native.init(model.absolutePath)
            try {
                fun flush() {
                    if (used == 0) return
                    fun progress(percent: Int) {
                        checkRunning()
                        if (percent >= 0 && total > 0) report(((processed * 100 + used * percent) / total).coerceAtMost(99).toInt())
                    }
                    val chunk = if (used == window.size) window else window.copyOf(maxOf(used, RATE))
                    if (used < RATE) chunk.fill(0f, used)
                    val result = native.transcribe(handle, chunk, speechLanguage(language), threads, SpeechCallback(::progress)).trim()
                    if (result.isNotEmpty()) {
                        if (text.isNotEmpty()) text.append(' ')
                        text.append(result)
                    }
                    progress(100)
                    processed += used
                    used = 0
                }
                // Integrate each source frame over its fraction of a destination sample. Carry
                // the phase across decoder buffers, including at non-integer ratios like 44.1 kHz.
                var phase = 0
                var sum = 0f
                fun consume(samples: FloatArray, count: Int, rate: Int, channels: Int, durationUs: Long) {
                    checkRunning()
                    require(rate > 0 && channels > 0)
                    if (durationUs > 0) total = durationUs * RATE / 1_000_000
                    for (index in 0 until count step channels) {
                        var mono = 0f
                        for (channel in 0 until channels) mono += samples[index + channel]
                        mono /= channels
                        var left = RATE
                        while (left > 0) {
                            val width = minOf(left, rate - phase)
                            sum += mono * width
                            left -= width
                            phase += width
                            if (phase == rate) {
                                window[used++] = sum / rate
                                phase = 0
                                sum = 0f
                                if (used == window.size) flush()
                            }
                        }
                    }
                }
                if (file.extension.equals("wav", true)) WavReader(file).use { wav ->
                    total = wav.frames * RATE / wav.sampleRate
                    val buffer = FloatArray(8192)
                    while (true) {
                        val count = wav.read(buffer)
                        if (count == 0) break
                        consume(buffer, count, wav.sampleRate, wav.channels, 0)
                    }
                } else AndroidAudioDecoder.decode(file, ::checkRunning, ::consume)
                flush()
                check(text.isNotBlank()) { "No speech detected" }
                report(100)
                text.toString()
            } finally { native.free(handle) }
        }
    }
}
