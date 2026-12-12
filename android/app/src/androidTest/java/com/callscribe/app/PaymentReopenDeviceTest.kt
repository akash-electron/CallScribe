package com.callscribe.app

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.ThemeMode
import com.callscribe.app.payments.PaymentReopenActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

/** Emulator-only UI check. Restores private settings and display preferences; never opens a payment app. */
@RunWith(AndroidJUnit4::class)
class PaymentReopenDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun show(text: String): androidx.test.uiautomator.UiObject2 {
        for (attempt in 0..7) {
            device.waitForIdle()
            val target = device.wait(Until.findObject(By.text(text)), 700)
            if (target != null && target.visibleBounds.height() > 20 && target.visibleBounds.centerY() in device.displayHeight / 4..device.displayHeight * 3 / 4) return target
            if (target != null && target.visibleBounds.centerY() < device.displayHeight / 4)
                device.swipe(device.displayWidth / 2, device.displayHeight / 3, device.displayWidth / 2, device.displayHeight * 2 / 3, 16)
            else device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 3, 16)
        }
        device.dumpWindowHierarchy(File(context.getExternalFilesDir(null), "pay-picker-failure.xml"))
        device.takeScreenshot(File(context.getExternalFilesDir(null), "pay-picker-failure.png"))
        error("Visible control: $text; activity=${device.currentPackageName}")
    }

    private fun tap(text: String) {
        var target = show(text)
        while (!target.isClickable && target.parent != null) target = target.parent
        target.click()
        device.waitForIdle()
    }

    @Test fun homeReopenAndInstalledPickerWorkInBothLanguagesThemesAndLargeText() {
        assertEquals("Emulator only", "1", shell("getprop ro.kernel.qemu"))
        assertTrue(context.packageName.endsWith(".dev"))
        val settings = AppSettings(context)
        val oldPaused = settings.whatsAppPaymentPaused
        val oldPackage = settings.lastPaymentPackage
        val oldPicks = settings.paymentAppPicks
        val oldTheme = settings.themeMode
        val oldLanguage = settings.uiLanguage
        val oldComplete = settings.onboardingComplete
        val oldFont = shell("settings get system font_scale")
        val oldAnimation = shell("settings get global animator_duration_scale")
        try {
            settings.whatsAppPaymentPaused = true
            settings.lastPaymentPackage = null
            settings.paymentAppPicks = emptySet()
            settings.onboardingComplete = true
            for ((theme, language) in listOf(ThemeMode.LIGHT to "en", ThemeMode.DARK to "hi")) {
                settings.themeMode = theme
                instrumentation.runOnMainSync { settings.uiLanguage = language }
                shell("settings put system font_scale ${if (language == "hi") "2.0" else "1.0"}")
                shell("settings put global animator_duration_scale ${if (language == "hi") "0" else "1"}")
                val labels = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) })
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                tap(labels.getString(R.string.payment_choose_app))
                show(labels.getString(R.string.payment_add_app))
                device.waitForIdle()
                assertTrue(device.takeScreenshot(File(context.getExternalFilesDir(null), "pay-picker-${theme.name.lowercase()}.png")))
                show(labels.getString(R.string.payment_reopen_tip))
                // A saved custom launcher appears without launching it or changing another app's task.
                val custom = "com.android.settings"
                settings.paymentAppPicks = setOf(custom)
                context.startActivity(Intent(context, PaymentReopenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                val label = context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(custom, 0)).toString()
                show(labels.getString(R.string.payment_open_again, label))
                tap(labels.getString(R.string.payment_add_app))
                device.waitForIdle()
                assertNotEquals("Android's launcher picker must open", context.packageName, device.currentPackageName)
                device.pressBack()
                settings.paymentAppPicks = emptySet()
            }
        } finally {
            device.pressBack()
            settings.whatsAppPaymentPaused = oldPaused
            settings.lastPaymentPackage = oldPackage
            settings.paymentAppPicks = oldPicks
            settings.onboardingComplete = oldComplete
            settings.themeMode = oldTheme
            instrumentation.runOnMainSync { settings.uiLanguage = oldLanguage }
            shell("settings put system font_scale $oldFont")
            shell("settings put global animator_duration_scale $oldAnimation")
        }
    }
}
