package com.callscribe.app.recording

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityEvent
import com.callscribe.app.R
import com.callscribe.app.accessibility.CallAccessibilityService
import com.callscribe.app.accessibility.CallConsentCoordinator
import com.callscribe.app.core.CallApp
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.RecordingStatus
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.enhance.TestAudioCrypto
import com.callscribe.app.payments.PaymentAccessibilityShadow
import com.callscribe.app.payments.PaymentPauseReceiver
import com.callscribe.app.payments.WhatsAppPaymentSafety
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = Application::class, shadows = [PaymentAccessibilityShadow::class, TestAudioCrypto::class, PaymentModeAudioShadow::class, PaymentMicrophoneShadow::class])
@ConscryptMode(ConscryptMode.Mode.OFF)
class PaymentDuringCallTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val audio get() = context.getSystemService(AudioManager::class.java)
    private val notifications get() = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val main get() = shadowOf(Looper.getMainLooper())

    @Before fun isolate() {
        @Suppress("UNCHECKED_CAST")
        val prefs = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }.get(null) as MutableMap<String, android.content.SharedPreferences>
        listOf("settings", "recordings", "detection-diagnostics").forEach { name ->
            prefs[name] = context.getSharedPreferences("pay-during-call-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
        }
        AppSettings(context).smartEnhance = false
        AppSettings(context).whatsAppAudioSetup = com.callscribe.app.core.WhatsAppAudioSetup(com.callscribe.app.core.AudioSources.VOICE_RECOGNITION, hints = false)
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        audio.mode = AudioManager.MODE_NORMAL
    }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition() && System.nanoTime() < deadline) { main.idle(); Thread.sleep(5) }
        assertTrue(message, condition())
    }

    @Suppress("DEPRECATION")
    @Test fun notificationPauseUnbindAndDestroyKeepTheSameMicrophoneUntilDebouncedModeEndSavesTheFile() {
        val detection = Robolectric.buildService(CallAccessibilityService::class.java).create()
        val service = detection.get()
        val recording = Robolectric.buildService(RecordingService::class.java).create()
        val recorderService = recording.get()
        val store = RecordingStore(context)
        val root = AccessibilityNodeInfo.obtain().apply {
            packageName = "com.whatsapp"; isVisibleToUser = true
            for (label in listOf("End call", "Mute")) shadowOf(this).addChild(AccessibilityNodeInfo.obtain().apply {
                packageName = "com.whatsapp"; contentDescription = label; isVisibleToUser = true; isClickable = true
            })
        }
        var detectionDestroyed = false
        try {
            shadowOf(service).setRootInActiveWindow(root)
            ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            CallAccessibilityService.refreshSignals()
            main.idle()
            val start = shadowOf(context).nextStartedService
            assertEquals(RecordingService.ACTION_START, start.action)
            recorderService.onStartCommand(start, 0, 1)
            await("The real foreground recorder must capture audio") {
                ReflectionHelpers.getField<AudioCaptureRecorder?>(recorderService, "recorder")?.sampleCount?.let { it >= 2_048 } == true
            }
            val capture = ReflectionHelpers.getField<AudioCaptureRecorder>(recorderService, "recorder")
            val staging = File(store.all().single().filePath)
            val paymentWindow = AccessibilityNodeInfo.obtain().apply { packageName = "com.snapmint.customer.app"; text = "Private payment content" }
            val foreground = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply { packageName = paymentWindow.packageName }
            try {
                shadowOf(service).setRootInActiveWindow(paymentWindow)
                service.onAccessibilityEvent(foreground)
                assertTrue(capture.isRunning)
                assertTrue(service.collectNodes(paymentWindow).isEmpty())
                assertNull("Opening a payment app must not stop the microphone", shadowOf(context).nextStartedService)
            } finally { foreground.recycle(); paymentWindow.recycle() }
            val ongoing = notifications.getNotification(17)
            assertEquals(context.getString(R.string.payment_recording_title), ongoing.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
            val pause = ongoing.actions.single { it.title.toString() == context.getString(R.string.payment_pause) }
            if (Build.VERSION.SDK_INT >= 31) assertTrue(pause.actionIntent.isImmutable)
            PaymentPauseReceiver().onReceive(context, shadowOf(pause.actionIntent).savedIntent)
            assertEquals(1, Shadow.extract<PaymentAccessibilityShadow>(service).disableCalls)
            service.onUnbind(Intent())
            detection.destroy()
            detectionDestroyed = true
            main.idle()
            assertTrue(RecordingService.isRecording.value)
            assertTrue(capture.isRunning)
            assertSame(capture, ReflectionHelpers.getField<AudioCaptureRecorder>(recorderService, "recorder"))
            assertEquals(staging.absolutePath, store.all().single().filePath)
            val samplesBefore = capture.sampleCount
            await("The same microphone must continue supplying samples after disableSelf") { capture.sampleCount > samplesBefore + 1_024 }
            assertNull("Accessibility detachment must not stop the recorder", shadowOf(context).nextStartedService)
            assertNull(notifications.getNotification(WhatsAppPaymentSafety.STATUS_ID))
            val paused = notifications.getNotification(17)
            assertEquals(context.getString(R.string.payment_recording_continues), paused.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertTrue(paused.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString().contains(context.getString(R.string.notification_recording)))
            assertTrue(paused.actions.any { shadowOf(it.actionIntent).savedIntent.component?.className?.endsWith("PaymentReopenActivity") == true })

            // A mode dip during a route change must preserve the existing capture.
            audio.mode = AudioManager.MODE_NORMAL
            main.idleFor(Duration.ofSeconds(1))
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            main.idleFor(Duration.ofSeconds(3))
            assertTrue(capture.isRunning)

            audio.mode = AudioManager.MODE_NORMAL
            // Android <31 observes at the next 1-second poll; newer Android uses the listener.
            main.idle()
            if (Build.VERSION.SDK_INT < 31) main.idleFor(Duration.ofSeconds(1))
            main.idleFor(Duration.ofMillis(2_999))
            assertTrue(RecordingService.isRecording.value)
            main.idleFor(Duration.ofMillis(1))
            await("Mode end must finalize and seal the same recording") { RecordingService.activeCall.value == null }
            val saved = store.all().single()
            assertFalse(RecordingService.isRecording.value)
            assertFalse(capture.isRunning)
            assertTrue(capture.isTerminated)
            assertEquals(RecordingStatus.RECORDED, saved.status)
            assertTrue(saved.durationMs > 0) // Robolectric advances elapsed time, not wall time.
            assertTrue(saved.filePath.endsWith(".enc"))
            assertTrue(File(saved.filePath).length() > 32)
            assertFalse(staging.exists())
            assertFalse(CallConsentCoordinator.hasOngoingCall())
            val resume = notifications.getNotification(WhatsAppPaymentSafety.STATUS_ID)
            assertEquals(context.getString(R.string.payment_turn_back_on), resume.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
            assertTrue(AppSettings(context).whatsAppPaymentPaused)
            assertFalse(CallAccessibilityService.connected.value)
        } finally {
            if (!detectionDestroyed) detection.destroy()
            recorderService.onStartCommand(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_STOP), 0, 2)
            await("Recording cleanup") { RecordingService.activeCall.value == null }
            recording.destroy()
            main.idle()
            CallConsentCoordinator.endAll(context)
            root.recycle()
        }
    }
}

/** A synthetic Android microphone; the service, fallback input, encoder, muxer and store are real. */
@Implements(AudioRecord::class)
class PaymentMicrophoneShadow {
    @Implementation fun getState(): Int = AudioRecord.STATE_INITIALIZED
    @Implementation fun getRecordingState(): Int = AudioRecord.RECORDSTATE_RECORDING
    @Implementation fun startRecording() {}
    @Implementation fun stop() {}
    @Implementation fun release() {}
    @Implementation fun read(buffer: ShortArray, offset: Int, size: Int, mode: Int): Int {
        buffer.fill(512, offset, offset + size)
        Thread.sleep(2)
        return size
    }
    companion object {
        @JvmStatic @Implementation fun getMinBufferSize(rate: Int, channels: Int, encoding: Int): Int = 4_096
    }
}
