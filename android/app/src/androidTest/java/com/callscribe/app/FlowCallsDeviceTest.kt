package com.callscribe.app

import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioRouteChange
import com.callscribe.app.core.CallType
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.ThemeMode
import com.callscribe.app.notifications.AppNotifications
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Explicit emulator guard; preserve pre-existing settings and recordings. */
@RunWith(AndroidJUnit4::class)
class FlowCallsDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val device = UiDevice.getInstance(instrumentation)
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun find(predicate: (android.view.accessibility.AccessibilityNodeInfo) -> Boolean): android.view.accessibility.AccessibilityNodeInfo? {
        if (android.os.Build.VERSION.SDK_INT >= 33) automation.clearCache()
        fun search(node: android.view.accessibility.AccessibilityNodeInfo): android.view.accessibility.AccessibilityNodeInfo? {
            if (node.isVisibleToUser && predicate(node)) return node
            for (index in 0 until node.childCount) node.getChild(index)?.let { child -> search(child)?.let { return it } }
            return null
        }
        return automation.rootInActiveWindow?.let(::search)
    }
    private fun show(text: String): android.view.accessibility.AccessibilityNodeInfo {
        repeat(10) {
            android.os.SystemClock.sleep(200)
            find { it.text?.toString() == text || it.contentDescription?.toString() == text }?.let { return it }
            device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4,
                device.displayWidth / 2, device.displayHeight / 3, 12)
        }
        error("Visible control: $text")
    }
    private fun tap(text: String) {
        val bounds = android.graphics.Rect().also(show(text)::getBoundsInScreen)
        shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
        android.os.SystemClock.sleep(400)
    }
    private fun capture(name: String) {
        device.waitForIdle()
        if (android.os.Build.VERSION.SDK_INT >= 33) automation.clearCache()
        assertTrue(device.takeScreenshot(File(context.getExternalFilesDir(null), "v2-flow-$name.png")))
        device.dumpWindowHierarchy(File(context.getExternalFilesDir(null), "v2-flow-$name.xml"))
    }
    private fun launch() {
        device.pressHome()
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        device.waitForIdle()
    }

    @Test fun pagerLanguageOptionalPermissionsCallsSearchAndNotificationDestinations() {
        assertEquals("Emulator only", "1", shell("getprop ro.kernel.qemu"))
        assertTrue(context.packageName.endsWith(".dev"))
        val settings = AppSettings(context)
        val oldLanguage = settings.uiLanguage
        val oldTheme = settings.themeMode
        val oldStep = settings.setupStep
        val oldComplete = settings.onboardingComplete
        val oldAnimator = shell("settings get global animator_duration_scale")
        val oldTransition = shell("settings get global transition_animation_scale")
        val oldFont = shell("settings get system font_scale")
        val store = RecordingStore(context)
        val now = System.currentTimeMillis()
        val prefix = "flow-${java.util.UUID.randomUUID()}"
        val phone = Recording("$prefix-phone", File(context.noBackupFilesDir, "recordings/$prefix-phone.m4a.enc").absolutePath, now - 3_600_000, durationMs = 192_000, callApp = "PHONE", callerName = "Flow SIM Contact",
            callerNumber = "+919876543210", audioDeleted = true,
            routeTimeline = listOf(AudioRouteChange(0, AudioRoute.EARPIECE), AudioRouteChange(20_000, AudioRoute.BLUETOOTH, "boAt Airdopes 141")))
        val voip = Recording("$prefix-voip", File(context.noBackupFilesDir, "recordings/$prefix-voip.m4a.enc").absolutePath, now - 60_000, durationMs = 360_000, callType = CallType.WHATSAPP,
            callApp = "WHATSAPP_BUSINESS", callerName = "Flow Business Contact", callerNumber = "+919876543211", audioDeleted = true)
        try {
            shell("settings put global animator_duration_scale 0")
            shell("settings put global transition_animation_scale 0")
            settings.onboardingComplete = false
            settings.setupStep = 0
            settings.themeMode = ThemeMode.LIGHT
            instrumentation.runOnMainSync { settings.uiLanguage = "en" }
            launch()
            show("Choose your language")
            tap("हिन्दी")
            show("अपनी भाषा चुनें")
            val hindi = show("हिन्दी")
            assertTrue(hindi.isChecked || hindi.parent?.isChecked == true)
            capture("language-hindi")
            tap("English")
            show("Choose your language")
            capture("language-light")
            tap("Continue")
            show("Welcome to CallScribe")
            capture("welcome-light")
            tap("Continue")
            show("Permissions, your choice")
            capture("permissions-light")
            tap("Later")
            show("Keep CallScribe running")
            capture("background-light")
            tap("Later")
            show("WhatsApp recording (optional)")
            show("Step 2")
            capture("accessibility-light")
            tap("Later")
            show("You’re ready")
            tap("Go to Home")
            assertTrue(settings.onboardingComplete)
            store.save(phone)
            store.save(voip)
            tap("Calls")
            show("Phone calls")
            show("Flow SIM Contact")
            assertNull(find { it.text?.toString() == "Flow Business Contact" })
            capture("calls-phone-light")
            val search = find { it.isEditable }
            assertNotNull(search)
            search!!.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT,
                android.os.Bundle().apply { putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "9876543210") })
            device.waitForIdle()
            show("Flow SIM Contact")
            capture("calls-search-light")
            tap("WhatsApp")
            show("Flow Business Contact")
            assertNull(find { it.text?.toString() == "Flow SIM Contact" })
            capture("calls-whatsapp-light")
            tap("Phone calls")
            show("Flow SIM Contact")
            tap("Flow SIM Contact")
            show("Audio device: Earpiece → Bluetooth: boAt Airdopes 141")
            capture("detail-light")
            tap("Delete call")
            show("Delete this call?")
            capture("delete-confirm-light")
            tap("Cancel")
            assertTrue(store.all().any { it.id == phone.id })
            // Exercise the exact immutable PendingIntents used by posted notifications.
            instrumentation.runOnMainSync { AppNotifications.destination(context, AppNotifications.DEST_UPDATE).send() }
            show("Check now")
            capture("updates-light")
            instrumentation.runOnMainSync { AppNotifications.destination(context, AppNotifications.DEST_NEWS, "welcome").send() }
            show("News from Electron")
            capture("news-light")
            instrumentation.runOnMainSync { AppNotifications.destination(context, AppNotifications.DEST_DETAIL, phone.id).send() }
            show("Audio device: Earpiece → Bluetooth: boAt Airdopes 141")
            settings.themeMode = ThemeMode.DARK
            device.waitForIdle()
            capture("detail-dark")
            repeat(4) { device.pressBack(); device.waitForIdle() }
            tap("Calls")
            capture("calls-dark")
            tap("Settings")
            show("Recording")
            // Bring the expandable row clear of the fixed tab bar before tapping.
            device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4,
                device.displayWidth / 2, device.displayHeight / 3, 20)
            device.waitForIdle()
            tap("Recording")
            tap("Open setup wizard")
            show("Choose your language")
            capture("reopened-dark")
            shell("settings put system font_scale 2.0")
            device.setOrientationLeft()
            show("Continue")
            capture("landscape-large-text-dark")
            tap("Continue")
            show("Welcome to CallScribe")
            device.setOrientationNatural()
            show("Continue")
            capture("portrait-large-text-dark")
        } catch (failure: Throwable) { capture("failure"); throw failure }
        finally {
            // Only fixtures created by this test are removed; user recordings are untouched.
            store.all().filter { it.id.startsWith(prefix) }.forEach(store::delete)
            settings.onboardingComplete = oldComplete
            settings.setupStep = oldStep
            settings.themeMode = oldTheme
            instrumentation.runOnMainSync { settings.uiLanguage = oldLanguage }
            shell("settings put global animator_duration_scale $oldAnimator")
            shell("settings put global transition_animation_scale $oldTransition")
            shell("settings put system font_scale $oldFont")
            device.setOrientationNatural()
            device.unfreezeRotation()
        }
    }
}
