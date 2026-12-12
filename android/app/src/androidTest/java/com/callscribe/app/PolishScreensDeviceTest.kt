package com.callscribe.app

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioRouteChange
import com.callscribe.app.core.CallType
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStatus
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.ThemeMode
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Actual app routes and system insets. Explicit emulator/debug guards; no production QA hooks. */
@RunWith(AndroidJUnit4::class)
class PolishScreensDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val device = UiDevice.getInstance(instrumentation)
    private var language = "en"
    private var suffix = "en-light"
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }
    private fun text(id: Int): String = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
        setLocale(Locale.forLanguageTag(language))
    }).getString(id)
    private fun find(label: String): android.view.accessibility.AccessibilityNodeInfo? {
        if (android.os.Build.VERSION.SDK_INT >= 33) automation.clearCache()
        fun visit(node: android.view.accessibility.AccessibilityNodeInfo): android.view.accessibility.AccessibilityNodeInfo? {
            val rect = Rect().also(node::getBoundsInScreen)
            if (node.isVisibleToUser && rect.height() > 12 && rect.width() > 0 &&
                (node.text?.toString() == label || node.contentDescription?.toString() == label)) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it)?.let { found -> return found } }
            return null
        }
        return automation.rootInActiveWindow?.let(::visit)
    }
    private fun show(label: String): android.view.accessibility.AccessibilityNodeInfo {
        repeat(14) {
            SystemClock.sleep(100)
            find(label)?.let { return it }
            scroll()
        }
        error("Visible label: $label ($suffix)")
    }
    private fun tap(label: String) {
        // Invoke the actual accessible control as soon as it is visible. Scrolling again
        // at 200% can carry a tall drawer row out of view. No app state/route is bypassed.
        var node = show(label)
        while (!node.isClickable && node.parent != null) node = node.parent
        assertTrue("Accessible action: $label", node.isClickable && node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
        SystemClock.sleep(350)
        device.waitForIdle()
    }
    private fun tap(id: Int) = tap(text(id))
    private fun scroll() {
        device.swipe(device.displayWidth * 2 / 3, device.displayHeight * 3 / 4,
            device.displayWidth * 2 / 3, device.displayHeight / 3, 12)
    }
    private fun top() {
        repeat(7) { device.swipe(device.displayWidth * 2 / 3, device.displayHeight / 3,
            device.displayWidth * 2 / 3, device.displayHeight * 3 / 4, 8) }
        device.waitForIdle()
    }
    private fun capture(name: String) {
        device.waitForIdle()
        SystemClock.sleep(180)
        val path = File(context.getExternalFilesDir(null), "v2d-$name-$suffix")
        assertTrue(device.takeScreenshot(File("$path.png")))
        device.dumpWindowHierarchy(File("$path.xml"))
    }
    private fun launch() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        SystemClock.sleep(1_200)
        device.waitForIdle()
    }
    private fun open(id: Int) {
        if (id == R.string.settings) { launch(); tap(id); return }
        if (find(text(R.string.drawer_close)) == null) tap(R.string.drawer_open)
        tap(id)
        assertNull("Selecting a route closes the drawer: ${text(id)}", find(text(R.string.drawer_close)))
        SystemClock.sleep(250)
    }
    private fun back() { device.pressBack(); SystemClock.sleep(250) }

    private fun intro() {
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        instrumentation.runOnMainSync {
            monitor.getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().forEach { it.finish() }
        }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            Class.forName("com.callscribe.app.IntroSession").getDeclaredField("shown").apply { isAccessible = true }.setBoolean(null, false)
        }
        val firstDraw = CountDownLatch(1)
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is MainActivity && stage == Stage.RESUMED)
                activity.window.decorView.viewTreeObserver.addOnDrawListener { firstDraw.countDown() }
        }
        AppSettings(context).introSeen = false
        shell("settings put global animator_duration_scale 1")
        shell("settings put global transition_animation_scale 1")
        instrumentation.runOnMainSync { monitor.addLifecycleCallback(callback) }
        try {
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            assertTrue(firstDraw.await(8, TimeUnit.SECONDS))
            SystemClock.sleep(2_150)
            val bitmap = automation.takeScreenshot() ?: error("Intro frame")
            try {
                File(context.getExternalFilesDir(null), "v2d-intro-$suffix.png").outputStream().use {
                    assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally { bitmap.recycle() }
            device.waitForIdle()
            SystemClock.sleep(1_000) // The first-run fade can still be finishing after the sampled intro frame.
            show(text(R.string.flow_language))
        } finally {
            instrumentation.runOnMainSync { monitor.removeLifecycleCallback(callback) }
            shell("settings put global animator_duration_scale 0")
            shell("settings put global transition_animation_scale 0")
        }
    }

    @Test fun allScreensBothLanguagesBothThemesAndLargeText() {
        assertEquals("Emulator only", "1", shell("getprop ro.kernel.qemu"))
        assertTrue("Debug app only", context.packageName.endsWith(".dev"))
        val settings = AppSettings(context)
        val store = RecordingStore(context)
        val oldTheme = settings.themeMode
        val oldLanguage = settings.uiLanguage
        val oldComplete = settings.onboardingComplete
        val oldStep = settings.setupStep
        val oldApps = settings.selectedApps
        val oldImport = settings.builtInImportEnabledAt
        val oldDismiss = settings.devOptionsWarningDismissedMask
        val oldLab = settings.labEnabled
        val oldIntro = settings.introSeen
        val oldFont = shell("settings get system font_scale")
        val oldIdleTimeout = Configurator.getInstance().waitForIdleTimeout
        val oldDensity = shell("wm density").lineSequence().last().substringAfter(": ").toInt()
        val oldBattery = shell("dumpsys deviceidle whitelist").lineSequence().any { context.packageName in it.split(',') }
        val globals = listOf("animator_duration_scale", "transition_animation_scale", "development_settings_enabled")
            .associateWith { shell("settings get global $it") }
        val id = "polish-${UUID.randomUUID()}"
        val sample = Recording(id, File(context.noBackupFilesDir, "recordings/$id.m4a.enc").absolutePath,
            System.currentTimeMillis(), durationMs = 12_000, callType = CallType.WHATSAPP, callApp = "WHATSAPP",
            callerName = "QA WhatsApp Contact", callerNumber = "+919876543211", status = RecordingStatus.SUMMARIZED,
            summary = "## Summary\nDiscussed the next release.\n## Action items\n- [ ] Review the new screens.",
            transcript = "[00:01] You: Shall we review the screens?\n[00:04] Them: Yes, in both languages.",
            routeTimeline = listOf(AudioRouteChange(0, AudioRoute.EARPIECE)))
        try {
            Configurator.getInstance().setWaitForIdleTimeout(500)
            shell("settings put global animator_duration_scale 0")
            shell("settings put global transition_animation_scale 0")
            shell("settings put global development_settings_enabled 1")
            shell("settings put system font_scale 1.0")
            settings.devOptionsWarningDismissedMask = 0
            device.setOrientationNatural()
            store.save(sample)
            val wav = File(context.cacheDir, "$id.wav")
            try {
                val pcm = java.nio.ByteBuffer.allocate(44 + 16_000 * 2 * 12).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                pcm.put("RIFF".toByteArray()).putInt(pcm.capacity() - 8).put("WAVEfmt ".toByteArray()).putInt(16)
                    .putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16)
                    .put("data".toByteArray()).putInt(pcm.capacity() - 44)
                repeat(16_000 * 12) { pcm.putShort((kotlin.math.sin(it * 2 * Math.PI * 440 / 16_000) * 2_000).toInt().toShort()) }
                wav.writeBytes(pcm.array())
                assertTrue(store.saveEnhanced(id, wav))
            } finally { wav.delete() }
            val requestedLanguage = InstrumentationRegistry.getArguments().getString("qaLanguage")
            val languages = requestedLanguage?.let { require(it in listOf("en", "hi")); listOf(it) } ?: listOf("en", "hi")
            for (lang in languages) for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                language = lang
                suffix = "$lang-${mode.name.lowercase()}"
                instrumentation.runOnMainSync { settings.uiLanguage = lang; settings.themeMode = mode }
                settings.onboardingComplete = false
                settings.setupStep = 0
                intro()
                capture("setup-language")
                if (InstrumentationRegistry.getArguments().getString("qaCallsOnly") == "true") {
                    settings.onboardingComplete = true
                    launch()
                    tap(R.string.calls); capture("calls-phone")
                    tap(R.string.calls_whatsapp); capture("calls-whatsapp")
                    device.findObject(By.clazz("android.widget.EditText")).text = "Contact"
                    show(text(R.string.polish_clear_search)); capture("calls-search")
                    tap(R.string.polish_clear_search); device.pressBack()
                    shell("wm density ${(device.displayWidth * 160f / 375).toInt()}")
                    shell("settings put system font_scale 2.0")
                    suffix += "-font200"
                    launch(); tap(R.string.calls); capture("calls-phone")
                    tap(R.string.calls_whatsapp); capture("calls-whatsapp")
                    show("QA WhatsApp Contact"); capture("calls-whatsapp-row")
                    shell("settings put system font_scale 1.0"); shell("wm density $oldDensity")
                    continue
                }
                tap(R.string.continue_setup); capture("setup-welcome")
                tap(R.string.continue_setup); capture("setup-permissions")
                show(text(R.string.flow_bluetooth).uppercase(Locale.forLanguageTag(lang))); capture("setup-permissions-bottom")
                tap(R.string.flow_later)
                shell("dumpsys deviceidle whitelist -${context.packageName}")
                // Resume refreshes the real battery grant after returning from Android settings.
                device.pressHome(); launch()
                capture("setup-background-needed")
                shell("dumpsys deviceidle whitelist +${context.packageName}")
                device.pressHome(); launch()
                show(text(R.string.polish_allowed))
                assertNull("Granted battery has no Allow button", find(text(R.string.allow_background)))
                capture("setup-background-allowed")
                tap(R.string.flow_later); capture("setup-whatsapp")
                show(text(R.string.flow_enable_step)); capture("setup-whatsapp-bottom")
                tap(R.string.flow_later); capture("setup-done")
                tap(R.string.flow_home)
                capture("home")
                tap(R.string.payment_dismiss)
                capture("home-dismissed")
                tap(R.string.calls)
                capture("calls-phone")
                tap(R.string.calls_whatsapp)
                capture("calls-whatsapp")
                device.findObject(By.clazz("android.widget.EditText")).text = "Contact"
                show(text(R.string.polish_clear_search)); capture("calls-search")
                tap(R.string.polish_clear_search)
                assertEquals("Search clear", "", device.findObject(By.clazz("android.widget.EditText")).text.orEmpty())
                device.pressBack()
                tap("QA WhatsApp Contact")
                capture("detail")
                show(text(R.string.audio_enhanced)); capture("player")
                tap(R.string.play_audio); show(text(R.string.pause_audio)); tap(R.string.pause_audio)
                show(text(R.string.transcript).uppercase(Locale.forLanguageTag(lang))); capture("transcript")
                top(); tap(R.string.call_delete); capture("delete-dialog"); tap(R.string.call_cancel)
                open(R.string.settings); capture("settings")
                open(R.string.appearance); capture("appearance")
                open(R.string.ui_language)
                val english = Rect().also(show("English")::getBoundsInScreen)
                val hindi = Rect().also(show("हिन्दी")::getBoundsInScreen)
                val heading = Rect().also(show(text(R.string.ui_language))::getBoundsInScreen)
                val help = Rect().also(show(text(R.string.settings_language_help))::getBoundsInScreen)
                assertEquals("One language keyline", heading.left, help.left)
                assertEquals("English keyline", heading.left, english.left)
                assertEquals("Hindi keyline", heading.left, hindi.left)
                capture("language")
                open(R.string.calls_phone); capture("phone-calls")
                open(R.string.whatsapp_recording); capture("whatsapp")
                show(text(R.string.payment_remind)); capture("whatsapp-payments")
                show(text(R.string.smart_enhance)); capture("whatsapp-options")
                tap(R.string.test_audio); capture("test-audio")
                show(text(R.string.test_speaker_off)); capture("test-audio-options"); back()
                tap(R.string.matrix_title); capture("audio-matrix"); back()
                tap(R.string.diagnostics_title); capture("detection-log")
                open(R.string.recording_rules); capture("recording-apps")
                show(text(R.string.rules_all)); capture("recording-rules")
                tap(text(R.string.rules_enter_number) + " · " + text(R.string.rules_never)); capture("rule-dialog"); tap(R.string.call_cancel)
                open(R.string.settings_notifications); capture("notifications")
                open(R.string.updates_title); capture("updates")
                open(R.string.settings_privacy); capture("privacy")
                open(R.string.settings_summary_sync); capture("summary-sync")
                open(R.string.settings_about); capture("about")
                tap(R.string.licences); capture("licences"); tap(R.string.close)
                tap(R.string.news_title); capture("news")
                open(R.string.settings_about)
                val version = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
                    setLocale(Locale.forLanguageTag(lang))
                }).getString(R.string.app_version, BuildConfig.VERSION_NAME)
                repeat(7) { tap(version) }
                capture("lab")
                tap(R.string.better_call_audio); capture("self-adb"); back()
                tap(R.string.shizuku_setup); capture("shizuku-sheet")
                tap(R.string.shizuku_guide); capture("shizuku-setup")
                open(R.string.settings)
                tap(R.string.drawer_open); capture("drawer"); back()
                // All destinations remain usable at Android's largest standard text size, on 375dp.
                shell("wm density ${(device.displayWidth * 160f / 375).toInt()}")
                shell("settings put system font_scale 2.0")
                suffix += "-font200"
                launch(); capture("home")
                for ((page, title) in listOf("appearance" to R.string.appearance, "language" to R.string.ui_language,
                    "phone-calls" to R.string.calls_phone, "whatsapp" to R.string.whatsapp_recording,
                    "recording-rules" to R.string.recording_rules, "notifications" to R.string.settings_notifications,
                    "updates" to R.string.updates_title, "summary-sync" to R.string.settings_summary_sync,
                    "about" to R.string.settings_about, "news" to R.string.news_title)) {
                    open(title); capture(page)
                }
                open(R.string.settings); capture("settings")
                tap(R.string.drawer_open); capture("drawer"); back()
                launch(); tap(R.string.calls); capture("calls-phone")
                tap(R.string.calls_whatsapp); capture("calls-whatsapp")
                show("QA WhatsApp Contact"); tap("QA WhatsApp Contact"); capture("detail")
                show(text(R.string.audio_enhanced)); capture("player")
                open(R.string.whatsapp_recording)
                tap(R.string.test_audio); capture("test-audio")
                back(); tap(R.string.matrix_title); capture("audio-matrix")
                back(); tap(R.string.diagnostics_title); capture("detection-log")
                open(R.string.settings_privacy); capture("privacy")
                device.setOrientationLeft(); SystemClock.sleep(500); capture("privacy-landscape")
                show(text(R.string.retention_help)); capture("privacy-landscape-bottom")
                device.setOrientationNatural()
                open(R.string.settings_about)
                repeat(7) { tap(version) }
                capture("lab")
                tap(R.string.better_call_audio); capture("self-adb"); back()
                tap(R.string.shizuku_setup); capture("shizuku-sheet")
                tap(R.string.shizuku_guide); capture("shizuku-setup")
                settings.onboardingComplete = false; settings.setupStep = 0; launch()
                for (page in listOf("language", "welcome", "permissions", "background", "whatsapp", "done")) {
                    capture("setup-$page")
                    tap(if (page == "done") R.string.flow_home else R.string.flow_later)
                }
                shell("settings put system font_scale 1.0")
                shell("wm density $oldDensity")
                settings.devOptionsWarningDismissedMask = 0
            }
        } catch (failure: Throwable) { capture("failure"); throw failure }
        finally {
            store.all().find { it.id == id }?.let(store::delete)
            settings.onboardingComplete = oldComplete; settings.setupStep = oldStep
            settings.selectedApps = oldApps; settings.builtInImportEnabledAt = oldImport
            settings.devOptionsWarningDismissedMask = oldDismiss; settings.labEnabled = oldLab
            settings.introSeen = oldIntro
            instrumentation.runOnMainSync { settings.uiLanguage = oldLanguage; settings.themeMode = oldTheme }
            globals.forEach { (key, value) -> if (value == "null") shell("settings delete global $key") else shell("settings put global $key $value") }
            shell("settings put system font_scale $oldFont"); shell("wm density $oldDensity")
            shell("dumpsys deviceidle whitelist ${if (oldBattery) "+" else "-"}${context.packageName}")
            Configurator.getInstance().setWaitForIdleTimeout(oldIdleTimeout)
            device.setOrientationNatural(); device.unfreezeRotation()
        }
    }
}
