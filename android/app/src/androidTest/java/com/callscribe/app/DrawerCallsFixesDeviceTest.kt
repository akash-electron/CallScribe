package com.callscribe.app

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.By
import com.callscribe.app.core.CallType
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.ThemeMode
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** UI-9 regression checks on the real routes, with normal animations and system Back. */
@RunWith(AndroidJUnit4::class)
class DrawerCallsFixesDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val device = UiDevice.getInstance(instrumentation)
    private val settings by lazy { AppSettings(context) }
    private var restore: (() -> Unit)? = null

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    @Before fun prepare() {
        assertEquals("Emulator only", "1", shell("getprop ro.kernel.qemu"))
        assertTrue("Debug app only", context.packageName.endsWith(".dev"))
        val theme = settings.themeMode
        val language = settings.uiLanguage
        val complete = settings.onboardingComplete
        val font = shell("settings get system font_scale")
        val idle = Configurator.getInstance().waitForIdleTimeout
        val globals = listOf("animator_duration_scale", "transition_animation_scale")
            .associateWith { shell("settings get global $it") }
        restore = {
            settings.onboardingComplete = complete
            instrumentation.runOnMainSync { settings.uiLanguage = language; settings.themeMode = theme }
            shell(if (font == "null") "settings delete system font_scale" else "settings put system font_scale $font")
            globals.forEach { (key, value) ->
                shell(if (value == "null") "settings delete global $key" else "settings put global $key $value")
            }
            Configurator.getInstance().setWaitForIdleTimeout(idle)
            device.unfreezeRotation()
        }
        Configurator.getInstance().setWaitForIdleTimeout(300)
        settings.onboardingComplete = true
        instrumentation.runOnMainSync { settings.uiLanguage = "en"; settings.themeMode = ThemeMode.LIGHT }
        shell("settings put system font_scale 1.0")
        globals.keys.forEach { shell("settings put global $it 1") }
        device.setOrientationNatural()
        launch()
    }

    @After fun cleanup() { restore?.invoke() }

    private fun launch() {
        context.startActivity(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        SystemClock.sleep(1_500)
        device.waitForIdle()
    }

    private fun find(label: String): AccessibilityNodeInfo? {
        if (android.os.Build.VERSION.SDK_INT >= 33) automation.clearCache()
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            val bounds = Rect().also(node::getBoundsInScreen)
            if (node.isVisibleToUser && bounds.width() > 0 && bounds.height() > 12 &&
                (node.text?.toString() == label || node.contentDescription?.toString() == label)) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it)?.let { found -> return found } }
            return null
        }
        return automation.rootInActiveWindow?.let(::visit)
    }

    private fun visible(label: String): AccessibilityNodeInfo {
        repeat(50) {
            find(label)?.let { return it }
            SystemClock.sleep(50)
        }
        capture("failure")
        error("Expected visible control: $label")
    }

    private fun tap(label: String) {
        click(label)
        settle()
    }

    private fun click(label: String) {
        var node = visible(label)
        while (!node.isClickable && node.parent != null) node = node.parent
        assertTrue("Click $label", node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun settle() {
        SystemClock.sleep(350)
        device.waitForIdle()
    }

    private fun bounds(label: String) = Rect().also(visible(label)::getBoundsInScreen)

    private fun controlBounds(label: String): Rect {
        var node = visible(label)
        while (!node.isClickable && node.parent != null) node = node.parent
        assertTrue("Accessible button: $label", node.isClickable)
        return Rect().also(node::getBoundsInScreen)
    }

    private fun samePosition(message: String, expected: Rect, actual: Rect) {
        assertTrue("$message: $expected → $actual", kotlin.math.abs(expected.left - actual.left) <= 1 &&
            kotlin.math.abs(expected.top - actual.top) <= 1 && kotlin.math.abs(expected.right - actual.right) <= 1 &&
            kotlin.math.abs(expected.bottom - actual.bottom) <= 1)
    }

    private fun scrollTo(label: String) {
        repeat(12) {
            if (find(label) != null) return
            // Use the actual scroll viewport: at 200% text in landscape, a swipe
            // at 3/4 of the display would land on bottom navigation instead.
            fun scrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                if (node.isScrollable && node.isVisibleToUser) return node
                for (i in 0 until node.childCount) node.getChild(i)?.let { scrollable(it)?.let { found -> return found } }
                return null
            }
            val viewport = automation.rootInActiveWindow?.let(::scrollable)
            if (viewport == null) { capture("scroll-failure"); error("Scrollable viewport for $label") }
            val rect = Rect().also(viewport::getBoundsInScreen)
            device.swipe(rect.centerX(), rect.bottom - rect.height() / 5, rect.centerX(), rect.top + rect.height() / 5, 16)
            settle()
        }
        visible(label)
    }

    private fun capture(name: String) {
        settle()
        val path = File(context.getExternalFilesDir(null), "v2e-$name")
        assertTrue(device.takeScreenshot(File("$path.png")))
        device.dumpWindowHierarchy(File("$path.xml"))
    }

    private fun back(kind: String) {
        when (kind) {
            "arrow" -> click("Back")
            "system" -> device.pressBack()
            "gesture" -> {
                assertEquals("Gesture navigation required", "2", shell("settings get secure navigation_mode"))
                device.swipe(1, device.displayHeight * 2 / 3, device.displayWidth / 2, device.displayHeight * 2 / 3, 24)
            }
            else -> error("Unknown Back method")
        }
        settle()
    }

    private fun recreate() {
        instrumentation.runOnMainSync {
            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                .filterIsInstance<MainActivity>().single().recreate()
        }
        settle()
    }

    @Test fun drawerAppearanceBackRestoresOpenDrawer() {
        tap("Open profile and menu")
        val before = bounds("Follow")
        tap("Appearance")
        visible("System")
        assertNull("Destination hides drawer", find("Close menu"))
        click("Back")
        val first = bounds("Follow")
        device.takeScreenshot(File(context.getExternalFilesDir(null), "v2e-back-first-frame.png"))
        settle()
        val settled = bounds("Follow")
        File(context.getExternalFilesDir(null), "v2e-frame-bounds.txt").writeText("before=$before\nfirst=$first\nsettled=$settled\n")
        assertEquals("First visible restored frame must not replay the drawer slide", before, first)
        assertNotNull("Back from drawer Appearance must return to the OPEN drawer", find("Close menu"))
        assertEquals("Drawer position survives Back", before, bounds("Follow"))
        device.pressBack(); settle()
        assertNull("A second Back dismisses the restored drawer", find("Close menu"))
        tap("Settings"); tap("Appearance"); tap("Back")
        assertNull("Settings origin must stay in Settings", find("Close menu"))
        visible("PERSONALIZE")
    }

    @Test fun allDrawerDestinationsAndNestedRoutesRestoreTheirOrigin() {
        val routes = listOf("Appearance", "App language", "Phone calls", "WhatsApp recording", "Recording rules",
            "Notifications", "Updates", "Privacy", "Summary & sync", "About", "News from E l e c T r o N")
        for ((index, title) in routes.withIndex()) {
            launch()
            tap("Open profile and menu")
            scrollTo(title)
            val position = bounds(title)
            tap(title)
            visible("Back")
            assertNull("$title hides its originating drawer", find("Close menu"))
            back(listOf("arrow", "system", "gesture")[index % 3])
            if (find("Close menu") == null) capture("back-failure-${title.substringBefore(' ').lowercase()}")
            visible("Close menu")
            samePosition("$title restores drawer scroll", position, bounds(title))
        }
        // An ordinary child of a drawer destination must pop to that destination first.
        launch(); tap("Open profile and menu"); scrollTo("About"); tap("About")
        scrollTo("News from E l e c T r o N"); tap("News from E l e c T r o N"); back("system")
        assertNull("News opened inside About goes back to About", find("Close menu"))
        visible("Connect with E l e c T r o N")
        back("system")
        assertNotNull("About still remembers its drawer origin", find("Close menu"))
        // Selecting the currently visible route must still create a returnable destination.
        launch(); tap("Settings"); tap("Appearance"); tap("Open profile and menu"); tap("Appearance")
        back("system")
        visible("Close menu")
        back("system")
        assertNull(find("Close menu"))
        visible("System")
    }

    @Test fun drawerOriginSurvivesActivityRecreation() {
        tap("Open profile and menu")
        scrollTo("Privacy")
        val position = bounds("Privacy")
        tap("Privacy")
        recreate()
        visible("Back")
        device.pressBack(); settle()
        visible("Close menu")
        samePosition("Recreated destination restores its drawer scroll", position, bounds("Privacy"))
        recreate()
        visible("Close menu")
        samePosition("Open drawer survives recreation", position, bounds("Privacy"))
    }

    @Test fun narrowLargeTextReducedMotionAndLandscape() {
        val densityOutput = shell("wm density")
        val originalDensity = densityOutput.lineSequence().last().substringAfter(": ")
        try {
            shell("wm density ${(device.displayWidth * 160f / 375).toInt()}")
            shell("settings put system font_scale 2.0")
            shell("settings put global animator_duration_scale 0")
            shell("settings put global transition_animation_scale 0")
            for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                instrumentation.runOnMainSync { settings.themeMode = mode }
                launch(); tap("Calls")
                visible("No calls yet")
                capture("calls-phone-${mode.name.lowercase()}-font200")
                tap("WhatsApp")
                visible("No calls yet")
                capture("calls-whatsapp-${mode.name.lowercase()}-font200")
                tap("Open profile and menu"); scrollTo("Made with ❤️ · Built by E l e c T r o N")
                capture("drawer-footer-${mode.name.lowercase()}-font200")
                tap("News from E l e c T r o N"); tap("Back")
                visible("Close menu")
                device.pressBack(); settle()
                device.setOrientationLeft(); settle()
                scrollTo("No calls yet")
                visible("No calls yet")
                capture("calls-whatsapp-${mode.name.lowercase()}-font200-landscape")
                device.setOrientationNatural()
            }
        } finally {
            shell(if ("Override" in densityOutput) "wm density $originalDensity" else "wm density reset")
            device.setOrientationNatural()
        }
    }

    @Test fun fullSizeLightAndDarkOwnerReviewCaptures() {
        assertEquals(1080, device.displayWidth)
        assertEquals(2400, device.displayHeight)
        val store = RecordingStore(context)
        assertTrue("Empty-state QA requires an empty emulator library; existing recordings are preserved (${store.all().size})", store.all().isEmpty())
        val fixtures = listOf(
            Recording("ui9-${UUID.randomUUID()}", "", System.currentTimeMillis(), durationMs = 42_000,
                callType = CallType.PHONE, callApp = "PHONE", callerName = "QA Phone Contact"),
            Recording("ui9-${UUID.randomUUID()}", "", System.currentTimeMillis(), durationMs = 27_000,
                callType = CallType.WHATSAPP, callApp = "WHATSAPP", callerName = "QA WhatsApp Contact")
        ).map { it.copy(filePath = File(context.noBackupFilesDir, "recordings/${it.id}.m4a.enc").absolutePath) }
        try {
            for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                instrumentation.runOnMainSync { settings.themeMode = mode }
                val theme = mode.name.lowercase()
                launch(); tap("Calls")
                visible("No calls yet")
                visible("Phone calls recorded by your phone will appear here")
                val search = device.findObject(By.clazz("android.widget.EditText")).visibleBounds
                val tab = bounds("Phone calls")
                assertTrue("Tabs/search have at least 12dp separation", search.top - tab.bottom >= 12 * context.resources.displayMetrics.density)
                assertTrue("Empty state is below search, in available space", bounds("No calls yet").top > device.displayHeight / 3)
                capture("calls-empty-phone-$theme")
                tap("WhatsApp")
                visible("Turn on WhatsApp recording to save calls here")
                capture("calls-empty-whatsapp-$theme")
                tap("Open profile and menu")
                capture("drawer-open-$theme")
                val drawerPosition = bounds("Follow")
                tap("Appearance")
                capture("appearance-$theme")
                click("Back")
                assertEquals("Appearance restores drawer without changing its position", drawerPosition, bounds("Follow"))
                capture("back-from-appearance-$theme")
                scrollTo("Made with ❤️ · Built by E l e c T r o N")
                val labels = listOf("GitHub", "Star on GitHub", "Instagram · @dev_electron")
                val buttons = labels.map(::controlBounds)
                val target = (48 * context.resources.displayMetrics.density).toInt()
                val icon = (24 * context.resources.displayMetrics.density).toInt()
                labels.map(::bounds).forEach { assertTrue("24dp icon: $it", kotlin.math.abs(it.width() - icon) <= 1 && kotlin.math.abs(it.height() - icon) <= 1) }
                buttons.forEach { assertTrue("48dp icon button: $it", kotlin.math.abs(it.width() - target) <= 1 && kotlin.math.abs(it.height() - target) <= 1) }
                assertEquals(buttons[0].centerY(), buttons[1].centerY())
                assertEquals(buttons[1].centerY(), buttons[2].centerY())
                assertTrue("Evenly spaced footer", kotlin.math.abs((buttons[1].centerX() - buttons[0].centerX()) -
                    (buttons[2].centerX() - buttons[1].centerX())) <= 1)
                assertTrue("Credit clears the gesture bar", bounds("Made with ❤️ · Built by E l e c T r o N").bottom < device.displayHeight - 40)
                capture("drawer-footer-$theme")
                device.pressBack(); settle()
                fixtures.forEach(store::save)
                launch(); tap("Calls"); visible("QA Phone Contact")
                capture("calls-items-phone-$theme")
                tap("WhatsApp"); visible("QA WhatsApp Contact")
                capture("calls-items-whatsapp-$theme")
                // Real filtering remains functional, and each tab keeps its own search.
                device.findObject(By.clazz("android.widget.EditText")).text = "no-such-contact"
                visible("No matching calls")
                tap("Phone calls"); visible("QA Phone Contact")
                tap("WhatsApp"); visible("No matching calls")
                tap("Clear search"); visible("QA WhatsApp Contact")
                fixtures.forEach(store::delete)
            }
        } catch (failure: Throwable) { capture("failure"); throw failure }
        finally { fixtures.forEach { sample -> store.all().find { it.id == sample.id }?.let(store::delete) } }
    }
}
