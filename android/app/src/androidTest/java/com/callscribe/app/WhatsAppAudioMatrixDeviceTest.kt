package com.callscribe.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.callscribe.app.accessibility.CallAccessibilityService
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.RecordingRules
import com.callscribe.app.core.WhatsAppAudioMatrix
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.recording.MatrixOutcome
import com.callscribe.app.recording.MatrixRun
import com.callscribe.app.recording.RecordingService
import com.callscribe.app.recording.WhatsAppAudioTest
import com.callscribe.app.recording.WhatsAppAudioTestService
import com.callscribe.app.recording.WhatsAppAudioTestStore
import org.junit.Assert.*
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

/** Run only on emulator-5554, with the existing debug-only voipTest APK installed. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class WhatsAppAudioMatrixDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val configuration = Configurator.getInstance().setUiAutomationFlags(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val context: Context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).bufferedReader().use { it.readText().trim() }
    private fun await(message: String, timeout: Long = 15_000, predicate: () -> Boolean) {
        val until = System.currentTimeMillis() + timeout
        while (!predicate() && System.currentTimeMillis() < until) Thread.sleep(100)
        assertTrue("$message (matrixBusy=${WhatsAppAudioTest.blocksRecording}, recording=${RecordingService.isRecording.value})", predicate())
    }
    private fun fixture() = context.startActivity(Intent().setComponent(ComponentName("com.callscribe.voiptest", "com.callscribe.voiptest.CallActivity"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK).putExtra("start_call", true))

    private fun visible(selector: BySelector): UiObject2 {
        repeat(30) {
            automation.clearCache()
            val node = device.findObject(selector)
            val bounds = node?.visibleBounds
            val center = bounds?.centerY()
            if (node != null && bounds != null && bounds.height() > 0 && bounds.top >= device.displayHeight / 8 &&
                bounds.bottom <= device.displayHeight * 98 / 100) return node
            val distance = if (center == null) device.displayHeight / 4 else
                (center - device.displayHeight / 2).coerceIn(-device.displayHeight / 4, device.displayHeight / 4)
            device.swipe(device.displayWidth / 2, device.displayHeight / 2,
                device.displayWidth / 2, device.displayHeight / 2 - distance, 50)
            device.waitForIdle()
        }
        error("Test control did not become visible: $selector")
    }

    private fun tap(selector: BySelector) {
        val visibleNode = visible(selector)
        val text = visibleNode.text.orEmpty()
        val description = visibleNode.contentDescription.orEmpty()
        automation.clearCache()
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if ((description.isNotEmpty() && node.contentDescription?.toString() == description) ||
                (text.isNotEmpty() && node.text?.toString() == text)) return node
            for (index in 0 until node.childCount) node.getChild(index)?.let { child -> find(child)?.let { return it } }
            return null
        }
        var node = find(checkNotNull(automation.rootInActiveWindow))
        while (node != null && !node.isClickable) node = node.parent
        assertTrue("Actual button must accept its accessibility click", node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
        device.waitForIdle()
    }

    private fun controlEnabled(selector: BySelector): Boolean {
        // Compose exposes the description as a child; only the clickable parent owns disabled state.
        automation.clearCache()
        var node = device.findObject(selector)
        while (node != null && !node.isClickable) node = node.parent
        return node?.isEnabled == true
    }

    private fun activateDescription(description: String) {
        // ACTION_CLICK avoids stale screen coordinates during Compose lazy-list scrolling.
        tap(By.desc(description))
    }

    private fun reviewAndChoose(run: MatrixRun, settings: AppSettings) {
        settings.uiLanguage = "en"; settings.onboardingComplete = true
        device.pressHome()
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertTrue(device.wait(Until.hasObject(By.text("Settings")), 10_000))
        (device.findObject(By.desc("Settings")) ?: device.findObject(By.text("Settings"))).click()
        device.waitForIdle()
        tap(By.text("WhatsApp call recording (advanced)"))
        tap(By.text("Audio test (during a call)"))
        visible(By.text("Latest test results"))
        assertTrue(device.takeScreenshot(File(context.getExternalFilesDir(null), "v014-audiotest-results.png")))
        val playable = run.samples.firstOrNull { it.setup.hints && it.outcome == MatrixOutcome.RECORDED && it.uri != null }
            ?: run.samples.first { it.outcome == MatrixOutcome.RECORDED && it.uri != null }
        val playDescription = context.getString(R.string.test_play_description, playable.fileName)
        val useDescription = context.getString(R.string.matrix_use_setup_description, playable.fileName)
        assertFalse("Choosing requires listening first", controlEnabled(By.desc(useDescription)))
        activateDescription(playDescription)
        await("Playback must start", 5_000) {
            automation.clearCache()
            device.hasObject(By.desc(context.getString(R.string.test_stop_description, playable.fileName)))
        }
        // The choose button can be below the viewport when Play is the last visible control.
        visible(By.desc(useDescription))
        await("Playback must complete before choosing", 12_000) {
            controlEnabled(By.desc(useDescription))
        }
        activateDescription(useDescription)
        await("UI must save source, hints and gain", 5_000) { settings.whatsAppAudioSetup == playable.setup }
        assertEquals(playable.setup, AppSettings(context).whatsAppAudioSetup)
        assertTrue(device.takeScreenshot(File(context.getExternalFilesDir(null), "v014-audiotest-selected.png")))
    }

    @Test fun reviewExistingResultsPlaybackAndChoice() {
        assertEquals("Emulator only", "1", shell("getprop ro.kernel.qemu"))
        val settings = AppSettings(context)
        val prefs = SecureStorage.preferences(context, "settings")
        val keys = listOf("whatsAppAudioSetup", "normalSource.WHATSAPP", "preferredSource.WHATSAPP", "uiLanguage", "onboardingComplete")
        val before = prefs.all.filterKeys { it in keys }
        try {
            WhatsAppAudioTest.initialize(context)
            reviewAndChoose(checkNotNull(WhatsAppAudioTest.state.value.run), settings)
        } catch (failure: Throwable) {
            device.dumpWindowHierarchy(File(context.getExternalFilesDir(null), "v014-audiotest-failure.xml"))
            device.takeScreenshot(File(context.getExternalFilesDir(null), "v014-audiotest-failure.png"))
            throw failure
        } finally {
            val restore = prefs.edit()
            keys.forEach { key -> when (val value = before[key]) {
                is String -> restore.putString(key, value)
                is Int -> restore.putInt(key, value)
                is Boolean -> restore.putBoolean(key, value)
                else -> restore.remove(key)
            } }
            restore.commit()
        }
    }

    @Test fun realDetectionRunsMatrixWithoutRoutingOrOpeningUiAndRestoresOnServiceDeath() {
        assertTrue("Emulator only", android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.MODEL.contains("sdk_gphone"))
        shell("pm grant ${context.packageName} android.permission.RECORD_AUDIO")
        shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        shell("pm grant com.callscribe.voiptest android.permission.RECORD_AUDIO")
        shell("pm grant com.callscribe.voiptest android.permission.POST_NOTIFICATIONS")
        val component = ComponentName(context, CallAccessibilityService::class.java).flattenToString()
        val oldServices = shell("settings get secure enabled_accessibility_services").split(':').filter { ComponentName.unflattenFromString(it) != null }.joinToString(":")
        val oldEnabled = shell("settings get secure accessibility_enabled")
        val settings = AppSettings(context)
        val oldApps = settings.selectedApps; val oldRules = settings.rules; val oldSpeaker = settings.autoSpeaker
        val oldSetup = settings.whatsAppAudioSetup
        val oldLanguage = settings.uiLanguage; val oldComplete = settings.onboardingComplete
        val oldProfiles = SecureStorage.preferences(context, "settings").all.filterKeys {
            it in setOf("normalSource.WHATSAPP", "preferredSource.WHATSAPP") }
        val oldSelfAdb = settings.selfAdbEnabled; val oldShizuku = settings.shizukuEnabled
        val oldAddress = settings.desktopAddress
        val audio = context.getSystemService(AudioManager::class.java)
        val hintMarker = File(context.noBackupFilesDir, "audio-hal-hints.pending")
        try {
            settings.selectedApps = CallApp.defaults; settings.rules = RecordingRules(); settings.autoSpeaker = true
            settings.selfAdbEnabled = false; settings.shizukuEnabled = false
            settings.desktopAddress = "" // Production-path smoke must not enqueue an external upload.
            shell("appops set ${context.packageName} ACCESS_RESTRICTED_SETTINGS allow")
            val withoutTest = oldServices.split(':').filter { it.isNotBlank() && it != component }.joinToString(":")
            if (withoutTest.isBlank()) shell("settings delete secure enabled_accessibility_services")
            else shell("settings put secure enabled_accessibility_services $withoutTest")
            shell("settings put secure enabled_accessibility_services ${(oldServices.split(':') + component).filter(String::isNotBlank).distinct().joinToString(":")}")
            shell("settings put secure accessibility_enabled 1")
            await("Accessibility must bind") { CallAccessibilityService.connected.value }
            await("Existing recorder must be idle") { !RecordingService.serviceActive }
            WhatsAppAudioTest.options(2, false)
            WhatsAppAudioTest.arm()
            fixture()
            await("The existing WhatsApp detection must start the armed test") { WhatsAppAudioTest.state.value.running && audio.mode == AudioManager.MODE_IN_COMMUNICATION }
            val routeDevice = audio.communicationDevice?.id
            shell("input keyevent KEYCODE_HOME")
            val until = System.currentTimeMillis() + 100_000
            while (WhatsAppAudioTest.state.value.running && System.currentTimeMillis() < until) {
                assertFalse("No competing normal recorder", RecordingService.isRecording.value)
                assertEquals("Capture must not change communication mode", AudioManager.MODE_IN_COMMUNICATION, audio.mode)
                assertEquals("Capture must not change the call route", routeDevice, audio.communicationDevice?.id)
                Thread.sleep(150)
            }
            assertFalse("Matrix must finish", WhatsAppAudioTest.state.value.running)
            assertNotNull("Completion keeps the call reserved until hangup", WhatsAppAudioTest.state.value.callApp)
            assertFalse("CallScribe must not open UI", shell("dumpsys activity activities").lineSequence()
                .filter { it.contains("topResumedActivity") }.any { it.contains(context.packageName) })
            assertEquals("The matrix must not choose defaults", oldSetup, settings.whatsAppAudioSetup)
            assertTrue("Existing speaker preference is preserved", settings.autoSpeaker)
            val run = checkNotNull(WhatsAppAudioTest.state.value.run)
            assertTrue(run.complete)
            assertEquals(WhatsAppAudioMatrix.setups(run.samples.size == 10, 2), run.samples.map { it.setup })
            assertTrue("Some emulator sources must produce valid AAC", run.samples.any { it.outcome == MatrixOutcome.RECORDED })
            val report = context.contentResolver.openInputStream(Uri.parse(run.reportUri))!!.bufferedReader().use { it.readText() }
            run.samples.forEach { sample ->
                assertNotNull("Every start must be reported", sample.startSucceeded)
                assertTrue(report.contains(sample.fileName))
                if (sample.uri != null) {
                    val extractor = MediaExtractor()
                    try {
                        extractor.setDataSource(context, Uri.parse(sample.uri), null)
                        val format = extractor.getTrackFormat(0)
                        assertEquals("audio/mp4a-latm", format.getString(MediaFormat.KEY_MIME))
                        assertEquals(48_000, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
                        assertEquals(1, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                        assertTrue("Six-second captured segment", sample.durationMs in 5_800..6_300)
                    } finally { extractor.release() }
                }
            }
            assertFalse("Both vendor hints must be restored", hintMarker.exists())
            shell("am startservice -n com.callscribe.voiptest/.CallService -a stop")
            await("Hangup must release the test call") { WhatsAppAudioTest.state.value.callApp == null }
            assertEquals(run.timestamp, WhatsAppAudioTestStore(context).load()?.timestamp)

            reviewAndChoose(run, settings)

            settings.autoSpeaker = false
            fixture()
            await("Normal Accessibility recording must use the saved hints") {
                RecordingService.activeCall.value != null && hintMarker.exists()
            }
            shell("am startservice -n com.callscribe.voiptest/.CallService -a stop")
            await("Normal recorder must finish and restore hints") { !RecordingService.serviceActive && !hintMarker.exists() }

            // A second call is stopped while hints are ON, exercising real service-death cleanup.
            WhatsAppAudioTest.options(1, false)
            WhatsAppAudioTest.arm()
            fixture()
            await("Hints-on segment must start", 30_000) { hintMarker.exists() }
            assertTrue(context.stopService(Intent(context, WhatsAppAudioTestService::class.java)))
            await("Service death must finalize and stop the test") { !WhatsAppAudioTest.state.value.running }
            assertFalse("Service death must restore hints", hintMarker.exists())
            assertTrue("Interrupted segment must be reported", WhatsAppAudioTest.state.value.run!!.samples.any {
                it.outcome == MatrixOutcome.PARTIAL || it.error == "CAPTURE_FAILED" })
        } finally {
            WhatsAppAudioTest.cancel(context)
            shell("am startservice -n com.callscribe.voiptest/.CallService -a stop")
            settings.selectedApps = oldApps; settings.rules = oldRules; settings.autoSpeaker = oldSpeaker
            settings.whatsAppAudioSetup = oldSetup
            val prefs = SecureStorage.preferences(context, "settings")
            val restore = prefs.edit()
            listOf("normalSource.WHATSAPP", "preferredSource.WHATSAPP").forEach { key ->
                val value = oldProfiles[key]
                if (value is Int) restore.putInt(key, value) else restore.remove(key)
            }
            if (oldLanguage.isBlank()) restore.remove("uiLanguage") else restore.putString("uiLanguage", oldLanguage)
            restore.commit()
            settings.onboardingComplete = oldComplete
            settings.selfAdbEnabled = oldSelfAdb; settings.shizukuEnabled = oldShizuku
            settings.desktopAddress = oldAddress
            if (oldServices.isBlank()) shell("settings delete secure enabled_accessibility_services")
            else shell("settings put secure enabled_accessibility_services $oldServices")
            shell("settings put secure accessibility_enabled ${oldEnabled.toIntOrNull() ?: 0}")
        }
    }
}
