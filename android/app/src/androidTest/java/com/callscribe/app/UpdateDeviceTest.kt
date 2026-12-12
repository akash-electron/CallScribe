package com.callscribe.app

import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiScrollable
import androidx.test.uiautomator.UiSelector
import androidx.test.uiautomator.Until
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.updates.AndroidRelease
import com.callscribe.app.updates.UpdateActivityGuard
import com.callscribe.app.updates.UpdateInstallActivity
import com.callscribe.app.updates.UpdateInstaller
import com.callscribe.app.updates.UpdateNotifications
import com.callscribe.app.updates.UpdatePolicy
import com.callscribe.app.updates.UpdateScheduler
import com.callscribe.app.updates.UpdateStatus
import com.callscribe.app.updates.UpdateStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/** Emulator-only UI/PackageManager/PackageInstaller check. Never accepts the system Install dialog. */
@RunWith(AndroidJUnit4::class)
class UpdateDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val automation = instrumentation.getUiAutomation(android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private val device = UiDevice.getInstance(instrumentation)
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun launchSettings() {
        device.pressHome()
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertTrue(device.wait(Until.hasObject(By.text("Settings")), 10_000))
        device.waitForIdle()
        (device.findObject(By.desc("Settings")) ?: device.findObject(By.text("Settings"))).click()
        device.waitForIdle()
        UiScrollable(UiSelector().scrollable(true)).scrollTextIntoView("Updates")
        device.findObject(By.text("Updates")).click()
        device.waitForIdle()
        alignUpdates()
    }

    private fun alignUpdates() {
        UiScrollable(UiSelector().scrollable(true)).scrollToBeginning(10)
        repeat(15) {
            val heading = device.findObject(By.text("Updates"))
            val target = device.displayHeight * 13 / 100
            val distance = (heading?.visibleBounds?.top?.minus(target) ?: (device.displayHeight / 6))
                .coerceIn(-device.displayHeight / 6, device.displayHeight / 6)
            if (heading != null && kotlin.math.abs(distance) < 80 && device.hasObject(By.text("Check now"))) return
            val start = device.displayHeight / 2
            val end = (start - distance).coerceIn(device.displayHeight / 6, device.displayHeight * 4 / 5)
            device.swipe(device.displayWidth / 2, start, device.displayWidth / 2, end, 100)
            device.waitForIdle()
        }
        assertTrue("Screenshot must include the Updates heading", device.hasObject(By.text("Updates")))
        assertTrue("Screenshot must include Check now", device.hasObject(By.text("Check now")))
    }

    @Test fun settingsAndSystemConsentAreVisibleAndPendingInstallIsAbandonedForACall() {
        assertEquals("Emulator only", "1", shell("getprop ro.kernel.qemu"))
        assertTrue(context.packageName.endsWith(".dev"))
        assertFalse("Finish any emulator recording before this check", UpdateActivityGuard.busy(context))
        val settings = AppSettings(context)
        val oldLanguage = settings.uiLanguage
        val oldTheme = settings.darkTheme
        val oldComplete = settings.onboardingComplete
        val oldAutomatic = settings.autoUpdateCheck
        val store = UpdateStore(context)
        // Recover only this test's fixture if a prior instrumentation process was interrupted.
        if (store.release?.notes == "Emulator fixture") {
            if (store.installSession >= 0) {
                context.packageManager.packageInstaller.abandonSession(store.installSession)
                UpdateInstaller.clearSession(context)
            }
            store.verifiedSha = ""
            store.apk.delete()
            store.offered = false
        }
        assertFalse("Preserve an existing downloaded update", store.apk.exists())
        assertTrue("scripts/verify_v014_update.py grants the app-op before starting instrumentation",
            context.packageManager.canRequestPackageInstalls())
        try {
            settings.uiLanguage = "en"
            settings.onboardingComplete = true
            settings.darkTheme = false
            launchSettings()
            device.findObject(By.text("Check now")).click()
            val deadline = System.currentTimeMillis() + 30_000
            while (store.status in setOf(UpdateStatus.QUEUED, UpdateStatus.CHECKING) && System.currentTimeMillis() < deadline) Thread.sleep(100)
            assertNotEquals(UpdateStatus.CHECK_FAILED, store.status)
            assertNotNull("Manual GitHub check must show the actual latest release", store.release)
            // Align the update section in view, below the app bar.
            alignUpdates()
            device.waitForIdle()
            assertTrue(device.takeScreenshot(File(context.getExternalFilesDir(null), "v014-update.png")))
            val savedRelease = store.release
            val savedOffered = store.offered
            val savedStatus = store.status
            // An installed, signed debug APK is a real local fixture; nothing is downloaded or installed here.
            try {
                val source = File(context.applicationInfo.sourceDir)
                store.directory.mkdirs()
                source.copyTo(store.apk)
                val digest = MessageDigest.getInstance("SHA-256")
                store.apk.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
                }
                store.release = AndroidRelease("v99.0.0", "Emulator fixture", store.apk.length())
                store.offered = true
                store.verifiedSha = digest.digest().joinToString("") { "%02x".format(it) }
                store.status = UpdateStatus.READY
                UpdateInstaller.verifyArchive(context, store.apk)
                assertThrows(IllegalStateException::class.java) { UpdateInstaller.verifyArchive(context, File(context.cacheDir, "missing.apk")) }
                context.startActivity(Intent(context, UpdateInstallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                assertTrue("Android must show a system confirmation before changing the app",
                    device.wait(Until.hasObject(By.text(java.util.regex.Pattern.compile("(?i)Update|Install"))), 20_000))
                assertTrue("A PackageInstaller session must be pending", store.installSession >= 0)
                assertNotNull(context.packageManager.packageInstaller.getSessionInfo(store.installSession))
                assertTrue(device.takeScreenshot(File(context.getExternalFilesDir(null), "v014-update-installer.png")))
                val session = store.installSession
                instrumentation.runOnMainSync { UpdateInstaller.deferForCall(context) }
                val abandonedBy = System.currentTimeMillis() + 5_000
                while (context.packageManager.packageInstaller.getSessionInfo(session) != null && System.currentTimeMillis() < abandonedBy) Thread.sleep(50)
                assertNull("Starting a call must abandon the pending installer", context.packageManager.packageInstaller.getSessionInfo(session))
                assertEquals(-1, store.installSession)
                assertTrue("Verified update stays available after the call", store.ready)
                device.pressBack()
            } finally {
                UpdateNotifications.cancel(context)
                androidx.work.WorkManager.getInstance(context).cancelUniqueWork("release-update-ready").result.get()
                store.verifiedSha = ""
                store.apk.delete()
                store.release = savedRelease
                store.offered = savedOffered
                store.status = savedStatus
            }
        } finally {
            if (store.installSession >= 0) instrumentation.runOnMainSync { UpdateInstaller.deferForCall(context) }
            if (oldLanguage.isNotBlank()) settings.uiLanguage = oldLanguage
            else SecureStorage.preferences(context, "settings").edit().remove("uiLanguage").commit()
            settings.darkTheme = oldTheme
            settings.onboardingComplete = oldComplete
            settings.autoUpdateCheck = oldAutomatic
            UpdateScheduler.schedule(context)
        }
    }
}
