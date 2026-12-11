package com.callscribe.app.recording

import android.app.Application
import android.media.MediaMuxer
import com.callscribe.app.accessibility.DetectionDiagnostics
import com.callscribe.app.accessibility.DetectionEvent
import com.callscribe.app.core.AudioSources
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.WhatsAppRecording
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class WhatsAppRecordingTest {
    @Test fun watchdogKeepsOneMuxerAndFileAndLogsBothSwitches() {
        val directory = File(RuntimeEnvironment.getApplication().cacheDir, "single-whatsapp-call").apply { mkdirs() }
        val output = File(directory, "call.m4a")
        val now = AtomicLong()
        val reads = AtomicInteger()
        val heardAudio = CountDownLatch(1)
        val closed = mutableListOf<Int>()
        var muxers = 0
        val order = WhatsAppRecording.sourceOrder(AudioSources.VOICE_RECOGNITION, AudioSources.fallbackOrder())
        val recorder = PcmAacRecorder(48_000, createInput = {
            SilenceFallbackPcmInput(order, open = { source -> object : PcmInput {
                override val channels = 1
                private var sourceReads = 0
                override fun read(buffer: ShortArray): Int {
                    now.addAndGet(1_000)
                    reads.incrementAndGet()
                    buffer.fill(if (source == AudioSources.VOICE_COMMUNICATION) 512 else 0)
                    if (source == AudioSources.VOICE_COMMUNICATION && ++sourceReads >= 2) heardAudio.countDown()
                    Thread.sleep(1)
                    return buffer.size
                }
                override fun stop() {}
                override fun close() { closed += source }
            } }, onSilenceSwitch = { _, source -> DetectionDiagnostics.silenceSwitch(source, CallApp.WHATSAPP) }, nowMs = now::get)
        }, createMuxer = {
            muxers++
            MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        })
        try {
            assertTrue(recorder.start())
            assertTrue("Fallback audio should reach the existing encoder", heardAudio.await(5, TimeUnit.SECONDS))
        } finally { recorder.stop() }
        assertNull(recorder.error)
        assertTrue(recorder.hasAudio)
        assertTrue(recorder.isTerminated)
        assertEquals(1, muxers)
        assertEquals(listOf(output), directory.listFiles()!!.toList())
        assertTrue(output.length() > 32)
        assertTrue(recorder.sampleCount >= 7 * 1_024L)
        assertEquals(512, recorder.peak)
        assertEquals(order, closed)
        val switches = DetectionDiagnostics.entries.value.takeLast(2)
        assertEquals(listOf(DetectionEvent.SILENCE_SWITCH_TO_MIC, DetectionEvent.SILENCE_SWITCH_TO_VOICE_COMMUNICATION), switches.map { it.event })
        assertTrue(switches.all { it.app == CallApp.WHATSAPP })
        assertTrue(DetectionDiagnostics.report().contains("SILENCE_SWITCH_TO_MIC WHATSAPP"))
    }
}
