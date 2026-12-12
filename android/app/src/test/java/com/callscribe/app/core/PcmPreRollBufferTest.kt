package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class PcmPreRollBufferTest {
    @Test fun keepsOnlyTwoSecondsAndTrimsRingbackInsideTheAnswerBlock() {
        val buffer = PcmPreRollBuffer(1_000)
        repeat(3) { second -> buffer.append(ShortArray(1_000) { (second + 1).toShort() }, 1_000, (second + 1) * 1_000L) }
        assertEquals(2_000, buffer.size)
        buffer.trimTo(1_500)
        val output = ShortArray(2_000)
        assertEquals(1_500, buffer.read(output))
        assertTrue(output.take(500).all { it == 2.toShort() })
        assertTrue(output.slice(500 until 1_500).all { it == 3.toShort() })
        assertEquals(0, buffer.size)
    }

    @Test fun exactConnectionPointPreservesTheFirstWordAndDropsEveryEarlierSample() {
        val buffer = PcmPreRollBuffer(48_000)
        val block = ShortArray(48_000) { if (it < 24_000) (-1).toShort() else 512 }
        buffer.append(block, block.size, 1_000)
        buffer.trimTo(500)
        val output = ShortArray(48_000)
        assertEquals(24_000, buffer.read(output))
        assertTrue(output.take(24_000).all { it == 512.toShort() })
        assertTrue("Caller owns the original input", block.take(24_000).all { it == (-1).toShort() })
    }

    @Test fun declinedCallClearsAllSamplesAndStereoTrimmingKeepsFrameAlignment() {
        val buffer = PcmPreRollBuffer(1_000, channels = 2)
        buffer.append(ShortArray(2_000) { it.toShort() }, 2_000, 1_000)
        buffer.trimTo(750)
        val output = ShortArray(500)
        assertEquals(500, buffer.read(output))
        assertEquals(1_500.toShort(), output[0])
        buffer.append(ShortArray(2_000) { 7 }, 2_000, 2_000)
        buffer.clear()
        assertEquals(0, buffer.read(output))
    }
}
