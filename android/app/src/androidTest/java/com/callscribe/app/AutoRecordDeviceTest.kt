package com.callscribe.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.callscribe.app.accessibility.CallAccessibilityService
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.recording.RecordingService
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutoRecordDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val context: Context = instrumentation.targetContext
    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }
    private fun setServices(value: String) { shell(if (value.isBlank()) "settings delete secure enabled_accessibility_services"
        else "settings put secure enabled_accessibility_services $value") }
    private fun await(message: String, predicate: () -> Boolean) {
        val until = System.currentTimeMillis() + 15_000
        while (!predicate() && System.currentTimeMillis() < until) Thread.sleep(150)
        assertTrue(message, predicate())
    }

    @Test fun communicationCallStartsStaysActiveWhenMinimisedAndStopsAtNormal() {
        shell("pm grant ${context.packageName} android.permission.RECORD_AUDIO")
        shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        shell("pm grant com.callscribe.voiptest android.permission.RECORD_AUDIO")
        shell("pm grant com.callscribe.voiptest android.permission.POST_NOTIFICATIONS")
        val component = ComponentName(context, CallAccessibilityService::class.java).flattenToString()
        val oldServices = shell("settings get secure enabled_accessibility_services").split(':')
            .filter { ComponentName.unflattenFromString(it) != null }.joinToString(":")
        val oldEnabled = shell("settings get secure accessibility_enabled")
        val settings = AppSettings(context)
        val oldApps = settings.selectedApps
        val oldRules = settings.rules
        try {
            settings.selectedApps = com.callscribe.app.core.CallApp.defaults
            settings.rules = com.callscribe.app.core.RecordingRules()
            shell("appops set ${context.packageName} ACCESS_RESTRICTED_SETTINGS allow")
            setServices(oldServices.split(':').filter { it.isNotBlank() && it != component }.joinToString(":"))
            setServices((oldServices.split(':') + component).filter { it.isNotBlank() }.distinct().joinToString(":"))
            shell("settings put secure accessibility_enabled 1")
            await("Accessibility must bind") { CallAccessibilityService.connected.value }
            val fixture = Intent().setComponent(ComponentName("com.callscribe.voiptest", "com.callscribe.voiptest.CallActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("start_call", true)
            context.startActivity(fixture)
            await("Call must auto-record") { RecordingService.activeCall.value != null }
            val id = RecordingService.activeCall.value!!.id
            shell("input keyevent KEYCODE_HOME")
            Thread.sleep(2_000)
            assertEquals("Minimising must keep the same session", id, RecordingService.activeCall.value?.id)
            shell("am startservice -n com.callscribe.voiptest/.CallService -a stop")
            await("NORMAL must stop recording") { !RecordingService.isRecording.value }
            await("Recording must be finalized") { RecordingStore(context).all().any { it.id == id && it.durationMs >= 1_000 } }
        } finally {
            shell("am startservice -n com.callscribe.voiptest/.CallService -a stop")
            settings.selectedApps = oldApps; settings.rules = oldRules
            setServices(oldServices)
            shell("settings put secure accessibility_enabled ${oldEnabled.toIntOrNull() ?: 0}")
        }
    }
}
