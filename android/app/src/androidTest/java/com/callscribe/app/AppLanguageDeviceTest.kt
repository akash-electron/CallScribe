package com.callscribe.app

import android.app.LocaleConfig
import android.app.LocaleManager
import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.callscribe.app.data.AppSettings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Debug emulator only; scripts/verify_v014_language.py also checks a real process restart. */
@RunWith(AndroidJUnit4::class)
class AppLanguageDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val device = UiDevice.getInstance(instrumentation)
    private val settings get() = AppSettings(context)
    private val manager get() = context.getSystemService(LocaleManager::class.java)

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun emulatorOnly() {
        assertTrue(context.packageName.endsWith(".dev"))
        assertEquals("1", shell("getprop ro.kernel.qemu"))
    }

    private fun launch() {
        shell("am start -W -n ${context.packageName}/${MainActivity::class.java.name} -f 0x10008000")
        assertTrue(device.wait(Until.hasObject(By.pkg(context.packageName)), 10_000))
        device.waitForIdle()
    }

    private fun show(text: String): UiObject2 {
        device.waitForIdle()
        repeat(12) {
            device.wait(Until.findObject(By.text(text)), 500)?.let {
                // Let a just-scrolled Compose frame settle before reading its touch bounds.
                android.os.SystemClock.sleep(200)
                return checkNotNull(device.findObject(By.text(text)))
            }
            // UiScrollable's legacy accessibility scroll can stop early on Compose LazyColumn.
            device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4,
                device.displayWidth / 2, device.displayHeight / 3, 30)
            device.waitForIdle()
        }
        error("Missing control: $text")
    }

    private fun tap(text: String) {
        var target = show(text)
        while (!target.isClickable && target.parent != null) target = target.parent
        target.click()
        device.waitForIdle()
    }

    private fun selected(text: String, expected: Boolean) {
        val until = System.currentTimeMillis() + 10_000
        do {
            var node = device.findObject(By.text(text))
            // Compose exposes the selectable row as checkable; its Text child has no state.
            while (node != null && !node.isCheckable) node = node.parent
            if (node != null && node.isChecked == expected) return
            android.os.SystemClock.sleep(100)
        } while (System.currentTimeMillis() < until)
        screenshot("failure")
        fail("Expected $text selected=$expected")
    }

    private fun translated(title: String, tag: String) {
        assertTrue("Language must change immediately", device.wait(Until.hasObject(By.text(title)), 10_000))
        assertEquals(tag, settings.uiLanguage)
        assertEquals(tag, manager.applicationLocales[0].language)
        selected(if (tag == "hi") "हिन्दी" else "English", true)
        selected(if (tag == "hi") "English" else "हिन्दी", false)
    }

    private fun screenshot(name: String) {
        device.waitForIdle()
        android.os.SystemClock.sleep(300)
        assertTrue(device.takeScreenshot(File(context.getExternalFilesDir(null), "v014-language-$name.png")))
        device.dumpWindowHierarchy(File(context.getExternalFilesDir(null), "v014-language-$name.xml"))
    }

    private inline fun preservingSetup(block: () -> Unit) {
        emulatorOnly()
        val complete = settings.onboardingComplete
        val step = settings.setupStep
        val locales = manager.applicationLocales
        try { block() } catch (failure: Throwable) {
            screenshot("failure")
            throw failure
        } finally {
            settings.onboardingComplete = complete
            settings.setupStep = step
            instrumentation.runOnMainSync { manager.applicationLocales = locales }
        }
    }

    @Test fun setupPickerShowsSelectionImmediatelyAndSurvivesActivityRecreation() = preservingSetup {
        assertEquals(setOf("en", "hi"), LocaleConfig(context).supportedLocales!!.toLanguageTags().split(',').toSet())
        settings.onboardingComplete = false
        settings.setupStep = 0
        instrumentation.runOnMainSync { settings.uiLanguage = "en" }
        launch()
        translated("App language", "en")
        tap("हिन्दी")
        translated("ऐप की भाषा", "hi")
        screenshot("setup-hindi")
        launch() // Destroy the task and recreate MainActivity from persisted state.
        translated("ऐप की भाषा", "hi")
        tap("English")
        translated("App language", "en")
        screenshot("setup-english")
    }

    @Test fun settingsPickerAndSystemAppLanguagesStayInSyncIncludingDefault() = preservingSetup {
        settings.onboardingComplete = true
        instrumentation.runOnMainSync { settings.uiLanguage = "en" }
        launch()
        tap("Settings")
        tap("About")
        tap("हिन्दी")
        show("ऐप की भाषा")
        translated("ऐप की भाषा", "hi")
        screenshot("settings-hindi")
        // The same framework path used by Settings -> Apps -> CallScribe -> Language.
        shell("cmd locale set-app-locales ${context.packageName} --locales en")
        show("App language")
        translated("App language", "en")
        screenshot("system-english")
        shell("cmd locale set-app-locales ${context.packageName} --locales hi")
        show("ऐप की भाषा")
        translated("ऐप की भाषा", "hi")
        tap("English")
        translated("App language", "en")
        shell("cmd locale set-app-locales ${context.packageName}")
        val followsHindi = manager.systemLocales[0].language == "hi"
        show(if (followsHindi) "ऐप की भाषा" else "App language")
        assertTrue(manager.applicationLocales.isEmpty)
        assertEquals("", settings.uiLanguage)
        selected("English", !followsHindi)
        selected("हिन्दी", followsHindi)
    }

    @Test fun prepareHindiForColdRestart() {
        emulatorOnly()
        val backup = context.getSharedPreferences("language-test-state", Context.MODE_PRIVATE)
        check(!backup.contains("complete")) { "Restore the previous language test's wizard state first" }
        check(backup.edit().putBoolean("complete", settings.onboardingComplete).putInt("step", settings.setupStep).commit())
        settings.onboardingComplete = false
        settings.setupStep = 0
        instrumentation.runOnMainSync { settings.uiLanguage = "en" }
        launch()
        tap("हिन्दी")
        translated("ऐप की भाषा", "hi")
    }

    @Test fun coldRestartRetainsHindiAndTheSelectedRadio() {
        emulatorOnly()
        assertEquals("hi", settings.uiLanguage)
        launch()
        translated("ऐप की भाषा", "hi")
        screenshot("cold-restart")
    }

    @Test fun restoreWizardAfterColdRestart() {
        emulatorOnly()
        val backup = context.getSharedPreferences("language-test-state", Context.MODE_PRIVATE)
        if (backup.contains("complete")) {
            settings.onboardingComplete = backup.getBoolean("complete", false)
            settings.setupStep = backup.getInt("step", 0)
            check(backup.edit().clear().commit())
        }
    }
}
