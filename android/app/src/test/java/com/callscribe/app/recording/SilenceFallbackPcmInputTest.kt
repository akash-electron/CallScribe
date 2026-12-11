package com.callscribe.app.recording

import com.callscribe.app.core.AudioSources
import com.callscribe.app.core.WhatsAppRecording
import org.junit.Assert.*
import org.junit.Test

class SilenceFallbackPcmInputTest {
    private val order = listOf(AudioSources.VOICE_RECOGNITION, AudioSources.MIC, AudioSources.VOICE_COMMUNICATION)
    private var now = 0L
    private val opened = mutableListOf<Int>()
    private val closed = mutableListOf<Int>()
    private val switches = mutableListOf<Pair<Int, Int>>()
    private val inputs = mutableMapOf<Int, FakeInput>()

    private fun input(sources: List<Int> = order, unavailable: Set<Int> = emptySet()) = SilenceFallbackPcmInput(sources,
        open = { source ->
            assertEquals("The old AudioRecord must close before another opens", opened, closed)
            if (source in unavailable) error("Source unavailable")
            opened += source
            FakeInput(source).also { inputs[source] = it }
        }, onSilenceSwitch = { from, to -> switches += from to to }, nowMs = { now })

    @Test fun threeSecondsOfExactZeroSwitchesInOrderAndReleasesEveryInput() {
        val input = input()
        val block = ShortArray(1_024)
        now = 2_999
        assertEquals(block.size, input.read(block))
        assertEquals(listOf(AudioSources.VOICE_RECOGNITION), opened)
        now = 3_000
        input.read(block)
        assertEquals(AudioSources.MIC, input.source)
        assertEquals(listOf(AudioSources.VOICE_RECOGNITION to AudioSources.MIC), switches)
        now = 5_999
        input.read(block)
        assertEquals(AudioSources.MIC, input.source)
        now = 6_000
        input.read(block)
        assertEquals(AudioSources.VOICE_COMMUNICATION, input.source)
        now = 60_000
        input.read(block)
        assertEquals(order, opened)
        assertEquals(order.zipWithNext(), switches)
        assertEquals(1, input.channels)
        input.close()
        assertEquals(opened, closed)
    }

    @Test fun evenOneNonzeroSamplePreventsSwitchingAfterLaterSilence() {
        for (sample in listOf<Short>(1, -1, Short.MIN_VALUE)) {
            val input = input()
            inputs.getValue(input.source).sample = sample
            input.read(ShortArray(1_024))
            inputs.getValue(input.source).sample = 0
            now += 30_000
            input.read(ShortArray(1_024))
            assertEquals(AudioSources.VOICE_RECOGNITION, input.source)
            input.close()
        }
        assertTrue(switches.isEmpty())
    }

    @Test fun thePeakIncludesTheBlockReadAtTheThreeSecondBoundary() {
        val input = input()
        inputs.getValue(input.source).sample = 1
        now = 3_000
        input.read(ShortArray(1_024))
        assertTrue(switches.isEmpty())
        input.close()
    }

    @Test fun noPcmFramesAlsoTriggerTheSilenceWatchdog() {
        val input = input()
        inputs.getValue(input.source).readCount = 0
        now = 3_000
        assertEquals(0, input.read(ShortArray(1_024)))
        assertEquals(AudioSources.MIC, input.source)
        input.close()
    }

    @Test fun unavailableSourcesAreSkippedAtStartupAndDuringTheWatchdogSwitch() {
        input(unavailable = setOf(AudioSources.VOICE_RECOGNITION)).use {
            assertEquals(AudioSources.MIC, it.source)
            assertTrue(switches.isEmpty())
        }
        opened.clear(); closed.clear()
        now = 0
        input(unavailable = setOf(AudioSources.MIC)).use {
            now = 3_000
            it.read(ShortArray(1_024))
            assertEquals(AudioSources.VOICE_COMMUNICATION, it.source)
            assertEquals(listOf(AudioSources.VOICE_RECOGNITION to AudioSources.VOICE_COMMUNICATION), switches)
        }
    }

    @Test fun stoppingBeforeTheDeadlineDoesNotOpenAnotherSource() {
        val input = input()
        input.stop()
        now = 3_000
        input.read(ShortArray(1_024))
        assertTrue(inputs.getValue(input.source).stopped)
        assertEquals(listOf(AudioSources.VOICE_RECOGNITION), opened)
        assertTrue(switches.isEmpty())
        input.close()
        input.close()
        assertEquals(opened, closed)
    }

    @Test fun savedSourcesLeadWithoutRepeatsAndUnsupportedSourcesAreExcluded() {
        val available = AudioSources.fallbackOrder(true)
        assertEquals(order, WhatsAppRecording.sourceOrder(AudioSources.VOICE_RECOGNITION, available))
        assertEquals(order.drop(1), WhatsAppRecording.sourceOrder(AudioSources.MIC, available))
        assertEquals(listOf(AudioSources.CAMCORDER) + order, WhatsAppRecording.sourceOrder(AudioSources.CAMCORDER, available))
        assertEquals(order, WhatsAppRecording.sourceOrder(AudioSources.UNPROCESSED, AudioSources.fallbackOrder(false)))
    }

    private inner class FakeInput(private val source: Int) : PcmInput {
        override val channels = 1
        var sample: Short = 0
        var readCount: Int? = null
        var stopped = false
        override fun read(buffer: ShortArray): Int {
            buffer.fill(0)
            buffer[0] = sample
            return readCount ?: buffer.size
        }
        override fun stop() { stopped = true }
        override fun close() { stop(); closed += source }
    }
}
