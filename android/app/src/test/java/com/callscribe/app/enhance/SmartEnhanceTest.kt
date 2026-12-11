package com.callscribe.app.enhance

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioRouteChange

class SmartEnhanceTest {
    @get:Rule val temporary = TemporaryFolder()
    private val rate = 48_000

    private fun response(filter: Biquad, hz: Double): Double {
        var squares = 0.0
        repeat(rate * 2) { index ->
            val value = filter.sample(sin(2 * PI * hz * index / rate))
            if (index >= rate) squares += value * value
        }
        return 20 * log10(sqrt(squares / rate) * sqrt(2.0))
    }

    @Test fun butterworthCutoffsAndStopBandsAreCorrect() {
        assertEquals(-3.01, response(Biquad.highPass(rate), 120.0), 0.03)
        assertTrue(response(Biquad.highPass(rate), 30.0) < -23)
        assertTrue(response(Biquad.highPass(rate), 1_000.0) > -0.02)
        assertEquals(-3.01, response(Biquad.lowPass(rate), 4_000.0), 0.03)
        assertTrue(response(Biquad.lowPass(rate), 12_000.0) < -22)
        assertTrue(response(Biquad.lowPass(rate), 1_000.0) > -0.03)
    }

    @Test fun faintToneReachesThirtyTimesItsPeakAndNeverExceedsTheCeiling() {
        val amplitude = 10.0.pow(-50.0 / 20)
        val result = processTone(amplitude)
        // -50 dBFS * 30 = 0.09487. Reaching 0.9 would violate the mandated 30x cap.
        val steadyPeak = result.drop(rate).maxOf { abs(it) }.toDouble()
        assertEquals(amplitude * SmartEnhance.MAX_GAIN, steadyPeak, 0.001)
        assertTrue(result.all { abs(it) <= 0.9 })
    }

    @Test fun normaliserReachesTheTargetWhenItIsWithinTheGainCap() {
        val result = processTone(0.05)
        assertEquals(0.9, result.drop(rate).maxOf { abs(it) }.toDouble(), 0.01)
        assertTrue(result.all { abs(it) <= 0.9 })
    }

    @Test fun routeGainHintUsesEightTimesOnlyForFramesThatOverlapSpeakerSegments() {
        val hint = RouteGainHint(listOf(AudioRouteChange(0, AudioRoute.EARPIECE),
            AudioRouteChange(1_075, AudioRoute.SPEAKER), AudioRouteChange(2_025, AudioRoute.BLUETOOTH)))
        assertEquals(30.0, RouteGainHint().maxGain(0, 150), 0.0)
        assertEquals(30.0, hint.maxGain(0, 1_075), 0.0)
        assertEquals(8.0, hint.maxGain(1_050, 1_200), 0.0)
        assertEquals(8.0, hint.maxGain(1_950, 2_100), 0.0)
        assertEquals(30.0, hint.maxGain(2_025, 2_175), 0.0)
    }

    @Test fun mixedRoutesApplyTheSpeakerCapEvenAcrossGaussianSmoothingBoundaries() {
        val input = wav("routes.wav", FloatArray(rate * 6) { (0.01 * sin(2 * PI * 1_000 * it / rate)).toFloat() })
        val output = File(temporary.root, "routes-enhanced.wav")
        val hint = RouteGainHint(listOf(AudioRouteChange(0, AudioRoute.EARPIECE),
            AudioRouteChange(2_075, AudioRoute.SPEAKER), AudioRouteChange(4_025, AudioRoute.EARPIECE)))
        SmartEnhance.processWav(input, output, hint)
        val samples = read(output)
        // Stay outside the 15-frame smoothing window around the first speaker segment.
        assertEquals(0.30, samples.sliceArray(rate / 3 until rate * 2 / 3).maxOf { abs(it) }.toDouble(), 0.002)
        assertEquals(0.08, samples.sliceArray(rate * 3 until rate * 4).maxOf { abs(it) }.toDouble(), 0.002)
        // Includes the very first/last speaker samples, where adjacent gains are larger.
        assertTrue(samples.sliceArray(rate * 2_075 / 1_000 until rate * 4_025 / 1_000).all { abs(it) <= 0.081 })
        assertEquals(0.30, samples.sliceArray(rate * 5 until samples.size).maxOf { abs(it) }.toDouble(), 0.002)
    }

    @Test fun limiterContainsAbruptPeaksAndPreservesLengthAndLinkedStereo() {
        val limiter = LookAheadLimiter(rate, 2)
        val frame = FloatArray(2)
        val result = ArrayList<Float>()
        val sink: (FloatArray) -> Unit = { result += it[0]; result += it[1] }
        repeat(rate) { i ->
            frame[0] = when { i % 997 == 0 -> 20f; i % 5 == 0 -> -8f; else -> 0.2f }
            frame[1] = -frame[0] / 2
            limiter.accept(frame, sink)
        }
        limiter.finish(sink)
        assertEquals(rate * 2, result.size)
        assertTrue(result.all { abs(it) <= 0.9 })
        result.chunked(2).forEach { assertEquals(-it[0] / 2, it[1], 0.000001f) }
        assertTrue(abs(result[0]) > 0.89) // The first delayed impulse is present, not dropped.
    }

    @Test fun silenceStaysExactlySilentAndVeryLowNoiseDoesNotBlowUp() {
        val silent = processTone(0.0)
        assertTrue(silent.all { it == 0f })
        val result = processTone(0.00003)
        assertTrue(result.maxOf { abs(it) } < 0.001)
    }

    @Test fun gaussianSmoothingUsesFifteenFramesAndKeepsGainBounded() {
        val values = DoubleArray(61) { if (it == 30) 1.0 else 30.0 }
        val result = SmartEnhance.gaussianGains(values)
        assertTrue(result.all { it in 1.0..30.00000001 })
        assertEquals(30.0, result[22], 0.000001)
        assertTrue(result[23] < 30)
        assertTrue(result[30] < result[29])
        for (i in 0..7) assertEquals(result[30 - i], result[30 + i], 0.000001)
    }

    @Test fun originalBytesArePreservedAndInPlaceOrExistingOutputsAreRejected() {
        val input = wav("original.wav", FloatArray(19) { 0.2f })
        val bytes = input.readBytes()
        val output = File(temporary.root, "enhanced.wav")
        SmartEnhance.processWav(input, output)
        assertArrayEquals(bytes, input.readBytes())
        assertEquals(19, read(output).size)
        assertThrows(IllegalArgumentException::class.java) { SmartEnhance.processWav(input, input) }
        assertThrows(IllegalArgumentException::class.java) { SmartEnhance.processWav(input, output) }
        assertArrayEquals(bytes, input.readBytes())
    }

    @Test fun cancellationRemovesPartialOutputAndScratchWithoutTouchingTheOriginal() {
        val input = wav("cancel.wav", FloatArray(rate) { 0.1f })
        val bytes = input.readBytes()
        val output = File(temporary.root, "cancel-output.wav")
        var checks = 0
        assertThrows(InterruptedException::class.java) {
            SmartEnhance.processWav(input, output) { if (++checks == 9) throw InterruptedException() }
        }
        assertFalse(output.exists())
        assertArrayEquals(bytes, input.readBytes())
        assertFalse(temporary.root.listFiles()!!.any { it.extension == "pcm" })
    }

    @Test fun shortAndStereoWavsKeepTheirRateChannelsAndLastSamples() {
        for ((sampleRate, channels) in listOf(8_000 to 1, 44_100 to 2, 48_000 to 1)) {
            val input = File(temporary.root, "$sampleRate-$channels.wav")
            val samples = FloatArray(103 * channels) { if (it % 2 == 0) 0.1f else -0.1f }
            WavWriter(input, sampleRate, channels).use { it.write(samples) }
            val output = File(temporary.root, "$sampleRate-$channels-out.wav")
            SmartEnhance.processWav(input, output)
            WavReader(output).use {
                assertEquals(sampleRate, it.sampleRate); assertEquals(channels, it.channels); assertEquals(103L, it.frames)
            }
            assertEquals(samples.size, read(output).size)
        }
    }

    private fun processTone(amplitude: Double): FloatArray {
        val input = wav("tone-${temporary.root.listFiles()!!.size}.wav",
            FloatArray(rate * 3) { (amplitude * sin(2 * PI * 1_000 * it / rate)).toFloat() })
        val output = File(temporary.root, "${input.nameWithoutExtension}-enhanced.wav")
        SmartEnhance.processWav(input, output)
        return read(output)
    }

    private fun wav(name: String, samples: FloatArray): File = File(temporary.root, name).also { file ->
        WavWriter(file, rate, 1).use { it.write(samples) }
    }

    private fun read(file: File): FloatArray = WavReader(file).use { reader ->
        FloatArray((reader.frames * reader.channels).toInt()).also { assertEquals(it.size, reader.read(it)) }
    }
}
