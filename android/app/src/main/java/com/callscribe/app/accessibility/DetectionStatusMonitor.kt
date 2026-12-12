package com.callscribe.app.accessibility

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn

/** All status surfaces share one debounced value. Settings polling runs only while a UI observes it. */
object DetectionStatusMonitor {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sharedStatus: StateFlow<DetectionStatus>? = null

    @OptIn(FlowPreview::class)
    @Synchronized fun observe(context: Context): StateFlow<DetectionStatus> {
        sharedStatus?.let { return it }
        val application = context.applicationContext
        fun snapshot(health: DetectionHealth, now: Long): DetectionStatus = health.status(
            enabled(application),
            ContextCompat.checkSelfPermission(application, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
            now
        )
        val initial = snapshot(DetectionDiagnostics.health.value, SystemClock.elapsedRealtime())
        val ticks = flow {
            while (true) {
                emit(Unit)
                delay(1_000)
            }
        }
        // Unchanged samples/heartbeats must not restart the three-second delay.
        return combine(DetectionDiagnostics.health, ticks) { health, _ ->
            snapshot(health, SystemClock.elapsedRealtime())
        }.distinctUntilChanged().debounce(DetectionStatus.DEBOUNCE_MS)
            .stateIn(scope, SharingStarted.WhileSubscribed(), initial).also { sharedStatus = it }
    }

    fun enabled(context: Context): Boolean {
        val component = ComponentName(context, CallAccessibilityService::class.java)
        val listed = runCatching {
            context.getSystemService(AccessibilityManager::class.java)
                .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { ComponentName(it.resolveInfo.serviceInfo.packageName, it.resolveInfo.serviceInfo.name) == component }
        }.getOrDefault(false)
        if (listed) return true
        return runCatching {
            Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1 &&
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                    .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component }
        }.getOrDefault(false)
    }
}
