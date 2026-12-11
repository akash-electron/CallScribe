package com.callscribe.app

import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import com.callscribe.app.core.ShizukuSources
import com.callscribe.app.selfadb.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Uses only emulator-5554. Pairing codes are never printed, saved or included in assertions. */
@RunWith(AndroidJUnit4::class)
class SelfAdbDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val context: Context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }
    private fun click(text: String) { requireNotNull(device.wait(Until.findObject(By.text(text)), 8_000)) { "Expected test control missing: $text" }.click() }

    @Test fun pairThroughNotificationThenCaptureAsShellUid() = runBlocking {
        assertEquals("37", android.os.Build.VERSION.SDK_INT.toString())
        shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        shell("pm grant ${context.packageName} android.permission.RECORD_AUDIO")
        shell("settings put global development_settings_enabled 1")
        shell("cmd statusbar collapse")
        shell("am start -n ${context.packageName}/com.callscribe.app.MainActivity")
        device.wait(Until.findObject(By.text("OK")), 1_000)?.click()
        device.wait(Until.hasObject(By.pkg(context.packageName)), 5_000)
        instrumentation.runOnMainSync { SelfAdbController.beginPairing(context) }
        shell("cmd statusbar collapse")
        shell("am start -W -a android.settings.APPLICATION_DEVELOPMENT_SETTINGS")
        device.wait(Until.hasObject(By.res("com.android.settings", "recycler_view")), 8_000)
        UiScrollable(UiSelector().resourceId("com.android.settings:id/recycler_view")).scrollTextIntoView("Wireless debugging")
        click("Wireless debugging")
        device.wait(Until.findObject(By.res("android", "button1")), 1_000)?.click()
        val toggle = device.wait(Until.findObject(By.res("com.android.settings", "switch_widget")), 5_000)
            ?: device.findObject(By.clazz("android.widget.Switch"))
        if (toggle != null && !toggle.isChecked) {
            toggle.click()
            device.wait(Until.findObject(By.res("android", "button1")), 3_000)?.click()
        }
        device.wait(Until.findObject(By.res("android", "button1")), 1_000)?.click()
        click("Pair device with pairing code")
        val codeNode = device.wait(Until.findObject(By.text(java.util.regex.Pattern.compile("[0-9]{6}"))), 8_000)
        val code = requireNotNull(codeNode) { "Pairing code not visible" }.text
        withTimeout(12_000) { SelfAdbController.status.first { it.pairingPortFound } }
        device.openNotification()
        click("Enter pairing code")
        val reply = device.wait(Until.findObject(By.res("com.android.systemui", "remote_input_text")), 5_000)
            ?: device.findObject(By.clazz("android.widget.EditText"))
        requireNotNull(reply) { "Notification reply missing" }.text = code
        val send = device.findObject(By.res("com.android.systemui", "remote_input_send"))
            ?: device.findObject(By.descContains("Send"))
        requireNotNull(send) { "Notification send missing" }.click()
        val result = withTimeoutOrNull(30_000) { SelfAdbController.status.first { it.state in setOf(SelfAdbState.CONNECTED, SelfAdbState.RETRY_PAIR) } }
            ?: SelfAdbController.status.value
        assertEquals("Pair/connect state (phase ${result.failure})", SelfAdbState.CONNECTED, result.state)
        assertEquals(2000, result.uid)
        device.pressBack()
        captureHelperAudio()
    }

    @Test fun reconnectSavedPairingThenCaptureAsShellUid() = runBlocking {
        instrumentation.runOnMainSync { SelfAdbController.initialize(context); SelfAdbController.refresh(); SelfAdbController.reconnect() }
        val result = withTimeout(30_000) { SelfAdbController.status.first { it.state in setOf(SelfAdbState.CONNECTED, SelfAdbState.RETRY_PAIR) } }
        assertEquals(SelfAdbState.CONNECTED, result.state)
        captureHelperAudio()
    }

    private suspend fun captureHelperAudio() {
        val output = File(context.cacheDir, "self-adb-device-test.m4a")
        val client = SelfAdbRecorderClient()
        // Fixture plays a known 440 Hz VoIP tone; test captures the production playback+mic input.
        shell("pm grant com.callscribe.voiptest android.permission.RECORD_AUDIO")
        shell("am start -n com.callscribe.voiptest/.CallActivity --ez start_call true")
        delay(1_000)
        try {
            client.bind()
            val started = client.start(listOf(ShizukuSources.PLAYBACK), output)
            assertTrue("Production shell source must start", started.started && started.running)
            delay(2_000)
            val stopped = requireNotNull(client.stop())
            assertTrue("AAC must be finalized", stopped.hasAudio)
            assertTrue("Known VoIP tone must produce non-silent remote audio", stopped.themPeak > 64)
            assertTrue("Audio file must contain samples", output.length() > 1000)
            val extractor = android.media.MediaExtractor()
            try { extractor.setDataSource(output.absolutePath); assertTrue(extractor.trackCount > 0); assertTrue(extractor.getTrackFormat(0).getLong(android.media.MediaFormat.KEY_DURATION) > 1_000_000) }
            finally { extractor.release() }
        } finally { client.close(); output.delete(); shell("am startservice -n com.callscribe.voiptest/.CallService -a stop") }
    }
}
