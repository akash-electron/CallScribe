package com.callscribe.app.enhance

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/** Offline Kotlin DSP. Audio streams through disk; only 150 ms of PCM and frame gains stay in RAM. */
object SmartEnhance {
    const val TARGET = 0.9
    const val MAX_GAIN = 30.0
    internal const val FRAME_MS = 150
    internal const val SMOOTH_FRAMES = 15

    fun processWav(input: File, output: File, routeHint: RouteGainHint = RouteGainHint(), checkCancelled: () -> Unit = {}) {
        require(input.canonicalFile != output.canonicalFile) { "The original must be preserved" }
        require(!output.exists()) { "Output already exists" }
        output.parentFile?.mkdirs()
        val scratch = File.createTempFile("enhance-", ".pcm", output.absoluteFile.parentFile)
        try {
            WavReader(input).use { wav ->
                require(wav.frames > 0) { "Empty WAV" }
                val frameSize = maxOf(1, wav.sampleRate * FRAME_MS / 1000)
                val buffer = FloatArray(frameSize * wav.channels)
                val high = Array(wav.channels) { Biquad.highPass(wav.sampleRate) }
                val low = Array(wav.channels) { Biquad.lowPass(wav.sampleRate) }
                val desired = ArrayList<Double>()
                val maxGains = ArrayList<Double>()
                var processedFrames = 0L
                var noiseFloor = 0.00001
                var denoiseGain = 1.0
                DataOutputStream(scratch.outputStream().buffered(64 * 1024)).use { filtered ->
                    while (true) {
                        checkCancelled()
                        val count = wav.read(buffer)
                        if (count == 0) break
                        val endFrame = processedFrames + count / wav.channels
                        // Cap the whole 150 ms frame if any part was on speaker, including route boundaries.
                        val maxGain = routeHint.maxGain(processedFrames * 1000 / wav.sampleRate,
                            (endFrame * 1000 + wav.sampleRate - 1) / wav.sampleRate)
                        maxGains += maxGain
                        processedFrames = endFrame
                        var squares = 0.0
                        for (i in 0 until count) {
                            val channel = i % wav.channels
                            val value = low[channel].sample(high[channel].sample(buffer[i].toDouble()))
                            buffer[i] = value.toFloat(); squares += value * value
                        }
                        val rms = sqrt(squares / count)
                        // A conservative floor ceiling protects faint earpiece speech (~-50 dBFS).
                        noiseFloor += (rms - noiseFloor) * if (rms < noiseFloor) 0.2 else 0.02
                        noiseFloor = noiseFloor.coerceIn(0.000001, 0.0003)
                        val target = (rms / (noiseFloor * 2.5)).coerceIn(0.25, 1.0)
                        val previous = denoiseGain
                        denoiseGain = target
                        var peak = 0.0
                        for (i in 0 until count) {
                            val gain = previous + (target - previous) * (i / wav.channels + 1.0) / (count / wav.channels)
                            val value = (buffer[i] * gain).toFloat()
                            filtered.writeFloat(value); peak = maxOf(peak, abs(value.toDouble()))
                        }
                        desired += if (peak <= 0.000001 || rms < noiseFloor * 2.5) 1.0 else minOf(maxGain, TARGET / peak)
                    }
                }
                val gains = gaussianGains(desired.toDoubleArray())
                DataInputStream(scratch.inputStream().buffered(64 * 1024)).use { filtered ->
                    WavWriter(output, wav.sampleRate, wav.channels).use { writer ->
                        val limiter = LookAheadLimiter(wav.sampleRate, wav.channels)
                        val sample = FloatArray(wav.channels)
                        val sink: (FloatArray) -> Unit = { writer.write(it, ceiling = TARGET) }
                        for (frame in 0 until wav.frames) {
                            if (frame % frameSize == 0L) checkCancelled()
                            // Interpolate between frame centres, with replicated boundaries.
                            val position = (frame + 0.5) / frameSize - 0.5
                            val left = kotlin.math.floor(position).toInt()
                            val fraction = position - left
                            val a = gains[left.coerceIn(gains.indices)]
                            val b = gains[(left + 1).coerceIn(gains.indices)]
                            // Smoothing/interpolation must never borrow the 30x cap from an adjacent earpiece segment.
                            val gain = minOf(a + (b - a) * fraction, maxGains[(frame / frameSize).toInt()])
                            for (channel in sample.indices) sample[channel] = (filtered.readFloat() * gain).toFloat()
                            limiter.accept(sample, sink)
                        }
                        limiter.finish(sink)
                    }
                }
            }
        } catch (failure: Exception) { output.delete(); throw failure }
        finally { scratch.delete() }
    }

    internal fun gaussianGains(desired: DoubleArray): DoubleArray {
        val radius = SMOOTH_FRAMES / 2
        val weights = DoubleArray(SMOOTH_FRAMES) { exp(-0.5 * (it - radius) * (it - radius) / (3.5 * 3.5)) }
        val total = weights.sum()
        return DoubleArray(desired.size) { index ->
            weights.indices.sumOf { k -> weights[k] * desired[(index + k - radius).coerceIn(desired.indices)] } / total
        }
    }
}

/** Linked-channel, 5 ms look-ahead; monotonic peak queue gives O(n) work and bounded memory. */
internal class LookAheadLimiter(rate: Int, private val channels: Int) {
    private val lookAhead = maxOf(1, rate * 5 / 1000)
    private val size = lookAhead + 2
    private val audio = FloatArray(size * channels)
    private val indices = LongArray(size)
    private val peaks = DoubleArray(size)
    private val output = FloatArray(channels)
    private var head = 0
    private var tail = 0
    private var index = 0L
    private var gain = 1.0
    private val release = 1 - exp(-1.0 / (rate * 0.05))

    fun accept(frame: FloatArray, sink: (FloatArray) -> Unit) {
        val first = index - lookAhead
        while (head != tail && indices[head] < first) head = (head + 1) % size
        var peak = 0.0
        val slot = (index % size).toInt() * channels
        for (channel in 0 until channels) {
            val value = frame[channel]
            require(value.isFinite())
            audio[slot + channel] = value; peak = maxOf(peak, abs(value.toDouble()))
        }
        while (head != tail && peaks[(tail + size - 1) % size] <= peak) tail = (tail + size - 1) % size
        indices[tail] = index; peaks[tail] = peak; tail = (tail + 1) % size
        val required = if (peaks[head] <= SmartEnhance.TARGET) 1.0 else SmartEnhance.TARGET / peaks[head]
        gain = minOf(required, gain + (1 - gain) * release)
        if (first >= 0) {
            val delayed = (first % size).toInt() * channels
            for (channel in output.indices) output[channel] = (audio[delayed + channel] * gain)
                .coerceIn(-SmartEnhance.TARGET, SmartEnhance.TARGET).toFloat()
            sink(output)
        }
        index++
    }

    fun finish(sink: (FloatArray) -> Unit) {
        val silence = FloatArray(channels)
        repeat(lookAhead) { accept(silence, sink) }
    }
}
