package com.callscribe.app

import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.callscribe.app.core.CallType
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.importing.BuiltInRecorderImport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Run only on emulator-5554. scripts/verify_v014_import.py pushes the generated fixtures. */
@RunWith(AndroidJUnit4::class)
class BuiltInImportDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val device = UiDevice.getInstance(instrumentation)
    private val folder = "/sdcard/Recordings/Record/Call/"
    private val testName = "Test Contact 2026-12-11 15-00-00.m4a"

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun await(message: String, predicate: () -> Boolean) {
        val until = System.currentTimeMillis() + 20_000
        while (!predicate() && System.currentTimeMillis() < until) Thread.sleep(100)
        assertTrue(message, predicate())
    }

    private fun scan(path: String) {
        val done = CountDownLatch(1)
        MediaScannerConnection.scanFile(context, arrayOf(path), arrayOf("audio/mp4")) { _, _ -> done.countDown() }
        assertTrue("MediaScanner must publish the fixture", done.await(15, TimeUnit.SECONDS))
    }

    private fun launch() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        device.waitForIdle()
    }

    private fun screenshot(name: String) {
        assertTrue(device.takeScreenshot(File(context.getExternalFilesDir(null), "v014-import-$name.png")))
    }

    @Test fun prepareImport() {
        shell("pm grant ${context.packageName} android.permission.READ_MEDIA_AUDIO")
        shell("pm grant ${context.packageName} android.permission.RECORD_AUDIO")
        shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        val settings = AppSettings(context)
        assertEquals("Use a fresh emulator debug installation for cutoff verification", 0L, settings.builtInImportEnabledAt)
        settings.uiLanguage = "en"
        settings.onboardingComplete = true
        scan(folder + "Older Contact 2026-12-10 15-00-00.m4a")
        runBlocking { BuiltInRecorderImport.enable(context) }
        assertEquals(1, BuiltInRecorderImport.state.value.olderCount)
        assertTrue(RecordingStore(context).all().none { it.callerLabel == "Older Contact" })
        launch()
        assertTrue(device.wait(Until.hasObject(By.text("Auto-record: ON")), 10_000))
        screenshot("home-on")
        device.findObject(By.desc("Settings")).click()
        assertTrue(device.wait(Until.hasObject(By.text("Import older recordings (1)")), 10_000))
        screenshot("older-offered")
    }

    @Test fun verifyAutomaticImport() {
        val store = RecordingStore(context)
        val original = File(folder + testName)
        fun digest(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).toList()
        val before = digest(original)
        scan(original.absolutePath)
        // Do not call scan/enable on the importer: the live ContentObserver must do the work.
        await("New OEM audio must import automatically") { store.all().any { it.callerLabel == "Test Contact" } }
        val recording = store.all().single { it.callerLabel == "Test Contact" }
        assertEquals(CallType.PHONE, recording.callType)
        assertEquals("PHONE", recording.callApp)
        assertEquals(BuiltInRecorderImport.BUILT_IN_SOURCE, recording.source)
        assertTrue(recording.durationMs in 2_900..3_200)
        assertTrue(recording.filePath.endsWith(".enc"))
        val exported = store.exportAudio(recording)
        try { assertEquals(before, digest(exported)) } finally { exported.delete() }
        assertEquals(before, digest(original))
        assertTrue(store.all().none { it.callerLabel == "Older Contact" })
        launch()
        assertTrue(device.wait(Until.hasObject(By.text("Auto-record: ON")), 10_000))
        device.findObject(By.text("Calls")).click()
        assertTrue(device.wait(Until.hasObject(By.text("Test Contact")), 10_000))
        screenshot("calls")
        // Repeat scans and app starts keep one encrypted Recording per source.
        runBlocking { assertTrue(BuiltInRecorderImport.scan(context)) }
        assertEquals(1, store.all().count { it.callerLabel == "Test Contact" })
        device.findObject(By.text("Settings")).click()
        assertTrue(device.wait(Until.hasObject(By.text("Import older recordings (1)")), 10_000))
        device.findObject(By.text("Import older recordings (1)")).click()
        await("Explicit older import must finish through WorkManager") { store.all().any { it.callerLabel == "Older Contact" } }
        assertTrue(File(folder + "Older Contact 2026-12-10 15-00-00.m4a").isFile)
        runBlocking { BuiltInRecorderImport.scan(context) }
        assertEquals(0, BuiltInRecorderImport.state.value.olderCount)
    }

    @Test fun verifyPersistedImportAndUiStates() {
        val settings = AppSettings(context)
        val oldApps = settings.selectedApps
        val oldLanguage = settings.uiLanguage
        val oldTheme = settings.darkTheme
        try {
            assertTrue(settings.builtInImportEnabledAt > 0)
            val path = folder + "Staging Contact 2026-12-11 15-00-00.m4a"
            scan(path)
            await("Updated build must import through private staging") {
                RecordingStore(context).all().any { it.callerLabel == "Staging Contact" }
            }
            val beforeRepeat = RecordingStore(context).all().map { it.id }.toSet()
            runBlocking { assertTrue(BuiltInRecorderImport.scan(context)) }
            val calls = RecordingStore(context).all()
            assertEquals("Rescanning persisted MediaStore rows must not duplicate recordings", beforeRepeat, calls.map { it.id }.toSet())
            assertEquals(1, calls.count { it.callerLabel == "Test Contact" })
            assertEquals(1, calls.count { it.callerLabel == "Older Contact" })
            assertTrue(calls.any { it.callerLabel == "Staging Contact" })
            assertTrue(calls.filter { it.callerLabel in setOf("Test Contact", "Older Contact", "Staging Contact") }
                .all { it.filePath.endsWith(".enc") })
            assertTrue(File(context.noBackupFilesDir, "import-staging").listFiles().orEmpty().isEmpty())
            settings.uiLanguage = "en"
            settings.selectedApps = emptySet()
            assertEquals("An explicit empty app selection must survive encrypted preferences", emptySet<com.callscribe.app.core.CallApp>(), settings.selectedApps)
            launch()
            val offVisible = device.wait(Until.hasObject(By.text("Auto-record OFF")), 10_000)
            screenshot("home-off")
            device.dumpWindowHierarchy(File(context.getExternalFilesDir(null), "v014-import-home-off.xml"))
            assertTrue("OFF status must be visible on Home", offVisible)
            device.findObject(By.text("Fix")).click()
            assertTrue(device.wait(Until.hasObject(By.text("Phone calls (built-in recorder)")), 10_000))
            settings.selectedApps = setOf(com.callscribe.app.core.CallApp.PHONE)
            settings.darkTheme = false
            launch()
            assertTrue(device.wait(Until.hasObject(By.text("Auto-record: ON")), 10_000))
            screenshot("home-light")
            settings.uiLanguage = "hi"
            launch()
            assertTrue(device.wait(Until.hasObject(By.text("ऑटो-रिकॉर्ड: चालू")), 10_000))
            screenshot("home-hi")
            settings.uiLanguage = "en"
            settings.darkTheme = true
            launch()
            device.findObject(By.desc("Settings")).click()
            device.findObject(By.text("WhatsApp call recording (advanced)")).click()
            assertTrue(device.wait(Until.hasObject(By.text(context.getString(R.string.whatsapp_mic_honesty))), 10_000))
            screenshot("advanced")
        } finally {
            settings.selectedApps = oldApps
            if (oldLanguage.isNotEmpty()) settings.uiLanguage = oldLanguage
            settings.darkTheme = oldTheme
        }
    }
}
