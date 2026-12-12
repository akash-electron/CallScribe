package com.callscribe.app.recording

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.callscribe.app.accessibility.CallAccessibilityService
import com.callscribe.app.accessibility.CallConsentCoordinator
import com.callscribe.app.core.AudioSources
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.WhatsAppAudioSetup
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.enhance.TestAudioCrypto
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = Application::class,
    shadows = [PaymentMicrophoneShadow::class, TestAudioCrypto::class, PaymentModeAudioShadow::class])
@ConscryptMode(ConscryptMode.Mode.OFF)
class AnswerStartCaptureTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val main get() = shadowOf(Looper.getMainLooper())

    @Before fun isolate() {
        @Suppress("UNCHECKED_CAST")
        val preferences = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
            .get(null) as MutableMap<String, android.content.SharedPreferences>
        for (name in listOf("settings", "recordings", "detection-diagnostics"))
            preferences[name] = context.getSharedPreferences("answer-capture-$name", Context.MODE_PRIVATE)
        AppSettings(context).smartEnhance = false
        AppSettings(context).whatsAppAudioSetup = WhatsAppAudioSetup(AudioSources.VOICE_RECOGNITION, hints = false)
        shadowOf(context).grantPermissions(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.POST_NOTIFICATIONS)
        context.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_NORMAL
    }

    @Test fun declinedCallStopsWarmMicrophoneAndLeavesNoMetadataOrFile() = runCall(answer = false)
    @Test fun answerTransfersTheWarmMicrophoneAndOnlyThenCreatesAndSealsTheAudio() = runCall(answer = true)

    @Suppress("DEPRECATION")
    private fun runCall(answer: Boolean) {
        val detection = Robolectric.buildService(CallAccessibilityService::class.java).create()
        val service = detection.get()
        val recording = Robolectric.buildService(RecordingService::class.java).create()
        val recorderService = recording.get()
        val audio = context.getSystemService(AudioManager::class.java)
        val store = RecordingStore(context)
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        var commandId = 0
        fun drainCommands() {
            while (true) {
                val command = shadowOf(context).nextStartedService ?: break
                if (command.component?.className == RecordingService::class.java.name)
                    recorderService.onStartCommand(command, 0, ++commandId)
            }
        }
        fun screen(status: String, incoming: Boolean) = AccessibilityNodeInfo.obtain().apply {
            packageName = "com.whatsapp"; isVisibleToUser = true; viewIdResourceName = "id/call_screen_root"
            for ((text, id, clickable) in listOf(Triple("Test Contact", "title", false), Triple(status, "subtitle", false)) +
                if (incoming) listOf(Triple("Answer", "accept_call_button", true), Triple("Decline call", "decline_call_button", true))
                else listOf(Triple("End call", "end_call_button", true), Triple("Mute", "mute_button", true))) {
                shadowOf(this).addChild(AccessibilityNodeInfo.obtain().apply {
                    packageName = "com.whatsapp"; this.text = text; isVisibleToUser = true
                    viewIdResourceName = "id/$id"; isClickable = clickable
                })
            }
        }
        try {
            shadowOf(service).setRootInActiveWindow(screen("Incoming voice call", incoming = true))
            ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            main.idle()
            drainCommands()
            await("Microphone pre-roll must start") { ReflectionHelpers.getField<kotlinx.coroutines.Job?>(recorderService, "captureJob")?.isCompleted == true }
            val warm = ReflectionHelpers.getField<AudioCaptureRecorder>(recorderService, "preparedRecorder")
            assertFalse(RecordingService.isRecording.value)
            assertNull(RecordingService.activeCall.value)
            assertTrue(store.all().isEmpty())
            assertTrue(File(context.noBackupFilesDir, "capture").listFiles().orEmpty().isEmpty())
            assertTrue(RecordingService.isPreparing(CallApp.WHATSAPP))

            if (answer) {
                audio.mode = AudioManager.MODE_IN_COMMUNICATION
                shadowOf(service).setRootInActiveWindow(screen("00:00", incoming = false))
                service.onAccessibilityEvent(event)
                drainCommands()
                await("Answer must promote the same input") {
                    ReflectionHelpers.getField<AudioCaptureRecorder?>(recorderService, "recorder")?.sampleCount?.let { it >= 1_024 } == true
                }
                assertSame(warm, ReflectionHelpers.getField<AudioCaptureRecorder>(recorderService, "recorder"))
                assertTrue(RecordingService.isRecording.value)
                assertEquals("Test Contact", store.all().single().callerName)
                recorderService.onStartCommand(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_STOP), 0, ++commandId)
                // isRecording turns false before asynchronous sealing finishes.
                // activeCall clears only after metadata/audio finalization completes.
                await("Connected capture must finalize") { RecordingService.activeCall.value == null }
                assertTrue(store.all().single().filePath.endsWith(".enc"))
                assertTrue(File(store.all().single().filePath).length() > 32)
            } else {
                shadowOf(service).setRootInActiveWindow(screen("Call ended", incoming = false))
                service.onAccessibilityEvent(event)
                drainCommands()
                await("Decline must clear preparation") { !RecordingService.isPreparing(CallApp.WHATSAPP) }
                assertTrue(store.all().isEmpty())
                assertTrue(File(context.noBackupFilesDir, "capture").listFiles().orEmpty().isEmpty())
                assertTrue(warm.isTerminated)
            }
        } finally {
            recorderService.onStartCommand(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_STOP), 0, ++commandId)
            await("Cleanup") { RecordingService.activeCall.value == null && !RecordingService.isRecording.value &&
                !RecordingService.isPreparing(CallApp.WHATSAPP) }
            detection.destroy()
            recording.destroy()
            main.idle()
            CallConsentCoordinator.endAll(context)
            event.recycle()
        }
    }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition() && System.nanoTime() < deadline) { main.idle(); Thread.sleep(5) }
        assertTrue(message, condition())
    }

    @Test fun pcmHandoffRemovesRingbackAndKeepsFirstWordsFromTheSameInput() {
        val reads = AtomicInteger()
        val now = AtomicLong()
        val ready = CountDownLatch(1)
        val next = CountDownLatch(1)
        val input = object : PcmInput {
            override val channels = 1
            override fun read(buffer: ShortArray): Int {
                val block = reads.incrementAndGet()
                if (block > 3) { ready.countDown(); next.await(2, TimeUnit.SECONDS); return 0 }
                now.set(block * 1_000L)
                buffer.fill(if (block <= 2) (-512).toShort() else 512)
                return 1_000
            }
            override fun stop() { next.countDown() }
            override fun close() { next.countDown() }
        }
        val preRoll = PreRollPcmInput(input, 1_000, now::get)
        try {
            assertTrue(ready.await(2, TimeUnit.SECONDS))
            next.countDown()
            val connected = preRoll.connect(2_000)
            val pcm = ShortArray(2_000)
            assertEquals(1_000, connected.read(pcm))
            assertTrue(pcm.take(1_000).all { it == 512.toShort() })
        } finally { preRoll.close() }
    }
}
