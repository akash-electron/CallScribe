package com.callscribe.app

import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioRouteChange
import com.callscribe.app.core.CallType
import com.callscribe.app.core.ContactRule
import com.callscribe.app.core.RecordingRules
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStatus
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.ThemeMode
import com.callscribe.app.news.NewsItem
import com.callscribe.app.news.NewsStore
import com.callscribe.app.notifications.AppNotifications
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Real main-screen screenshots; emulator fixtures/settings are owned and restored by this test. */
@RunWith(AndroidJUnit4::class)
class FinalScreensDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val device = UiDevice.getInstance(instrumentation)
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun show(text: String): android.view.accessibility.AccessibilityNodeInfo {
        fun find(node: android.view.accessibility.AccessibilityNodeInfo): android.view.accessibility.AccessibilityNodeInfo? {
            val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
            if (node.isVisibleToUser && bounds.height() > 12 &&
                (node.text?.toString() == text || node.contentDescription?.toString() == text)) return node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { child -> find(child)?.let { return it } }
            }
            return null
        }
        repeat(12) {
            SystemClock.sleep(150)
            if (android.os.Build.VERSION.SDK_INT >= 33) automation.clearCache()
            automation.rootInActiveWindow?.let { root -> find(root)?.let { return it } }
            device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4,
                device.displayWidth / 2, device.displayHeight / 3, 15)
        }
        error("Visible control: $text")
    }

    private fun tap(text: String) {
        val bounds = android.graphics.Rect().also(show(text)::getBoundsInScreen)
        // Tap the current visible label itself. An ancestor can cover the whole
        // window after Compose replaces a footer, yielding the wrong coordinates.
        shell("input tap ${bounds.centerX()} ${bounds.centerY()}")
        SystemClock.sleep(400)
    }

    private fun top() {
        repeat(6) { device.swipe(device.displayWidth / 2, device.displayHeight / 3,
            device.displayWidth / 2, device.displayHeight * 3 / 4, 10) }
        device.waitForIdle()
    }

    private fun capture(name: String) {
        device.waitForIdle()
        SystemClock.sleep(250)
        assertTrue(device.takeScreenshot(File(context.getExternalFilesDir(null), "v2-final-$name.png")))
        if (android.os.Build.VERSION.SDK_INT >= 33) automation.clearCache()
        device.dumpWindowHierarchy(File(context.getExternalFilesDir(null), "v2-final-$name.xml"))
    }

    private fun launch() = context.startActivity(Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))

    private fun intro(theme: String) {
        // UiModeManager now recreates activities when the app appearance changes.
        // Finish that activity before resetting the process latch, so its queued
        // recreation cannot consume the intro intended for this explicit launch.
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().forEach { it.finish() }
        }
        instrumentation.waitForIdleSync()
        device.waitForIdle()
        // Reset only the process-local intro latch, from instrumentation. Production
        // has no screenshot flag, extra launch route or modified animation clock.
        instrumentation.runOnMainSync {
            Class.forName("com.callscribe.app.IntroSession").getDeclaredField("shown")
                .apply { isAccessible = true }.setBoolean(null, false)
        }
        AppSettings(context).introSeen = false
        shell("settings put global animator_duration_scale 1")
        shell("settings put global transition_animation_scale 1")
        val firstDraw = CountDownLatch(1)
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is MainActivity && stage == Stage.RESUMED) {
                activity.window.decorView.viewTreeObserver.addOnDrawListener { firstDraw.countDown() }
            }
        }
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        instrumentation.runOnMainSync { monitor.addLifecycleCallback(callback) }
        try {
            launch()
            assertTrue("Intro drew a frame", firstDraw.await(8, TimeUnit.SECONDS))
            SystemClock.sleep(1_500)
            // Sample the real rendered animation, choosing the completed ring/dot
            // before the fade. This tolerates emulator startup/rendering variance.
            var best: android.graphics.Bitmap? = null
            var bestScore = -1
            val deadline = SystemClock.uptimeMillis() + 3_000
            try {
                while (SystemClock.uptimeMillis() < deadline) {
                    val frame = automation.takeScreenshot() ?: continue
                    val unit = minOf(frame.width * 0.65f, 280 * context.resources.displayMetrics.density) / 512f
                    val cx = frame.width / 2f
                    val cy = frame.height / 2f - 4 * unit
                    fun red(x: Float, y: Float) = android.graphics.Color.red(frame.getPixel(x.toInt(), y.toInt()))
                    val background = red(cx + 230 * unit, cy)
                    val score = if (if (theme == "dark") background < 70 else background > 220)
                        kotlin.math.abs(red(cx + 191 * unit, cy) - background) +
                            kotlin.math.abs(red(cx + 30 * unit, cy - 64 * unit) - background) else -1
                    if (score > bestScore) { best?.recycle(); best = frame; bestScore = score }
                    else frame.recycle()
                    SystemClock.sleep(20)
                }
                assertTrue("Completed themed intro ring and E: score=$bestScore", bestScore > 300)
                File(context.getExternalFilesDir(null), "v2-final-intro-end-$theme.png").outputStream().use {
                    assertTrue(best!!.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally { best?.recycle() }
            device.waitForIdle()
        } finally {
            instrumentation.runOnMainSync { monitor.removeLifecycleCallback(callback) }
            shell("settings put global animator_duration_scale 0")
            shell("settings put global transition_animation_scale 0")
        }
    }

    @Test fun everyMainScreenInLightAndDark() {
        assertEquals("Emulator only", "1", shell("getprop ro.kernel.qemu"))
        assertTrue(context.packageName.endsWith(".dev"))
        val settings = AppSettings(context)
        val store = RecordingStore(context)
        val news = NewsStore(context)
        val oldTheme = settings.themeMode
        val oldLanguage = settings.uiLanguage
        val oldComplete = settings.onboardingComplete
        val oldStep = settings.setupStep
        val oldIntroSeen = settings.introSeen
        val oldRules = settings.rules
        val oldNews = news.items
        val oldSeen = news.seen
        val oldAttempt = news.lastAttempt
        val globals = listOf("animator_duration_scale", "transition_animation_scale")
            .associateWith { shell("settings get global $it") }
        val oldFont = shell("settings get system font_scale")
        val prefix = "final-${UUID.randomUUID()}"
        val now = System.currentTimeMillis()
        val phone = Recording("$prefix-phone", File(context.noBackupFilesDir, "recordings/$prefix-phone.m4a.enc").absolutePath,
            now - 60_000, durationMs = 192_000, callApp = "PHONE", callerName = "QA Phone Contact", callerNumber = "+919876543210",
            audioDeleted = true, routeTimeline = listOf(AudioRouteChange(0, AudioRoute.EARPIECE)))
        val voip = Recording("$prefix-voip", File(context.noBackupFilesDir, "recordings/$prefix-voip.m4a.enc").absolutePath,
            now, durationMs = 12_000, callType = CallType.WHATSAPP, callApp = "WHATSAPP", callerName = "QA WhatsApp Contact",
            callerNumber = "+919876543211", captureNote = "Microphone capture", status = RecordingStatus.SUMMARIZED,
            summary = "## Summary\nEmulator sample for reviewing call notes and playback.",
            routeTimeline = listOf(AudioRouteChange(0, AudioRoute.EARPIECE),
                AudioRouteChange(4_000, AudioRoute.BLUETOOTH, "boAt Airdopes 141")))
        try {
            shell("settings put system font_scale 1.0")
            device.setOrientationNatural()
            store.save(phone)
            // A real, encrypted PCM fixture keeps the normal player/share path usable.
            val wav = File(context.cacheDir, "$prefix.wav")
            try {
                val pcm = java.nio.ByteBuffer.allocate(44 + 16_000 * 2 * 12).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                pcm.put("RIFF".toByteArray()).putInt(pcm.capacity() - 8).put("WAVEfmt ".toByteArray()).putInt(16)
                    .putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16)
                    .put("data".toByteArray()).putInt(pcm.capacity() - 44)
                repeat(16_000 * 12) { sample -> pcm.putShort((kotlin.math.sin(sample * 2 * Math.PI * 440 / 16_000) * 2_000).toInt().toShort()) }
                wav.writeBytes(pcm.array())
                store.save(voip)
                assertTrue(store.saveEnhanced(voip.id, wav))
            } finally { wav.delete() }
            settings.rules = RecordingRules(neverRecord = listOf(ContactRule("$prefix-never", "QA Never Contact", "+919876543212")),
                alwaysRecord = listOf(ContactRule("$prefix-always", "QA Selected Contact", "+919876543213")))
            news.lastAttempt = now
            news.items = listOf(NewsItem("$prefix-welcome", "2026-12-12", "Welcome to CallScribe", "CallScribe में आपका स्वागत है",
                "Thanks for installing! Follow E l e c T r o N for new apps and updates.", "नए ऐप्स और अपडेट्स के लिए E l e c T r o N को फॉलो करें।",
                "https://instagram.com/dev_electron"))
            news.seen = news.seen + "$prefix-welcome"
            instrumentation.runOnMainSync { settings.uiLanguage = "en" }
            listOf(ThemeMode.LIGHT, ThemeMode.DARK).forEach { mode ->
                val theme = mode.name.lowercase()
                settings.themeMode = mode
                settings.onboardingComplete = false
                settings.setupStep = 0
                intro(theme)
                show("Choose your language")
                capture("language-$theme")
                tap("Continue")
                show("Welcome to CallScribe")
                capture("welcome-$theme")
                tap("Continue")
                show("Permissions, your choice")
                capture("permissions-$theme")
                show("SHOW EARBUDS NAME")
                capture("permissions-optional-$theme")
                tap("Later")
                show("Keep CallScribe running")
                capture("keep-running-$theme")
                tap("Later")
                show("WhatsApp recording (optional)")
                capture("accessibility-guide-$theme")
                show("Step 2")
                capture("accessibility-restricted-$theme")
                tap("Later")
                show("You’re ready")
                tap("Go to Home")
                show("Start recording")
                capture("home-$theme")
                show("RECENT CALLS")
                capture("home-recent-$theme")
                tap("Calls")
                show("QA Phone Contact")
                capture("calls-phone-$theme")
                tap("WhatsApp")
                show("QA WhatsApp Contact")
                capture("calls-whatsapp-$theme")
                tap("QA WhatsApp Contact")
                show("Audio device: Earpiece → Bluetooth: boAt Airdopes 141")
                capture("call-detail-$theme")
                show("Enhanced")
                capture("call-player-$theme")
                tap("Original")
                tap("Enhanced")
                tap("Play")
                show("Pause")
                tap("Pause")
                device.pressBack()
                tap("Settings")
                show("Appearance")
                capture("settings-$theme")
                tap("Recording rules")
                show("Record all calls")
                capture("recording-rules-$theme")
                device.pressBack()
                tap("About")
                show(context.getString(R.string.about_credit))
                capture("about-$theme")
                tap("News from E l e c T r o N")
                show("Welcome to CallScribe")
                capture("news-$theme")
                // Exercise the same immutable intent used by update alerts.
                instrumentation.runOnMainSync { AppNotifications.destination(context, AppNotifications.DEST_UPDATE).send() }
                show("Check now")
                capture("updates-$theme")
            }
        } catch (failure: Throwable) { capture("failure"); throw failure }
        finally {
            store.all().filter { it.id.startsWith(prefix) }.forEach(store::delete)
            settings.rules = oldRules
            news.items = oldNews
            news.seen = oldSeen
            news.lastAttempt = oldAttempt
            settings.themeMode = oldTheme
            settings.onboardingComplete = oldComplete
            settings.setupStep = oldStep
            settings.introSeen = oldIntroSeen
            instrumentation.runOnMainSync { settings.uiLanguage = oldLanguage }
            globals.forEach { (key, value) -> shell("settings put global $key $value") }
            shell("settings put system font_scale $oldFont")
            device.setOrientationNatural()
            device.unfreezeRotation()
        }
    }
}
