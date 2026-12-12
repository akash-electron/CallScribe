package com.callscribe.app

import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.ThemeMode
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Capture fixtures only, reachable through the test APK; never clears existing app data. */
@RunWith(AndroidJUnit4::class)
class IntroMotionDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val device = UiDevice.getInstance(instrumentation)
    private val snapshot get() = File(context.cacheDir, "ui5-capture-settings.json")
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }
    private fun guard() {
        assertEquals("Emulator only", "1", shell("getprop ro.kernel.qemu"))
        assertTrue(context.packageName.endsWith(".dev"))
    }

    @Test fun prepareCapture() {
        guard()
        val settings = AppSettings(context)
        if (!snapshot.exists()) snapshot.writeText(JSONObject().put("theme", settings.themeMode.name)
            .put("language", settings.uiLanguage).put("onboarding", settings.onboardingComplete)
            .put("introSeen", settings.introSeen).put("fixture", "ui5-${java.util.UUID.randomUUID()}").toString())
        val args = InstrumentationRegistry.getArguments()
        settings.themeMode = ThemeMode.valueOf(args.getString("theme", "LIGHT"))
        settings.introSeen = args.getString("first", "false") != "true"
        settings.onboardingComplete = true
        instrumentation.runOnMainSync { settings.uiLanguage = "en" }
        val id = JSONObject(snapshot.readText()).getString("fixture")
        val store = RecordingStore(context)
        if (store.all().none { it.id == id }) store.save(Recording(id,
            File(context.noBackupFilesDir, "recordings/$id.m4a.enc").absolutePath, System.currentTimeMillis(),
            durationMs = 90_000, callApp = "PHONE", callerName = "Intro motion QA", audioDeleted = true))
    }

    private fun tap(label: String) {
        assertTrue("Visible: $label", device.wait(Until.hasObject(By.text(label)), 5_000))
        device.findObject(By.text(label)).click()
        SystemClock.sleep(350)
    }

    @Test fun navigateCapture() {
        guard()
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertTrue(device.wait(Until.hasObject(By.text("Start recording")), 7_000))
        tap("Calls")
        tap("Intro motion QA")
        assertTrue(device.wait(Until.hasObject(By.text("Recording details")), 5_000))
        device.pressBack()
        SystemClock.sleep(350)
        tap("Settings")
        tap("About")
        assertTrue(device.wait(Until.hasObject(By.text(context.getString(R.string.about_credit))), 5_000))
        SystemClock.sleep(500)
    }

    @Test fun restoreCapture() {
        guard()
        if (!snapshot.exists()) return
        val old = JSONObject(snapshot.readText())
        val settings = AppSettings(context)
        settings.themeMode = ThemeMode.valueOf(old.getString("theme"))
        settings.onboardingComplete = old.getBoolean("onboarding")
        settings.introSeen = old.getBoolean("introSeen")
        instrumentation.runOnMainSync { settings.uiLanguage = old.getString("language") }
        RecordingStore(context).apply { all().filter { it.id == old.getString("fixture") }.forEach(::delete) }
        assertTrue(snapshot.delete())
    }
}
