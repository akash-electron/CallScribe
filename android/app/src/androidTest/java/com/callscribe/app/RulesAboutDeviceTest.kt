package com.callscribe.app

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.ContactsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.Until
import com.callscribe.app.core.RecordingRules
import com.callscribe.app.core.RuleMode
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.ThemeMode
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Emulator only. Settings and system display preferences are restored; only owned contact fixtures are removed. */
@RunWith(AndroidJUnit4::class)
class RulesAboutDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val device = UiDevice.getInstance(instrumentation)
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun show(selector: BySelector): UiObject2 {
        device.waitForIdle()
        repeat(14) {
            try {
                val found = device.wait(Until.findObject(selector), 400)
                if (found != null && found.visibleBounds.height() > 12) return found
            } catch (_: StaleObjectException) { device.waitForIdle(); return@repeat }
            device.swipe(device.displayWidth / 2, device.displayHeight * 4 / 5, device.displayWidth / 2, device.displayHeight / 3, 18)
        }
        fail("Visible control: $selector")
        error("Unreachable")
    }
    private fun tap(selector: BySelector) {
        repeat(5) {
            try {
                var target = show(selector)
                if (target.visibleBounds.bottom > device.displayHeight * 9 / 10) {
                    device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 2, 18)
                    target = show(selector)
                }
                while (!target.isClickable && target.parent != null) target = target.parent
                target.click(); device.waitForIdle()
                return
            } catch (_: StaleObjectException) { device.waitForIdle() }
        }
        fail("Stable control: $selector")
    }
    private fun tap(text: String) = tap(By.text(text))
    private fun capture(name: String) {
        device.waitForIdle()
        // Accessibility can settle before the next rendered frame / text-field label transition.
        android.os.SystemClock.sleep(350)
        assertTrue(device.takeScreenshot(File(context.getExternalFilesDir(null), "$name.png")))
        device.dumpWindowHierarchy(File(context.getExternalFilesDir(null), "$name.xml"))
    }
    private fun top() {
        repeat(8) { device.swipe(device.displayWidth / 2, device.displayHeight / 3, device.displayWidth / 2, device.displayHeight * 4 / 5, 12) }
        device.waitForIdle()
    }
    private fun launch() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        device.waitForIdle()
    }
    private fun contactFixture(): Uri {
        automation.adoptShellPermissionIdentity(Manifest.permission.WRITE_CONTACTS)
        try {
            val fixture = context.contentResolver.insert(ContactsContract.RawContacts.CONTENT_URI, ContentValues().apply {
                putNull(ContactsContract.RawContacts.ACCOUNT_NAME); putNull(ContactsContract.RawContacts.ACCOUNT_TYPE)
            })!!
            val rawId = fixture.lastPathSegment!!.toLong()
            context.contentResolver.insert(ContactsContract.Data.CONTENT_URI, ContentValues().apply {
                put(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                put(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, "Rules QA Priya")
            })
            context.contentResolver.insert(ContactsContract.Data.CONTENT_URI, ContentValues().apply {
                put(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                put(ContactsContract.CommonDataKinds.Phone.NUMBER, "+91 98765 43211")
                put(ContactsContract.CommonDataKinds.Phone.TYPE, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
            })
            return fixture
        } finally { automation.dropShellPermissionIdentity() }
    }
    private fun manual(list: String, name: String, number: String) {
        tap(By.desc("Enter number · $list"))
        show(By.text("Add name or number"))
        val fields = device.findObjects(By.clazz("android.widget.EditText"))
        assertEquals(2, fields.size)
        fields[0].text = name; fields[1].text = number
        tap("Add rule")
    }
    private fun awaitRules(predicate: () -> Boolean) {
        val deadline = System.nanoTime() + 8_000_000_000L
        while (!predicate() && System.nanoTime() < deadline) {
            device.waitForIdle()
            Thread.sleep(25)
        }
        assertTrue("Rule write finished", predicate())
    }

    @Test fun rulesPickerManualBothModesPersistenceAndAboutWithoutAnAccount() {
        assertEquals("Emulator only", "1", shell("getprop ro.kernel.qemu"))
        assertTrue(context.packageName.endsWith(".dev"))
        assertEquals("Run with contacts access revoked to prove the picker grant", PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.READ_CONTACTS))
        val settings = AppSettings(context)
        val oldRules = settings.rules
        val oldTheme = settings.themeMode
        val oldComplete = settings.onboardingComplete
        val oldLanguage = settings.uiLanguage
        val oldAnimator = shell("settings get global animator_duration_scale")
        val oldTransition = shell("settings get global transition_animation_scale")
        val oldFont = shell("settings get system font_scale")
        var fixture: Uri? = null
        try {
            fixture = contactFixture()
            shell("settings put global animator_duration_scale 0")
            shell("settings put global transition_animation_scale 0")
            shell("settings put system font_scale 1.0")
            settings.rules = RecordingRules()
            settings.onboardingComplete = true
            settings.themeMode = ThemeMode.LIGHT
            instrumentation.runOnMainSync { settings.uiLanguage = "en" }
            launch()
            tap("Settings")
            tap("Recording rules")
            show(By.text("Record all calls"))
            capture("v2-rules-all")
            assertFalse(device.hasObject(By.text("Search phone contacts")))
            manual("Never record", "Rules QA Manual", "09876543210")
            assertEquals("+919876543210", settings.rules.neverRecord.single().number)
            top()
            tap(By.desc("Pick contact · Never record"))
            show(By.text("Rules QA Priya"))
            capture("v2-rules-picker")
            tap("Rules QA Priya")
            show(By.text("Record all calls"))
            awaitRules { settings.rules.neverRecord.size == 2 }
            assertEquals(2, settings.rules.neverRecord.size)
            assertEquals("+919876543211", settings.rules.neverRecord.last().number)
            assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.READ_CONTACTS))
            capture("v2-rules-never")
            manual("Always record", "Rules QA Alice", "+14155552671")
            assertEquals(1, settings.rules.alwaysRecord.size)
            top()
            tap("Record only selected contacts")
            assertEquals(RuleMode.ALLOWLIST, settings.rules.mode)
            capture("v2-rules-selected")
            device.pressBack()
            assertTrue(device.wait(Until.gone(By.text("Record all calls")), 5_000))
            tap("Recording rules")
            assertEquals(RuleMode.ALLOWLIST, AppSettings(context).rules.mode)
            assertEquals(2, AppSettings(context).rules.neverRecord.size)
            assertEquals(1, AppSettings(context).rules.alwaysRecord.size)
            tap("Record all calls")
            assertEquals(1, settings.rules.alwaysRecord.size)
            device.pressBack()
            assertTrue(device.wait(Until.gone(By.text("Record all calls")), 5_000))
            tap("About")
            show(By.text(context.getString(R.string.about_credit)))
            show(By.text("Star on GitHub"))
            show(By.text("Follow"))
            capture("v2-about")
            tap("Check for updates")
            show(By.text("Check now"))
            device.pressBack()
            assertTrue(device.wait(Until.gone(By.text("Check now")), 5_000))
            tap("Open-source licences")
            show(By.textContains("Apache License"))
            capture("v2-about-licences")
            tap("Close")
            show(By.text("Everything stays on your phone"))
            capture("v2-about-privacy")
            settings.themeMode = ThemeMode.DARK
            top()
            capture("v2-about-dark")
            device.pressBack()
            assertTrue(device.wait(Until.gone(By.text("Star on GitHub")), 5_000))
            tap("Recording rules")
            show(By.text("Record all calls"))
            capture("v2-rules-dark")
            shell("settings put system font_scale 2.0")
            device.setOrientationLeft()
            show(By.text("Record only selected contacts"))
            capture("v2-rules-landscape-large-text")
            device.setOrientationNatural()
            show(By.text("NEVER RECORD"))
            capture("v2-rules-large-text")
        } catch (failure: Throwable) { capture("v2-rules-failure"); throw failure }
        finally {
            automation.dropShellPermissionIdentity()
            if (fixture != null) {
                automation.adoptShellPermissionIdentity(Manifest.permission.WRITE_CONTACTS)
                context.contentResolver.delete(fixture, null, null)
                automation.dropShellPermissionIdentity()
            }
            settings.rules = oldRules
            settings.themeMode = oldTheme
            settings.onboardingComplete = oldComplete
            instrumentation.runOnMainSync { settings.uiLanguage = oldLanguage }
            shell("settings put global animator_duration_scale $oldAnimator")
            shell("settings put global transition_animation_scale $oldTransition")
            shell("settings put system font_scale $oldFont")
            device.setOrientationNatural(); device.unfreezeRotation()
        }
    }

    @Test fun grantedContactsShowsSearchAndSupportsAddingAndRemovingAResult() {
        assertEquals("Emulator only", "1", shell("getprop ro.kernel.qemu"))
        assertTrue(context.packageName.endsWith(".dev"))
        org.junit.Assume.assumeTrue(context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED)
        val settings = AppSettings(context)
        val oldRules = settings.rules
        val oldComplete = settings.onboardingComplete
        val oldTheme = settings.themeMode
        val oldLanguage = settings.uiLanguage
        val fixture = contactFixture()
        try {
            settings.rules = RecordingRules()
            settings.onboardingComplete = true
            settings.themeMode = ThemeMode.LIGHT
            instrumentation.runOnMainSync { settings.uiLanguage = "en" }
            launch()
            tap("Settings"); tap("Recording rules")
            tap(By.desc("Search phone contacts · Never record"))
            val search = show(By.clazz("android.widget.EditText"))
            search.text = "Rules QA Priya"
            val result = By.text("Rules QA Priya").clazz("android.widget.TextView")
            show(result)
            capture("v2-rules-search")
            tap(result)
            awaitRules { settings.rules.neverRecord.size == 1 }
            assertEquals("+919876543211", settings.rules.neverRecord.single().number)
            tap(By.desc("Remove Rules QA Priya"))
            assertTrue(settings.rules.neverRecord.isEmpty())
            capture("v2-rules-removed")
        } catch (failure: Throwable) { capture("v2-rules-search-failure"); throw failure }
        finally {
            automation.adoptShellPermissionIdentity(Manifest.permission.WRITE_CONTACTS)
            context.contentResolver.delete(fixture, null, null)
            automation.dropShellPermissionIdentity()
            settings.rules = oldRules
            settings.onboardingComplete = oldComplete
            settings.themeMode = oldTheme
            instrumentation.runOnMainSync { settings.uiLanguage = oldLanguage }
        }
    }
}
