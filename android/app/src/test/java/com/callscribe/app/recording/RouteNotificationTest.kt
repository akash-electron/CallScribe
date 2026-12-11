package com.callscribe.app.recording

import android.app.Application
import android.app.Notification
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import com.callscribe.app.R
import com.callscribe.app.core.ActiveCall
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.CallType
import com.callscribe.app.core.EarbudsWarning
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SecureStorage
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class RouteNotificationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val audio: AudioManager get() = context.getSystemService(AudioManager::class.java)
    private val settings get() = AppSettings(context)
    private val recordingState: MutableStateFlow<Boolean> get() = ReflectionHelpers.getStaticField(RecordingService::class.java, "mutableRecording")
    private val callState: MutableStateFlow<ActiveCall?> get() = ReflectionHelpers.getStaticField(RecordingService::class.java, "mutableActiveCall")

    @Before fun isolateStorage() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val prefs = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        for (name in listOf("settings", "recordings", "detection-diagnostics")) {
            prefs[name] = context.getSharedPreferences("route-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
        }
        recordingState.value = false
        callState.value = null
    }

    @Suppress("DEPRECATION")
    private fun selectHeadset() {
        if (Build.VERSION.SDK_INT >= 31) {
            val speaker = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER).build()
            val headset = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()
            shadowOf(audio).setAvailableCommunicationDevices(listOf(speaker, headset))
            assertTrue(audio.setCommunicationDevice(headset))
        } else {
            audio.isSpeakerphoneOn = false
            audio.isBluetoothScoOn = true
        }
    }

    private fun duringCall(check: (RecordingService, RecordingStore, String) -> Unit) {
        val controller = Robolectric.buildService(RecordingService::class.java).create()
        val service = controller.get()
        val store = RecordingStore(context)
        val id = java.util.UUID.randomUUID().toString()
        val sample = Recording(id, store.newFile(id).absolutePath, System.currentTimeMillis(),
            callType = CallType.WHATSAPP, callApp = "WHATSAPP")
        ReflectionHelpers.setField(service, "activeRecording", sample)
        callState.value = ActiveCall(id, "WHATSAPP", "Unknown caller", SystemClock.elapsedRealtime())
        recordingState.value = true
        val monitor = AudioRouteMonitor(audio) { route ->
            ReflectionHelpers.callInstanceMethod<Unit>(service, "audioRouteChanged", ClassParameter.from(AudioRoute::class.java, route))
        }
        ReflectionHelpers.setField(service, "routeMonitor", monitor)
        try {
            monitor.start()
            check(service, store, id)
        } finally {
            monitor.close()
            // No real microphone/file capture was started; leave finalization to its own tests.
            ReflectionHelpers.setField(service, "activeRecording", null)
            recordingState.value = false
            callState.value = null
            controller.destroy()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertFalse(RecordingService.serviceActive)
        }
    }

    private fun notification(service: RecordingService): Notification = ReflectionHelpers.callInstanceMethod(service, "buildNotification")

    @Test fun warningRoutesOnlyAfterTheMatchingImmutableNotificationActionWithoutOpeningUi() {
        selectHeadset()
        assertFalse(settings.autoSpeaker)
        duringCall { service, store, id ->
            assertEquals(AudioRoute.BLUETOOTH, ActiveAudioRoute.current(audio))
            val warning = notification(service)
            assertTrue(warning.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains(context.getString(R.string.notification_earbuds)))
            assertTrue(warning.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains(context.getString(R.string.notification_recording)))
            val action = warning.actions.single { it.title.toString() == context.getString(R.string.use_speaker) }
            if (Build.VERSION.SDK_INT >= 31) assertTrue(action.actionIntent.isImmutable)
            val request = shadowOf(action.actionIntent).savedIntent
            assertEquals(RecordingService::class.java.name, request.component?.className)
            assertEquals(RecordingService.ACTION_USE_SPEAKER, request.action)
            assertEquals(id, request.getStringExtra(RecordingService.EXTRA_ID))
            service.onStartCommand(Intent(request).putExtra(RecordingService.EXTRA_ID, "old-call"), 0, 2)
            assertEquals(AudioRoute.BLUETOOTH, ActiveAudioRoute.current(audio))
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
            service.onStartCommand(request, 0, 3)
            assertEquals(AudioRoute.SPEAKER, ActiveAudioRoute.current(audio))
            assertFalse(settings.autoSpeaker)
            assertEquals(listOf(AudioRoute.BLUETOOTH, AudioRoute.SPEAKER), store.all().single().routeTimeline.map { it.route })
            assertEquals(listOf(0L, 2_000L), store.all().single().routeTimeline.map { it.offsetMs })
            assertEquals(EarbudsWarning.NOTE, store.all().single().earbudsNote)
            assertFalse(notification(service).actions.any { it.title.toString() == context.getString(R.string.use_speaker) })
            assertNull(shadowOf(context as Application).nextStartedActivity)
        }
        assertEquals(AudioRoute.BLUETOOTH, ActiveAudioRoute.current(audio)) // Restore the previous route on exit.
    }

    @Test fun savedOptInAutomaticallySwitchesAnEarbudsRouteAndPreservesThePreference() {
        selectHeadset()
        settings.autoSpeaker = true
        duringCall { _, store, _ ->
            assertEquals(AudioRoute.SPEAKER, ActiveAudioRoute.current(audio))
            assertTrue(settings.autoSpeaker)
            assertEquals(listOf(AudioRoute.BLUETOOTH, AudioRoute.SPEAKER), store.all().single().routeTimeline.map { it.route })
            assertNull(shadowOf(context as Application).nextStartedActivity)
        }
    }

    @Suppress("DEPRECATION")
    @Test fun connectingEarbudsMidCallWarnsAndASettingChangeAppliesOnlyAfterOptIn() {
        if (Build.VERSION.SDK_INT >= 31) {
            val earpiece = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE).build()
            shadowOf(audio).setAvailableCommunicationDevices(listOf(earpiece))
            assertTrue(audio.setCommunicationDevice(earpiece))
        } else {
            audio.isBluetoothScoOn = false
            audio.isSpeakerphoneOn = false
        }
        duringCall { service, store, _ ->
            assertEquals(AudioRoute.EARPIECE, ActiveAudioRoute.current(audio))
            assertNull(store.all().single().earbudsNote)
            assertFalse(notification(service).actions.any { it.title.toString() == context.getString(R.string.use_speaker) })
            selectHeadset()
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
            assertEquals(AudioRoute.BLUETOOTH, ActiveAudioRoute.current(audio))
            assertEquals(EarbudsWarning.NOTE, store.all().single().earbudsNote)
            assertTrue(notification(service).actions.any { it.title.toString() == context.getString(R.string.use_speaker) })
            settings.autoSpeaker = true
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(AudioRoute.SPEAKER, ActiveAudioRoute.current(audio))
            assertEquals(listOf(AudioRoute.EARPIECE, AudioRoute.BLUETOOTH, AudioRoute.SPEAKER),
                store.all().single().routeTimeline.map { it.route })
        }
    }

    @Test fun endedCallActionDoesNotRouteOrStartAnotherRecording() {
        selectHeadset()
        duringCall { service, _, id ->
            recordingState.value = false
            service.onStartCommand(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_USE_SPEAKER)
                .putExtra(RecordingService.EXTRA_ID, id), 0, 4)
            assertEquals(AudioRoute.BLUETOOTH, ActiveAudioRoute.current(audio))
            assertFalse(RecordingService.isRecording.value)
            assertNull(shadowOf(context as Application).nextStartedActivity)
        }
    }
}
