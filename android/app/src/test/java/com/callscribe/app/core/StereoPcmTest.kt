package com.callscribe.app.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class StereoPcmTest {
    @Test fun putsTheUserOnTheLeftAndRemoteOnTheRight() {
        val output = ShortArray(4)
        assertEquals(4, StereoPcm.interleave(shortArrayOf(100, 200), 2, shortArrayOf(300, 400), 2, output))
        assertArrayEquals(shortArrayOf(100, 300, 200, 400), output)
    }

    @Test fun missingRemoteFramesAreZeroInsteadOfOldSamplesOrMicrophoneAudio() {
        val output = ShortArray(6) { 999 }
        StereoPcm.interleave(shortArrayOf(100, 200, 300), 3, shortArrayOf(10, 999, 999), 1, output)
        assertArrayEquals(shortArrayOf(100, 10, 200, 0, 300, 0), output)
    }

    @Test fun missingMicrophoneFramesDoNotDropTheRemoteVoice() {
        val output = ShortArray(4)
        StereoPcm.interleave(shortArrayOf(1, 999), 1, shortArrayOf(2, 3), 2, output)
        assertArrayEquals(shortArrayOf(1, 2, 0, 3), output)
    }

    @Test fun peakCoversNegativeFullScaleWithoutShortOverflowAndIgnoresUnusedSamples() {
        assertEquals(32_768, StereoPcm.peak(shortArrayOf(Short.MIN_VALUE, Short.MAX_VALUE), 2))
        assertEquals(100, StereoPcm.peak(shortArrayOf(-100, 2, 30_000), 2))
        assertEquals(0, StereoPcm.peak(shortArrayOf(30_000), 0))
    }
}
