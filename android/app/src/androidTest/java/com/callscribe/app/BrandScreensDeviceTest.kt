package com.callscribe.app

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.ThemeMode
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/** UI-10 screenshots and actual glyph bounds, restricted to the debug app on an emulator. */
@RunWith(AndroidJUnit4::class)
class BrandScreensDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val device = UiDevice.getInstance(instrumentation)
    private var language = "en"
    private var suffix = "en-light"
    private val checks = StringBuilder()

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun text(id: Int) = context.createConfigurationContext(Configuration(context.resources.configuration).apply {
        setLocale(Locale.forLanguageTag(language))
    }).getString(id)

    private fun find(label: String): AccessibilityNodeInfo? {
        automation.clearCache()
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val bounds = Rect().also(node::getBoundsInScreen)
            if (node.isVisibleToUser && bounds.width() > 0 && bounds.height() > 12 &&
                (node.text?.toString() == label || node.contentDescription?.toString() == label)) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it)?.let { found -> return found } }
            return null
        }
        return automation.rootInActiveWindow?.let(::visit)
    }

    private fun show(label: String): AccessibilityNodeInfo {
        repeat(12) {
            find(label)?.let { return it }
            device.swipe(device.displayWidth * 2 / 3, device.displayHeight * 3 / 4,
                device.displayWidth * 2 / 3, device.displayHeight / 3, 12)
            SystemClock.sleep(350)
            device.waitForIdle()
        }
        error("Visible label: $label ($suffix)")
    }

    private fun tap(id: Int) {
        var node = show(text(id))
        while (!node.isClickable && node.parent != null) node = node.parent
        assertTrue("Accessible action: ${text(id)}", node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        SystemClock.sleep(350)
        device.waitForIdle()
    }

    @Suppress("DEPRECATION")
    private fun assertSingleLine(label: String) {
        val start = label.indexOf(BRAND)
        assertTrue("Exact brand casing and spaces: $label", start >= 0)
        show(label)
        device.waitForIdle()
        val key = AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY
        val arguments = Bundle().apply {
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, start)
            putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, BRAND.length)
        }
        var issue = "Character positions are not yet available"
        // Compose publishes accessibility text positions asynchronously after
        // navigation/scroll. Await a fresh, consistent snapshot for up to 2s.
        repeat(20) {
            val node = find(label)
            if (node != null && node.refreshWithExtraData(key, arguments)) {
                val bounds = Rect().also(node::getBoundsInScreen)
                val positions = node.extras.getParcelableArray(key)
                if (positions != null && positions.size == BRAND.length) {
                    val letters = BRAND.indices.filter { BRAND[it] != ' ' }.mapNotNull { positions[it] as? RectF }
                    val first = letters.firstOrNull()
                    val fits = letters.size == 8 && first != null && letters.all {
                        kotlin.math.abs(it.top - first.top) <= 1f &&
                            it.left >= bounds.left - 1 && it.right <= bounds.right + 1 &&
                            it.top >= bounds.top - 1 && it.bottom <= bounds.bottom + 1 &&
                            it.left >= 0 && it.right <= device.displayWidth && it.top >= 0 && it.bottom <= device.displayHeight
                    }
                    if (fits) {
                        checks.appendLine("PASS $suffix: $label; ${letters.size} letters on one line inside $bounds")
                        return
                    }
                    issue = "Wrapped or clipped brand: $letters inside $bounds"
                }
            }
            SystemClock.sleep(100)
        }
        fail("$suffix: $label: $issue")
    }

    private fun capture(screen: String) {
        device.waitForIdle()
        val path = File(context.getExternalFilesDir(null), "v2f-brand-$screen-$suffix")
        assertTrue(device.takeScreenshot(File("$path.png")))
        device.dumpWindowHierarchy(File("$path.xml"))
    }

    @Test fun exactBrandBothLanguagesThemesAndLargeText() {
        assertEquals("Emulator only", "1", shell("getprop ro.kernel.qemu"))
        assertTrue("Debug app only", context.packageName.endsWith(".dev"))
        val settings = AppSettings(context)
        val oldTheme = settings.themeMode
        val oldLanguage = settings.uiLanguage
        val oldComplete = settings.onboardingComplete
        val oldFont = shell("settings get system font_scale")
        val oldDensity = shell("wm density")
        val oldIdle = Configurator.getInstance().waitForIdleTimeout
        val globals = listOf("animator_duration_scale", "transition_animation_scale")
            .associateWith { shell("settings get global $it") }
        try {
            Configurator.getInstance().setWaitForIdleTimeout(300)
            settings.onboardingComplete = true
            device.setOrientationNatural()
            for (large in listOf(false, true)) {
                shell(if (large) "wm density ${(device.displayWidth * 160f / 375).toInt()}" else
                    if ("Override" in oldDensity) "wm density ${oldDensity.lineSequence().last().substringAfter(": ")}" else "wm density reset")
                shell("settings put system font_scale ${if (large) "2.0" else "1.0"}")
                globals.keys.forEach { shell("settings put global $it ${if (large) 0 else 1}") }
                for (lang in listOf("en", "hi")) {
                    language = lang
                    for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                        suffix = "$lang-${mode.name.lowercase()}${if (large) "-font200" else ""}"
                        instrumentation.runOnMainSync { settings.uiLanguage = lang; settings.themeMode = mode }
                        context.startActivity(Intent(context, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                        SystemClock.sleep(1_500)
                        tap(R.string.drawer_open)
                        assertSingleLine(BRAND)
                        assertSingleLine(text(R.string.drawer_maker))
                        capture("drawer")
                        assertSingleLine(text(R.string.drawer_credit))
                        capture("drawer-footer")
                        device.pressBack()
                        SystemClock.sleep(350)
                        tap(R.string.settings)
                        tap(R.string.settings_about)
                        assertSingleLine(text(R.string.about_credit))
                        assertSingleLine(text(R.string.about_electron))
                        capture("about")
                        assertSingleLine(text(R.string.news_title))
                    }
                }
            }
        } catch (failure: Throwable) { capture("failure"); throw failure }
        finally {
            File(context.getExternalFilesDir(null), "v2f-brand-glyph-checks.txt").writeText(checks.toString())
            settings.onboardingComplete = oldComplete
            instrumentation.runOnMainSync { settings.uiLanguage = oldLanguage; settings.themeMode = oldTheme }
            shell(if (oldFont == "null") "settings delete system font_scale" else "settings put system font_scale $oldFont")
            shell(if ("Override" in oldDensity) "wm density ${oldDensity.lineSequence().last().substringAfter(": ")}" else "wm density reset")
            globals.forEach { (key, value) -> shell(if (value == "null") "settings delete global $key" else "settings put global $key $value") }
            Configurator.getInstance().setWaitForIdleTimeout(oldIdle)
            device.unfreezeRotation()
        }
    }

    private companion object { const val BRAND = "E l e c T r o N" }
}
