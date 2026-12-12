package com.callscribe.app

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.ThemeMode
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Real emulator navigation and captures. Restores app preferences and system display settings. */
@RunWith(AndroidJUnit4::class)
class SettingsDrawerDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val device = UiDevice.getInstance(instrumentation)
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun find(label: String): android.view.accessibility.AccessibilityNodeInfo? {
        if (android.os.Build.VERSION.SDK_INT >= 33) automation.clearCache()
        fun visit(node: android.view.accessibility.AccessibilityNodeInfo): android.view.accessibility.AccessibilityNodeInfo? {
            val rect = Rect().also(node::getBoundsInScreen)
            if (node.isVisibleToUser && rect.width() > 0 && rect.height() > 12 &&
                (node.text?.toString() == label || node.contentDescription?.toString() == label)) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it)?.let { found -> return found } }
            return null
        }
        return automation.rootInActiveWindow?.let(::visit)
    }

    private fun show(label: String): android.view.accessibility.AccessibilityNodeInfo {
        repeat(12) {
            SystemClock.sleep(120)
            find(label)?.let { return it }
            device.swipe(device.displayWidth * 2 / 3, device.displayHeight * 3 / 4,
                device.displayWidth * 2 / 3, device.displayHeight / 3, 12)
        }
        error("Visible label: $label")
    }

    private fun tap(label: String) {
        var rect = Rect().also(show(label)::getBoundsInScreen)
        val fixed = setOf("Settings", "Home", "Calls", "Back", "Open profile and menu",
            context.getString(R.string.settings), context.getString(R.string.back), context.getString(R.string.drawer_open))
        if (label !in fixed && rect.bottom > device.displayHeight * 0.85) {
            device.swipe(device.displayWidth * 2 / 3, device.displayHeight * 3 / 4,
                device.displayWidth * 2 / 3, device.displayHeight / 3, 12)
            SystemClock.sleep(200)
            rect = Rect().also(show(label)::getBoundsInScreen)
        }
        device.waitForIdle()
        SystemClock.sleep(300)
        rect = Rect().also((find(label) ?: show(label))::getBoundsInScreen)
        shell("input tap ${rect.centerX()} ${rect.centerY()}")
        SystemClock.sleep(350)
    }

    private fun top() {
        repeat(6) { device.swipe(device.displayWidth * 2 / 3, device.displayHeight / 3,
            device.displayWidth * 2 / 3, device.displayHeight * 3 / 4, 10) }
        device.waitForIdle()
    }

    private fun capture(name: String) {
        device.waitForIdle()
        SystemClock.sleep(200)
        val directory = context.getExternalFilesDir(null)
        assertTrue(device.takeScreenshot(File(directory, "v2c-$name.png")))
        device.dumpWindowHierarchy(File(directory, "v2c-$name.xml"))
    }

    private fun launch() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        SystemClock.sleep(3_000)
    }

    @Test fun settingsAndRightDrawerInBothThemesAndHindiLargeText() {
        assertEquals("Emulator only", "1", shell("getprop ro.kernel.qemu"))
        assertTrue("Debug app only", context.packageName.endsWith(".dev"))
        val settings = AppSettings(context)
        val oldTheme = settings.themeMode
        val oldLanguage = settings.uiLanguage
        val oldComplete = settings.onboardingComplete
        val oldStep = settings.setupStep
        val oldFont = shell("settings get system font_scale")
        val globals = listOf("animator_duration_scale", "transition_animation_scale")
            .associateWith { shell("settings get global $it") }
        val oldDensity = shell("wm density").lineSequence().last().substringAfter(": ").toInt()
        try {
            settings.onboardingComplete = true
            shell("settings put system font_scale 1.0")
            device.setOrientationNatural()
            instrumentation.runOnMainSync { settings.uiLanguage = "en" }
            // Keep real motion for both normal theme captures.
            shell("settings put global animator_duration_scale 1")
            shell("settings put global transition_animation_scale 1")
            for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                settings.themeMode = mode
                launch()
                tap("Settings")
                val theme = mode.name.lowercase()
                show("Appearance")
                capture("settings-root-$theme")
                tap("Appearance")
                show("System"); show("Light"); show("Dark")
                capture("appearance-$theme")
                tap("Back")
                tap("Phone calls")
                show(context.getString(R.string.builtin_title).uppercase())
                capture("phone-calls-$theme")
                tap("Back")
                tap("WhatsApp recording")
                show("ACCESSIBILITY STATUS")
                capture("whatsapp-$theme")
                show(context.getString(R.string.payment_remind))
                capture("whatsapp-payments-$theme")
                show(context.getString(R.string.smart_enhance))
                tap("Back")
                tap("Notifications")
                show(context.getString(R.string.channel_recording))
                capture("notifications-$theme")
                show(context.getString(R.string.news_title))
                tap("Back")
                tap("Updates")
                show("Check now")
                top(); capture("updates-$theme")
                tap("Back")
                tap("Privacy")
                show(context.getString(R.string.retention_days))
                capture("privacy-$theme")
                tap("Back")
                tap(context.getString(R.string.settings_summary_sync))
                show(context.getString(R.string.desktop_address))
                capture("summary-$theme")
                tap("Back")
                tap("Open profile and menu")
                show("Follow")
                capture("drawer-$theme")
                tap("Appearance")
                show("System")
                assertNull("Route closes drawer", find("Close menu"))
                tap("Back")
                show("Follow")
                assertNotNull("Back restores the drawer origin", find("Close menu"))
                device.pressBack()
                SystemClock.sleep(400)
                assertNull("Second Back dismisses the restored drawer", find("Close menu"))
                // Verify right-edge swipe and Back dismissal independently of the button.
                device.swipe(device.displayWidth - 30, device.displayHeight / 2,
                    device.displayWidth / 2, device.displayHeight / 2, 20)
                show("Follow")
                device.pressBack()
                SystemClock.sleep(400)
                assertNull("Back dismisses drawer", find("Close menu"))
                tap("Open profile and menu")
                device.click(8, device.displayHeight / 2)
                SystemClock.sleep(400)
                assertNull("Scrim dismisses drawer", find("Close menu"))
            }
            // 375dp width, maximum standard Android font scale, Hindi and reduced motion.
            shell("wm density ${(device.displayWidth * 160f / 375).toInt()}")
            shell("settings put system font_scale 2.0")
            shell("settings put global animator_duration_scale 0")
            shell("settings put global transition_animation_scale 0")
            instrumentation.runOnMainSync { settings.uiLanguage = "hi" }
            launch()
            tap(context.getString(R.string.settings))
            capture("settings-hindi-large-text")
            tap(context.getString(R.string.appearance))
            show(context.getString(R.string.theme_system))
            tap(context.getString(R.string.back))
            tap(context.getString(R.string.ui_language))
            show("English"); show("हिन्दी")
            tap(context.getString(R.string.back))
            tap(context.getString(R.string.whatsapp_recording))
            show(context.getString(R.string.payment_apps).uppercase())
            top(); capture("whatsapp-hindi-large-text")
            tap(context.getString(R.string.back))
            tap(context.getString(R.string.drawer_open))
            show(context.getString(R.string.drawer_follow))
            capture("drawer-hindi-large-text")
            tap(context.getString(R.string.settings_privacy))
            show(context.getString(R.string.retention_days))
            assertNull("Hindi route closes drawer", find(context.getString(R.string.drawer_close)))
            device.setOrientationLeft()
            SystemClock.sleep(800)
            capture("privacy-hindi-large-landscape")
            tap(context.getString(R.string.drawer_open))
            show(context.getString(R.string.news_title))
            capture("drawer-hindi-large-landscape")
            tap(context.getString(R.string.news_title))
            show(context.getString(R.string.news_privacy))
        } catch (failure: Throwable) { capture("failure"); throw failure }
        finally {
            settings.themeMode = oldTheme
            settings.onboardingComplete = oldComplete
            settings.setupStep = oldStep
            instrumentation.runOnMainSync { settings.uiLanguage = oldLanguage }
            globals.forEach { (key, value) -> shell("settings put global $key $value") }
            shell("settings put system font_scale $oldFont")
            shell("wm density $oldDensity")
            device.setOrientationNatural()
            device.unfreezeRotation()
        }
    }
}
