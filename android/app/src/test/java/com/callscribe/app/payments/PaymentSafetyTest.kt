package com.callscribe.app.payments

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import com.callscribe.app.R
import com.callscribe.app.accessibility.CallAccessibilityService
import com.callscribe.app.accessibility.CallAccessibilitySettings
import com.callscribe.app.core.CallApp
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.core.ActiveCall
import com.callscribe.app.recording.RecordingService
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAccessibilityService
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = Application::class, shadows = [PaymentAccessibilityShadow::class])
@ConscryptMode(ConscryptMode.Mode.OFF)
class PaymentSafetyTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val settings get() = AppSettings(context)
    private val notifications get() = shadowOf(context.getSystemService(NotificationManager::class.java))

    @Before fun isolateStorageAndWork() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val prefs = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        for (name in listOf("settings", "detection-diagnostics")) {
            prefs[name] = context.getSharedPreferences("payment-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
        }
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        if (runCatching { WorkManager.getInstance(context) }.isFailure)
            WorkManager.initialize(context, Configuration.Builder().setExecutor(java.util.concurrent.Executor { it.run() }).build())
    }

    private fun withService(check: (CallAccessibilityService, PaymentAccessibilityShadow) -> Unit) {
        val controller = Robolectric.buildService(CallAccessibilityService::class.java).create()
        val service = controller.get()
        try {
            ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            check(service, Shadow.extract(service))
        } finally { controller.destroy(); shadowOf(Looper.getMainLooper()).idle() }
    }

    @Test fun notificationPauseCallsDisableSelfSchedulesTenMinuteReminderAndLinksToSettingsOnly() {
        withService { _, serviceShadow ->
            settings.paymentReminderEnabled = true
            val active = notifications.getNotification(WhatsAppPaymentSafety.STATUS_ID)
            assertTrue(active.flags and Notification.FLAG_ONGOING_EVENT != 0)
            val action = active.actions.single()
            assertEquals(context.getString(R.string.payment_pause), action.title.toString())
            assertEquals(WhatsAppPaymentSafety.ACTION_PAUSE, shadowOf(action.actionIntent).savedIntent.action)
            PaymentPauseReceiver().onReceive(context, shadowOf(action.actionIntent).savedIntent)
            assertEquals(1, serviceShadow.disableCalls)
            assertFalse(CallAccessibilityService.connected.value)
            assertTrue(settings.whatsAppPaymentPaused)
            val work = WorkManager.getInstance(context).getWorkInfosForUniqueWork(WhatsAppPaymentSafety.REMINDER_WORK).get(10, TimeUnit.SECONDS)
            assertEquals(1, work.count { it.state == WorkInfo.State.ENQUEUED })
            assertEquals(600_000L, WhatsAppPaymentSafety.reminderRequest(settings.paymentReminderMinutes).workSpec.initialDelay)
            val paused = notifications.getNotification(WhatsAppPaymentSafety.STATUS_ID)
            assertTrue(paused.extras.getCharSequence(Notification.EXTRA_TEXT).toString().startsWith(context.getString(R.string.payment_paused_notification)))
            assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, shadowOf(paused.contentIntent).savedIntent.action)
            assertEquals(ComponentName(context, CallAccessibilityService::class.java).flattenToString(),
                shadowOf(paused.contentIntent).savedIntent.getStringExtra(":settings:fragment_args_key"))
            assertFalse(WhatsAppPaymentSafety.pause(context))
            assertEquals(1, serviceShadow.disableCalls)
        }
    }

    @Test fun reminderOnlyNotifiesAndManualReconnectClearsPauseAndCancelsWork() {
        withService { service, serviceShadow ->
            settings.paymentReminderEnabled = true
            assertTrue(WhatsAppPaymentSafety.pause(context))
            val worker = TestListenableWorkerBuilder<PaymentReminderWorker>(context).build()
            worker.doWork()
            assertNotNull(notifications.getNotification(WhatsAppPaymentSafety.REMINDER_ID))
            assertEquals(1, serviceShadow.disableCalls)
            assertTrue(settings.whatsAppPaymentPaused)
            assertFalse(CallAccessibilityService.connected.value)
            ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            assertFalse(settings.whatsAppPaymentPaused)
            assertNull(notifications.getNotification(WhatsAppPaymentSafety.REMINDER_ID))
            val work = WorkManager.getInstance(context).getWorkInfosForUniqueWork(WhatsAppPaymentSafety.REMINDER_WORK).get(10, TimeUnit.SECONDS)
            assertTrue(work.all { it.state == WorkInfo.State.CANCELLED })
            worker.doWork()
            assertNull(notifications.getNotification(WhatsAppPaymentSafety.REMINDER_ID))
        }
    }

    @Test fun tilePausesTheActualServiceAndDefaultReminderIsOptInEvenWithoutNotificationPermission() {
        assertFalse(settings.paymentReminderEnabled)
        withService { _, serviceShadow ->
            notifications.setNotificationsEnabled(false)
            val tile = Robolectric.buildService(WhatsAppRecordingTile::class.java).create().get()
            tile.onClick()
            assertEquals(1, serviceShadow.disableCalls)
            assertTrue(settings.whatsAppPaymentPaused)
            assertTrue(WorkManager.getInstance(context).getWorkInfosForUniqueWork(WhatsAppPaymentSafety.REMINDER_WORK).get(10, TimeUnit.SECONDS).isEmpty())
        }
    }

    @Suppress("DEPRECATION")
    @Test fun windowParsingRejectsBankingAppsAndOtherVoipPackagesEvenWhenSelected() {
        withService { service, _ ->
            settings.selectedApps = CallApp.entries.toSet()
            for (pkg in listOf("com.snapmint.customer.app", "org.telegram.messenger", "org.thoughtcrime.securesms")) {
                val root = AccessibilityNodeInfo.obtain().apply { packageName = pkg; text = "Private account content" }
                assertTrue(service.collectNodes(root).isEmpty())
                root.recycle()
            }
            val root = AccessibilityNodeInfo.obtain().apply { packageName = "com.whatsapp"; text = "End call" }
            assertEquals(1, service.collectNodes(root).size)
            settings.selectedApps = emptySet()
            assertTrue(service.collectNodes(root).isEmpty())
            root.recycle()
        }
    }

    @Test fun legacyTransportSettingsCannotEnableLabOrStartBackgroundWork() {
        settings.selfAdbEnabled = true
        settings.shizukuEnabled = true
        assertFalse(settings.labEnabled)
        assertFalse(settings.selfAdbEnabled)
        assertFalse(settings.shizukuEnabled)
        com.callscribe.app.selfadb.SelfAdbController.initialize(context)
        assertEquals(com.callscribe.app.selfadb.SelfAdbState.OFF, com.callscribe.app.selfadb.SelfAdbController.status.value.state)
        assertNull(shadowOf(context).nextStartedService)
        settings.labEnabled = true
        assertTrue(settings.selfAdbEnabled)
        settings.labEnabled = false
        settings.labEnabled = true
        assertFalse(settings.selfAdbEnabled)
        assertFalse(settings.shizukuEnabled)
    }

    @Test fun settingsOffersSpecificServicePageThenStandardAccessibilityFallback() {
        val intents = CallAccessibilitySettings.intents(context)
        assertEquals("android.settings.ACCESSIBILITY_DETAILS_SETTINGS", intents.first().action)
        assertEquals(ComponentName(context, CallAccessibilityService::class.java),
            intents.first().getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_COMPONENT_NAME))
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, intents.last().action)
    }

    @Test fun paymentPauseAndAccessibilityUnbindNeverSendStopToAnActiveVoipRecording() {
        val recording: MutableStateFlow<Boolean> = ReflectionHelpers.getStaticField(RecordingService::class.java, "mutableRecording")
        val active: MutableStateFlow<ActiveCall?> = ReflectionHelpers.getStaticField(RecordingService::class.java, "mutableActiveCall")
        withService { service, serviceShadow ->
            ReflectionHelpers.setField(service, "callActive", true)
            ReflectionHelpers.setField(service, "callPackage", "com.whatsapp")
            recording.value = true
            active.value = ActiveCall("payment-call", CallApp.WHATSAPP.name, "Unknown caller", 0)
            try {
                assertTrue(WhatsAppPaymentSafety.pause(context))
                assertEquals(1, serviceShadow.disableCalls)
                service.onUnbind(Intent())
                assertNull("Pausing detection must never ask the foreground recorder to stop", shadowOf(context).nextStartedService)
                assertTrue(RecordingService.isRecording.value)
            } finally {
                recording.value = false
                active.value = null
            }
        }
    }

    @Test fun reminderDoesNotAskToReenableDetectionUntilTheActiveCallEnds() {
        val recording: MutableStateFlow<Boolean> = ReflectionHelpers.getStaticField(RecordingService::class.java, "mutableRecording")
        val active: MutableStateFlow<ActiveCall?> = ReflectionHelpers.getStaticField(RecordingService::class.java, "mutableActiveCall")
        settings.paymentReminderEnabled = true
        settings.whatsAppPaymentPaused = true
        recording.value = true
        active.value = ActiveCall("payment-call", CallApp.WHATSAPP.name, "Unknown caller", 0)
        val worker = TestListenableWorkerBuilder<PaymentReminderWorker>(context).build()
        try {
            worker.doWork()
            assertNull(notifications.getNotification(WhatsAppPaymentSafety.REMINDER_ID))
            assertNull(notifications.getNotification(WhatsAppPaymentSafety.STATUS_ID))
            recording.value = false
            active.value = null
            worker.doWork()
            assertNotNull(notifications.getNotification(WhatsAppPaymentSafety.REMINDER_ID))
        } finally { recording.value = false; active.value = null }
    }
}

/** Records the framework boundary; production still invokes the real AccessibilityService.disableSelf(). */
@Implements(AccessibilityService::class)
class PaymentAccessibilityShadow : ShadowAccessibilityService() {
    var disableCalls = 0
    @Implementation fun disableSelf() { disableCalls++ }
}
