package com.callscribe.app.accessibility

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.core.AutoRecordPath
import com.callscribe.app.core.AutoRecordStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class DetectionStatusMonitorTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val looper get() = shadowOf(Looper.getMainLooper())

    @Before fun prepareSettingsAndPermissions() {
        // Substitute only the encrypted storage boundary: Robolectric has no Android Keystore.
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val preferences = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        for (name in listOf("settings", "detection-diagnostics")) {
            preferences[name] = context.getSharedPreferences("detection-status-$name", Context.MODE_PRIVATE)
        }
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
        enableDetection(true)
    }

    @Test fun handlerBeatsEveryThirtySecondsWithoutWindowEventsAndStopsOnUnbindAndDestroy() {
        val controller = Robolectric.buildService(CallAccessibilityService::class.java).create()
        val service = controller.get()
        try {
            ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            looper.idle()
            val connectedAt = DetectionDiagnostics.health.value.heartbeat
            looper.idleFor(Duration.ofMillis(29_999))
            assertEquals(connectedAt, DetectionDiagnostics.health.value.heartbeat)
            looper.idleFor(Duration.ofMillis(1))
            assertEquals(connectedAt + 30_000, DetectionDiagnostics.health.value.heartbeat)
            looper.idleFor(Duration.ofMinutes(5))
            val health = DetectionDiagnostics.health.value
            assertEquals(connectedAt + 330_000, health.heartbeat)
            assertEquals(DetectionStatus.ACTIVE, health.status(true, true, SystemClock.elapsedRealtime()))
            service.onUnbind(Intent())
            assertFalse(DetectionDiagnostics.health.value.connected)
            val events = DetectionDiagnostics.entries.value.count { it.event == DetectionEvent.HEARTBEAT }
            looper.idleFor(Duration.ofMinutes(1))
            assertEquals(0L, DetectionDiagnostics.health.value.heartbeat)
            assertEquals(events, DetectionDiagnostics.entries.value.count { it.event == DetectionEvent.HEARTBEAT })
            ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            looper.idleFor(Duration.ofSeconds(30))
            assertTrue(DetectionDiagnostics.health.value.connected)
            assertEquals(events + 1, DetectionDiagnostics.entries.value.count { it.event == DetectionEvent.HEARTBEAT })
        } finally {
            controller.destroy()
        }
        looper.idleFor(Duration.ofMinutes(1))
        assertFalse(DetectionDiagnostics.health.value.connected)
        assertEquals(0L, DetectionDiagnostics.health.value.heartbeat)
    }

    @Test fun sharedStatusKeepsIdleDetectionAndHomePathActiveThenDebouncesStaleWarningAndRecovery() {
        DetectionDiagnostics.connected(true)
        val status = DetectionStatusMonitor.observe(context)
        assertSame(status, DetectionStatusMonitor.observe(context))
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        val changes = mutableListOf<DetectionStatus>()
        scope.launch { status.collect { changes += it } }
        fun homeStatus() = AutoRecordStatus.evaluate(false, false, false, false, true,
            status.value.enabled, status.value.active, status.value != DetectionStatus.MICROPHONE_MISSING, true)
        try {
            looper.idle()
            looper.idleFor(Duration.ofSeconds(120))
            assertEquals(DetectionStatus.ACTIVE, status.value)
            assertEquals(listOf(AutoRecordPath.WHATSAPP_ACCESSIBILITY), homeStatus().paths)
            looper.idleFor(Duration.ofMillis(3_999))
            assertEquals(DetectionStatus.ACTIVE, status.value)
            looper.idleFor(Duration.ofMillis(1))
            assertEquals(DetectionStatus.MAY_BE_PAUSED, status.value)
            assertTrue(homeStatus().on)
            DetectionDiagnostics.beat()
            looper.idle()
            looper.idleFor(Duration.ofMillis(2_999))
            assertEquals(DetectionStatus.MAY_BE_PAUSED, status.value)
            looper.idleFor(Duration.ofMillis(1))
            assertEquals(DetectionStatus.ACTIVE, status.value)
            assertEquals(listOf(DetectionStatus.ACTIVE, DetectionStatus.MAY_BE_PAUSED, DetectionStatus.ACTIVE), changes)
        } finally {
            scope.cancel()
            looper.idle()
            DetectionDiagnostics.connected(false)
        }
    }

    @Test fun permissionAndSettingsChangesUseTheSameDebounceAndAQuickDisconnectNeverFlashesOff() {
        DetectionDiagnostics.connected(true)
        val status = DetectionStatusMonitor.observe(context)
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        val changes = mutableListOf<DetectionStatus>()
        scope.launch { status.collect { changes += it } }
        try {
            looper.idle()
            DetectionDiagnostics.connected(false)
            looper.idle()
            looper.idleFor(Duration.ofMillis(2_999))
            DetectionDiagnostics.connected(true)
            looper.idle()
            looper.idleFor(Duration.ofSeconds(4))
            assertEquals(listOf(DetectionStatus.ACTIVE), changes)
            DetectionDiagnostics.record(DetectionEvent.FGS_START_BLOCKED)
            looper.idleFor(Duration.ofSeconds(4))
            assertEquals(DetectionStatus.ACTIVE, status.value)
            shadowOf(context).denyPermissions(Manifest.permission.RECORD_AUDIO)
            looper.idleFor(Duration.ofSeconds(3))
            assertEquals(DetectionStatus.ACTIVE, status.value)
            looper.idleFor(Duration.ofSeconds(1))
            assertEquals(DetectionStatus.MICROPHONE_MISSING, status.value)
            shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
            looper.idleFor(Duration.ofSeconds(4))
            assertEquals(DetectionStatus.ACTIVE, status.value)
            enableDetection(false)
            looper.idleFor(Duration.ofSeconds(4))
            assertEquals(DetectionStatus.DISABLED, status.value)
            enableDetection(true)
            looper.idleFor(Duration.ofSeconds(4))
            assertEquals(DetectionStatus.ACTIVE, status.value)
            DetectionDiagnostics.connected(false)
            looper.idle()
            looper.idleFor(Duration.ofMillis(2_999))
            assertEquals(DetectionStatus.ACTIVE, status.value)
            looper.idleFor(Duration.ofMillis(1))
            assertEquals(DetectionStatus.DISCONNECTED, status.value)
        } finally {
            scope.cancel()
            looper.idle()
            DetectionDiagnostics.connected(false)
        }
    }

    @Test fun unchangedHeartbeatsDoNotRestartDebounceAndChangingCandidateRestartsTheFullDelay() {
        DetectionDiagnostics.connected(true)
        val status = DetectionStatusMonitor.observe(context)
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        scope.launch { status.collect {} }
        try {
            looper.idle()
            DetectionDiagnostics.connected(false)
            looper.idle()
            looper.idleFor(Duration.ofMillis(2_999))
            shadowOf(context).denyPermissions(Manifest.permission.RECORD_AUDIO)
            DetectionDiagnostics.record(DetectionEvent.MICROPHONE_PERMISSION_BLOCKED)
            looper.idle()
            looper.idleFor(Duration.ofMillis(2_999))
            assertEquals(DetectionStatus.ACTIVE, status.value)
            looper.idleFor(Duration.ofMillis(1))
            assertEquals(DetectionStatus.MICROPHONE_MISSING, status.value)
            shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO)
            DetectionDiagnostics.connected(true)
            looper.idle()
            looper.idleFor(Duration.ofMillis(1_000))
            DetectionDiagnostics.beat()
            looper.idle()
            looper.idleFor(Duration.ofMillis(1_000))
            DetectionDiagnostics.beat()
            looper.idle()
            looper.idleFor(Duration.ofMillis(999))
            assertEquals(DetectionStatus.MICROPHONE_MISSING, status.value)
            looper.idleFor(Duration.ofMillis(1))
            assertEquals(DetectionStatus.ACTIVE, status.value)
        } finally {
            scope.cancel()
            looper.idle()
            DetectionDiagnostics.connected(false)
        }
    }

    private fun enableDetection(enabled: Boolean) {
        Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, if (enabled) 1 else 0)
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            if (enabled) ComponentName(context, CallAccessibilityService::class.java).flattenToString() else "")
    }
}
