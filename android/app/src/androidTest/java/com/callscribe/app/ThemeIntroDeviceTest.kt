package com.callscribe.app

import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.WindowInsetsController
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiScrollable
import androidx.test.uiautomator.UiSelector
import androidx.test.uiautomator.Until
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.ThemeMode
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Real Settings radio controls, configuration changes and back navigation; emulator only. */
@RunWith(AndroidJUnit4::class)
class ThemeIntroDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val device = UiDevice.getInstance(instrumentation)
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun tap(text: String) {
        if (!device.wait(Until.hasObject(By.text(text)), 1_000))
            UiScrollable(UiSelector().scrollable(true)).scrollTextIntoView(text)
        assertTrue("Visible control: $text", device.wait(Until.hasObject(By.text(text)), 5_000))
        device.findObject(By.text(text)).click()
        device.waitForIdle()
    }

    private fun bars(dark: Boolean) {
        // Configuration recreation and Compose recomposition finish asynchronously
        // after UiAutomator reports idle. Wait for the actual rendered background.
        val deadline = SystemClock.uptimeMillis() + 5_000
        var red = -1
        do {
            val screenshot = automation.takeScreenshot()
            assertNotNull(screenshot)
            red = android.graphics.Color.red(screenshot.getPixel(4, screenshot.height / 2))
            screenshot.recycle()
            if (if (dark) red < 90 else red > 220) break
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < deadline)
        assertTrue("Background must match ${if (dark) "dark" else "light"}: $red", if (dark) red < 90 else red > 220)
        instrumentation.runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().single()
            val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            assertEquals(if (dark) 0 else mask, activity.window.insetsController!!.systemBarsAppearance and mask)
        }
    }

    private fun capture(name: String) {
        device.waitForIdle()
        assertTrue(device.takeScreenshot(File(context.getExternalFilesDir(null), name)))
    }

    @Test fun appearancePersistsFollowsTheSystemAndSurvivesBackNavigation() {
        assertEquals("Emulator only", "1", shell("getprop ro.kernel.qemu"))
        assertTrue(context.packageName.endsWith(".dev"))
        val settings = AppSettings(context)
        val oldLanguage = settings.uiLanguage
        val oldTheme = settings.themeMode
        val oldComplete = settings.onboardingComplete
        val oldNight = shell("cmd uimode night").substringAfter(":").trim()
        try {
            settings.uiLanguage = "en"
            settings.onboardingComplete = true
            settings.themeMode = ThemeMode.SYSTEM
            shell("cmd uimode night no")
            device.pressHome()
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            assertTrue(device.wait(Until.hasObject(By.text("Settings")), 8_000))
            (device.findObject(By.desc("Settings")) ?: device.findObject(By.text("Settings"))).click()
            device.waitForIdle()
            tap("Appearance")
            tap("Light")
            assertEquals(ThemeMode.LIGHT, AppSettings(context).themeMode)
            bars(false)
            capture("v2-theme-light.png")
            shell("cmd uimode night yes")
            device.waitForIdle()
            bars(false)
            tap("Dark")
            assertEquals(ThemeMode.DARK, AppSettings(context).themeMode)
            bars(true)
            capture("v2-theme-dark.png")
            tap("System")
            assertEquals(ThemeMode.SYSTEM, AppSettings(context).themeMode)
            shell("cmd uimode night no")
            device.waitForIdle()
            bars(false)
            shell("cmd uimode night yes")
            device.waitForIdle()
            bars(true)
            device.findObject(By.desc("Back")).click()
            device.waitForIdle()
            tap("Calls")
            device.pressBack()
            device.waitForIdle()
            assertTrue(device.hasObject(By.text("Start recording")))
            assertFalse(device.hasObject(By.text("Tap anywhere to skip")))
        } finally {
            settings.uiLanguage = oldLanguage
            settings.themeMode = oldTheme
            settings.onboardingComplete = oldComplete
            shell("cmd uimode night $oldNight")
        }
    }
}
