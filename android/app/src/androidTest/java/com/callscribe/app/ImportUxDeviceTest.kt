package com.callscribe.app

import android.content.Context
import android.media.MediaScannerConnection
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiScrollable
import androidx.test.uiautomator.UiSelector
import androidx.test.uiautomator.Until
import com.callscribe.app.core.CallApp
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.importing.BuiltInRecorderImport
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Emulator-only regression flow. Run with scripts/verify_v014_import_ux.py. */
@RunWith(AndroidJUnit4::class)
class ImportUxDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val device = UiDevice.getInstance(instrumentation)
    private val folder = "/sdcard/Recordings/Record/Call/"
    private val prefix get() = checkNotNull(InstrumentationRegistry.getArguments().getString("fixturePrefix"))

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun await(message: String, predicate: () -> Boolean) {
        val until = System.currentTimeMillis() + 20_000
        while (!predicate() && System.currentTimeMillis() < until) Thread.sleep(100)
        assertTrue(message, predicate())
    }

    private fun launch() {
        shell("am start -W -n ${context.packageName}/${MainActivity::class.java.name} -f 0x10008000")
        assertTrue(device.wait(Until.hasObject(By.pkg(context.packageName)), 10_000))
        device.waitForIdle()
    }

    private fun show(text: String) {
        if (!device.hasObject(By.text(text))) UiScrollable(UiSelector().scrollable(true)).scrollIntoView(UiSelector().text(text))
        if (!device.wait(Until.hasObject(By.text(text)), 10_000)) {
            screenshot("failure")
            fail("Expected visible control: $text")
        }
    }

    private fun screenshot(name: String) {
        device.waitForIdle()
        // Accessibility can publish a new screen before its first frame reaches the compositor.
        android.os.SystemClock.sleep(300)
        assertTrue(device.takeScreenshot(File(context.getExternalFilesDir(null), "v014-import-ux-$name.png")))
        device.dumpWindowHierarchy(File(context.getExternalFilesDir(null), "v014-import-ux-$name.xml"))
    }

    private fun publish(name: String) {
        val done = CountDownLatch(1)
        MediaScannerConnection.scanFile(context, arrayOf(folder + name), arrayOf("audio/mp4")) { _, result ->
            assertNotNull(result); done.countDown()
        }
        assertTrue(done.await(15, TimeUnit.SECONDS))
    }

    @Test fun skippedSetupShowsPermissionFixAndGrantImportsTheLastDayImmediately() {
        assertEquals("1", shell("getprop ro.kernel.qemu"))
        assertFalse("Script must revoke only the emulator debug app's audio permission first", BuiltInRecorderImport.hasPermission(context))
        val settings = AppSettings(context)
        val oldEnabledAt = settings.builtInImportEnabledAt
        val oldComplete = settings.onboardingComplete
        val oldStep = settings.setupStep
        val oldLanguage = settings.uiLanguage
        val oldApps = settings.selectedApps
        val prefs = SecureStorage.preferences(context, "settings")
        val permissionKey = "permissionRequested.${BuiltInRecorderImport.permission()}"
        val oldRequested = prefs.getBoolean(permissionKey, false)
        val oldRecorderSetting = shell("settings get global call_record_state_global")
        try {
            settings.builtInImportEnabledAt = 0
            settings.onboardingComplete = false
            settings.setupStep = 2
            settings.uiLanguage = "en"
            settings.selectedApps = setOf(CallApp.PHONE)
            prefs.edit().putBoolean(permissionKey, false).commit()
            shell("settings put global call_record_state_global 1")
            publish("$prefix-recent.m4a")
            launch()
            show("Permissions, your choice")
            show("MUSIC & AUDIO")
            screenshot("permissions")
            device.findObject(By.text("Later")).click()
            show("Keep CallScribe running")
            device.findObject(By.text("Later")).click()
            show("WhatsApp recording (optional)")
            device.findObject(By.text("Later")).click()
            show("You’re ready")
            device.findObject(By.text("Go to Home")).click()
            assertTrue(device.wait(Until.hasObject(By.text(context.getString(R.string.auto_record_audio_permission))), 10_000))
            screenshot("permission-warning")
            device.findObject(By.text("Fix")).click()
            assertTrue("Fix must directly open the audio permission prompt", device.wait(Until.hasObject(By.text("Allow")), 10_000))
            device.findObject(By.text("Allow")).click()
            val store = RecordingStore(context)
            await("Permission grant must import the recent fixture immediately") {
                store.all().any { it.importedFileName == "$prefix-recent.m4a" }
            }
            assertTrue(settings.builtInImportEnabledAt > 0)
            val recording = store.all().single { it.importedFileName == "$prefix-recent.m4a" }
            assertTrue(recording.filePath.endsWith(".enc"))
            val original = File(folder + "$prefix-recent.m4a")
            fun digest(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).toList()
            val exported = store.exportAudio(recording)
            try { assertEquals(digest(original), digest(exported)) } finally { exported.delete() }
            assertTrue(device.wait(Until.hasObject(By.text("Auto-record: ON")), 10_000))
            screenshot("grant-imported")
        } finally {
            settings.builtInImportEnabledAt = oldEnabledAt
            settings.onboardingComplete = oldComplete
            settings.setupStep = oldStep
            if (oldLanguage.isNotEmpty()) settings.uiLanguage = oldLanguage
            settings.selectedApps = oldApps
            prefs.edit().putBoolean(permissionKey, oldRequested).commit()
            shell(if (oldRecorderSetting == "null") "settings delete global call_record_state_global"
                else "settings put global call_record_state_global $oldRecorderSetting")
        }
    }

    @Test fun coldOpenImportsAPublishedRecordingWithoutWaitingForThePeriodicWorker() {
        assertEquals("1", shell("getprop ro.kernel.qemu"))
        val settings = AppSettings(context)
        val oldEnabledAt = settings.builtInImportEnabledAt
        val oldApps = settings.selectedApps
        try {
            if (oldEnabledAt == 0L) settings.builtInImportEnabledAt = System.currentTimeMillis()
            settings.selectedApps = setOf(CallApp.PHONE)
            launch()
            await("A cold app open must import published audio immediately") {
                RecordingStore(context).all().any { it.importedFileName == "$prefix-open.m4a" }
            }
            assertEquals(1, RecordingStore(context).all().count { it.importedFileName == "$prefix-open.m4a" })
            screenshot("cold-open")
        } finally {
            settings.builtInImportEnabledAt = oldEnabledAt
            settings.selectedApps = oldApps
        }
    }
}
