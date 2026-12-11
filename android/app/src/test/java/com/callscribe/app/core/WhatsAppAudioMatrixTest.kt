package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class WhatsAppAudioMatrixTest {
    @Test fun sourceMajorMatrixUsesOffThenOnAndOnlySupportedUnprocessed() {
        val matrix = WhatsAppAudioMatrix.setups(false, 2)
        assertEquals(listOf(6, 6, 7, 7, 1, 1, 5, 5), matrix.map { it.source })
        assertEquals(listOf(false, true, false, true, false, true, false, true), matrix.map { it.hints })
        assertTrue(matrix.all { it.gain == 2 })
        assertEquals(matrix + listOf(WhatsAppAudioSetup(9, false, 2), WhatsAppAudioSetup(9, true, 2)), WhatsAppAudioMatrix.setups(true, 2))
        assertEquals(6_000, WhatsAppAudioMatrix.SEGMENT_MS.toInt())
    }

    @Test fun fileNamesAreStableAsciiAndCannotContainPathsEvenWithHindiLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("hi-IN-u-nu-deva"))
            val names = WhatsAppAudioMatrix.setups(true).mapIndexed { index, setup -> WhatsAppAudioMatrix.fileName(index + 1, setup) }
            assertEquals("01_VOICE_RECOGNITION_hints-off.m4a", names.first())
            assertEquals("02_VOICE_RECOGNITION_hints-on.m4a", names[1])
            assertEquals("10_UNPROCESSED_hints-on.m4a", names.last())
            assertEquals(10, names.toSet().size)
            assertTrue(names.all { it.matches(Regex("[0-9]{2}_[A-Z_]+_hints-(on|off)\\.m4a")) })
        } finally { Locale.setDefault(previous) }
        assertThrows(IllegalArgumentException::class.java) { WhatsAppAudioMatrix.fileName(0, WhatsAppAudioSetup(6, false)) }
        assertThrows(IllegalArgumentException::class.java) { WhatsAppAudioSetup(104, true) }
    }

    @Test fun partialHintEnableFailureRestoresBothHintsAndKeepsOriginalFailure() {
        val writes = mutableListOf<String>()
        var dirty = false
        val failure = IllegalStateException("second hint rejected")
        val lease = AudioHintLease({ value ->
            writes += value
            if (value == "VOICE_RECORDING_MODE=ON") throw failure
        }, markDirty = { dirty = true }, markClean = { dirty = false })
        assertSame(failure, assertThrows(IllegalStateException::class.java) { lease.enable() })
        assertEquals(listOf("INCALL_RECORDING_MODE=ON", "VOICE_RECORDING_MODE=ON", "INCALL_RECORDING_MODE=OFF", "VOICE_RECORDING_MODE=OFF"), writes)
        assertFalse(dirty)
        lease.close()
        assertEquals(4, writes.size)
    }

    @Test fun finallyRestoresHintsAfterCaptureFailureAndFailedOffRetainsRecoveryMarker() {
        val writes = mutableListOf<String>()
        var dirty = false
        var failOff = true
        val lease = AudioHintLease({ value ->
            writes += value
            if (value == "INCALL_RECORDING_MODE=OFF" && failOff) throw IllegalStateException()
        }, markDirty = { dirty = true }, markClean = { dirty = false })
        assertThrows(IllegalArgumentException::class.java) {
            try { lease.enable(); throw IllegalArgumentException("encoder failed") } finally { lease.close() }
        }
        assertEquals("VOICE_RECORDING_MODE=OFF", writes.last())
        assertTrue(dirty)
        failOff = false
        lease.close()
        assertFalse(dirty)
        assertEquals(listOf("INCALL_RECORDING_MODE=OFF", "VOICE_RECORDING_MODE=OFF"), writes.takeLast(2))
    }

    @Test fun gainIsIdentityAtUnityAndSoftLimitsEveryPcmValueWithoutWrapOrHardClipping() {
        for (value in Short.MIN_VALUE.toInt()..Short.MAX_VALUE.toInt()) {
            assertEquals(value, PcmGain.sample(value.toShort(), 1).toInt())
        }
        for (gain in listOf(2, 4)) {
            var previous = Short.MIN_VALUE.toInt()
            for (value in Short.MIN_VALUE.toInt()..Short.MAX_VALUE.toInt()) {
                val actual = PcmGain.sample(value.toShort(), gain).toInt()
                assertTrue(actual in -32_767..32_767)
                assertTrue("Limiter must be monotonic", actual >= previous)
                if (value != 0) assertEquals(value < 0, actual < 0)
                previous = actual
            }
            assertEquals(1000 * gain, PcmGain.sample(1000, gain).toInt())
            assertTrue(PcmGain.sample(Short.MAX_VALUE, gain).toInt() < 32_767)
        }
        assertThrows(IllegalArgumentException::class.java) { PcmGain.sample(1, 3) }
    }

    @Test fun rmsAndPeakIncludeNegativeFullScaleAndDescribeEncodedSamples() {
        val stats = PcmStatistics()
        listOf<Short>(-3000, 3000, -3000, 3000).forEach(stats::add)
        assertEquals(3000.0, stats.rms, 0.001)
        assertEquals(3000, stats.peak)
        assertEquals(4L, stats.count)
        stats.add(Short.MIN_VALUE)
        assertEquals(32768, stats.peak)
    }
}
