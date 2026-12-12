package com.callscribe.app.accessibility

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallRecordingGate
import com.callscribe.app.core.CallScreenDetection
import com.callscribe.app.core.CallScreenNode
import com.callscribe.app.core.CallerIdentity
import com.callscribe.app.core.ShizukuStatus
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.recording.RecordingService
import com.callscribe.app.recording.WhatsAppAudioTest
import com.callscribe.app.recording.WhatsAppAudioTestService
import com.callscribe.app.ui.readOnboardingStatus
import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class AutoRecordRegressionTest {
    private val context: Context get() = org.robolectric.RuntimeEnvironment.getApplication()

    @Before fun useIsolatedTestSettings() {
        // Robolectric has no Android Keystore. Substitute only at the encrypted storage boundary.
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val preferences = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        for (name in listOf("settings", "detection-diagnostics", "recordings")) {
            preferences[name] = context.getSharedPreferences("regression-$name", Context.MODE_PRIVATE)
        }
    }

    @Suppress("DEPRECATION")
    @Test fun realIncomingNodeTreeRetainsCallerThroughAnswerAndMinimising() {
        val audio = context.getSystemService(AudioManager::class.java)
        audio.mode = AudioManager.MODE_NORMAL
        val controller = Robolectric.buildService(CallAccessibilityService::class.java).create()
        val service = controller.get()
        val application = shadowOf(context as android.app.Application)
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        fun node(text: String = "", id: String = "", clickable: Boolean = false, visible: Boolean = true) =
            AccessibilityNodeInfo.obtain().apply {
                packageName = "com.whatsapp"; this.text = text; viewIdResourceName = "com.whatsapp:id/$id"
                isVisibleToUser = visible; isClickable = clickable
            }
        val root = node(id = "call_screen_root")
        val header = node(id = "header")
        shadowOf(root).addChild(header)
        shadowOf(header).addChild(node("प्रिया शर्मा", "title"))
        shadowOf(header).addChild(node("WhatsApp वॉइस कॉल", "subtitle"))
        shadowOf(root).addChild(node("जवाब दें", "accept_call_button", clickable = true))
        shadowOf(root).addChild(node("अस्वीकार करें", "decline_call_button", clickable = true))
        shadowOf(root).addChild(node("Unrelated hidden contact", "contact_name", visible = false))
        try {
            shadowOf(service).setRootInActiveWindow(root)
            ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(RecordingService.ACTION_PREPARE_CALL, application.nextStartedService.action)
            assertEquals("प्रिया शर्मा", CallScreenDetection.incoming("com.whatsapp", service.collectNodes(root))?.caller?.name)
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            service.onAccessibilityEvent(event)
            // An early audio-mode change while Answer/Decline remain visible is not an answer.
            assertNull(application.nextStartedService)
            val answered = node(id = "call_screen_root")
            shadowOf(answered).addChild(node("00:00", "subtitle"))
            shadowOf(answered).addChild(node("End call", "end_call_button", clickable = true))
            shadowOf(answered).addChild(node("Mute", "mute_button", clickable = true))
            shadowOf(service).setRootInActiveWindow(answered)
            service.onAccessibilityEvent(event)
            val start = application.nextStartedService
            assertEquals("प्रिया शर्मा", start.getStringExtra(RecordingService.EXTRA_CALLER_NAME))
            assertEquals("प्रिया शर्मा", start.getStringExtra(RecordingService.EXTRA_CALLER_LABEL))
            shadowOf(service).setRootInActiveWindow(null)
            service.onAccessibilityEvent(event)
            assertNull(application.nextStartedService)
            val gate = ReflectionHelpers.getField<CallRecordingGate>(CallConsentCoordinator, "gate")
            assertEquals("प्रिया शर्मा", gate.current(CallApp.WHATSAPP)?.caller?.name)
            audio.mode = AudioManager.MODE_NORMAL
            service.onAccessibilityEvent(event)
            assertNull(gate.current(CallApp.WHATSAPP))
        } finally {
            controller.destroy()
            CallConsentCoordinator.endAll(context)
            event.recycle()
        }
    }

    @Test fun enabledButUnboundServiceIsNotHealthyButDoesNotBlockNormalSetup() {
        shadowOf(context as android.app.Application).grantPermissions(
            android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.POST_NOTIFICATIONS)
        Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ComponentName(context, CallAccessibilityService::class.java).flattenToString())
        val status = readOnboardingStatus(context, AppSettings(context), ShizukuStatus.NOT_INSTALLED)
        assertFalse(status.callDetection)
        assertTrue(status.canContinue)
        assertFalse(status.phoneState)
    }

    @Test fun normalSetupCompletesWithOnlyMicrophoneAndNotifications() {
        Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
        shadowOf(context as android.app.Application).grantPermissions(
            android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.POST_NOTIFICATIONS)
        val settings = AppSettings(context)
        val status = readOnboardingStatus(context, settings, ShizukuStatus.NOT_INSTALLED)
        assertTrue(status.canContinue)
        assertEquals(2, status.grantedRequiredCount)
        assertFalse(status.phoneState)
        assertFalse(status.callDetection)
        assertFalse(settings.selfAdbEnabled)
        assertFalse(settings.shizukuEnabled)
        assertFalse(settings.autoSpeaker)
    }

    @Test fun accessibilityShortcutTargetsTheSpecificSystemServicePage() {
        com.callscribe.app.ui.openCallDetectionSettings(context)
        val intent = shadowOf(context as android.app.Application).nextStartedActivity
        assertEquals("android.settings.ACCESSIBILITY_DETAILS_SETTINGS", intent.action)
        assertEquals(ComponentName(context, CallAccessibilityService::class.java),
            intent.getParcelableExtra(android.content.Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java))
    }

    @Test fun automaticStartCannotUseAReceiverOrApplicationContextWhenAccessibilityIsDisconnected() {
        CallConsentCoordinator.observe(context, CallApp.WHATSAPP, CallerIdentity(), connected = true)
        assertNull(shadowOf(context as android.app.Application).nextStartedService)
        CallConsentCoordinator.endAll(context)
    }

    @Test fun enabledPhoneImportDoesNotStartACompetingMicrophoneRecording() {
        val settings = AppSettings(context)
        settings.builtInImportEnabledAt = 1L
        try {
            assertNull(CallConsentCoordinator.observe(context, CallApp.PHONE, CallerIdentity(number = "+919876543210"), connected = true))
            assertNull(shadowOf(context as android.app.Application).nextStartedService)
        } finally { settings.builtInImportEnabledAt = 0L }
    }

    @Suppress("DEPRECATION")
    @Test fun armedMatrixReusesDetectionAndHoldsNormalRecordingAndSpeakerUntilHangup() {
        val settings = AppSettings(context)
        settings.autoSpeaker = true
        WhatsAppAudioTest.initialize(context)
        val audio = context.getSystemService(AudioManager::class.java)
        audio.mode = AudioManager.MODE_NORMAL
        val controller = Robolectric.buildService(CallAccessibilityService::class.java).create()
        val service = controller.get()
        val application = shadowOf(context as android.app.Application)
        val root = connectedControls()
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        try {
            shadowOf(service).setRootInActiveWindow(root)
            ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(RecordingService.ACTION_PREPARE_CALL, application.nextStartedService.action)
            WhatsAppAudioTest.arm()
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            service.onAccessibilityEvent(event)
            val start = application.nextStartedService
            assertEquals(WhatsAppAudioTestService::class.java.name, start.component?.className)
            assertNull(application.nextStartedActivity)
            assertFalse(audio.isSpeakerphoneOn)
            assertTrue(settings.autoSpeaker)
            assertTrue(WhatsAppAudioTest.state.value.running)
            assertFalse(CallConsentCoordinator.canStart(context, CallApp.WHATSAPP, "anything"))
            WhatsAppAudioTest.finished() // Simulate completion while the call continues.
            service.onAccessibilityEvent(event)
            assertNull(application.nextStartedService)
            assertTrue(WhatsAppAudioTest.blocksRecording)
            assertFalse(audio.isSpeakerphoneOn)
            audio.mode = AudioManager.MODE_NORMAL
            service.onAccessibilityEvent(event)
            assertFalse(WhatsAppAudioTest.blocksRecording)
        } finally {
            controller.destroy()
            CallConsentCoordinator.endAll(context)
            WhatsAppAudioTest.initialize(context)
            event.recycle()
        }
    }

    @Suppress("DEPRECATION")
    @Test fun whatsAppCommunicationModeStartsWithCallControlsAndKeepsTheSessionWhileMinimised() {
        val audio = context.getSystemService(AudioManager::class.java)
        audio.mode = AudioManager.MODE_NORMAL
        val controller = Robolectric.buildService(CallAccessibilityService::class.java).create()
        val service = controller.get()
        val application = shadowOf(context as android.app.Application)
        val gate = ReflectionHelpers.getField<CallRecordingGate>(CallConsentCoordinator, "gate")
        val root = connectedControls()
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        try {
            shadowOf(service).setRootInActiveWindow(root)
            ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(RecordingService.ACTION_PREPARE_CALL, application.nextStartedService.action)
            assertNull(application.nextStartedService)
            assertFalse(gate.current(CallApp.WHATSAPP)!!.connected)

            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            val modeStartedAt = SystemClock.elapsedRealtime()
            service.onAccessibilityEvent(event)

            val start = application.nextStartedService
            assertNotNull(start)
            assertEquals(RecordingService::class.java.name, start.component?.className)
            assertEquals(RecordingService.ACTION_START, start.action)
            assertEquals(CallApp.WHATSAPP.name, start.getStringExtra(RecordingService.EXTRA_CALL_APP))
            assertFalse(start.getBooleanExtra(RecordingService.EXTRA_MANUAL, true))
            assertEquals(modeStartedAt, gate.current(CallApp.WHATSAPP)?.createdAt)
            assertTrue(CallConsentCoordinator.canStart(service, CallApp.WHATSAPP,
                start.getStringExtra(RecordingService.EXTRA_CALL_SESSION)))

            // Minimising while the mode stays active must retain this recording session.
            shadowOf(service).setRootInActiveWindow(null)
            service.onAccessibilityEvent(event)
            assertNull(application.nextStartedService)
            assertEquals(start.getStringExtra(RecordingService.EXTRA_CALL_SESSION), gate.current(CallApp.WHATSAPP)?.id)

            audio.mode = AudioManager.MODE_NORMAL
            service.onAccessibilityEvent(event)
            assertNull(gate.current(CallApp.WHATSAPP))
        } finally {
            controller.destroy()
            CallConsentCoordinator.endAll(context)
            event.recycle()
        }
    }

    @Suppress("DEPRECATION")
    private fun connectedControls(): AccessibilityNodeInfo = AccessibilityNodeInfo.obtain().apply {
        packageName = "com.whatsapp"; isVisibleToUser = true
        for (label in listOf("End call", "Mute")) shadowOf(this).addChild(AccessibilityNodeInfo.obtain().apply {
            packageName = "com.whatsapp"; contentDescription = label; isVisibleToUser = true; isClickable = true
        })
    }
}
