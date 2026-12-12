package com.callscribe.app.payments

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.SecureStorage
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class PaymentAppsTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val settings get() = AppSettings(context)

    @Before fun isolate() {
        @Suppress("UNCHECKED_CAST")
        val prefs = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }.get(null) as MutableMap<String, android.content.SharedPreferences>
        prefs["settings"] = context.getSharedPreferences("payment-apps", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
    }

    private fun install(packageName: String, label: String) {
        val application = ApplicationInfo().apply { this.packageName = packageName; nonLocalizedLabel = label; enabled = true }
        val activity = ActivityInfo().apply { this.packageName = packageName; name = "$packageName.Main"; applicationInfo = application; exported = true; enabled = true }
        shadowOf(context.packageManager).installPackage(PackageInfo().apply { this.packageName = packageName; applicationInfo = application; activities = arrayOf(activity) })
        shadowOf(context.packageManager).addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName),
            ResolveInfo().apply { activityInfo = activity })
    }

    @Test fun restartingLauncherKeepsItsComponentAndRequiresBothFreshTaskFlagsWithoutMutatingIt() {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName("com.phonepe.app", "com.phonepe.app.Main")).addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        val restart = PaymentApps.restartIntent(launcher)
        val required = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        assertEquals(required, restart.flags and required)
        assertEquals(0, launcher.flags and required)
        assertEquals(launcher.component, restart.component)
        assertEquals(launcher.categories, restart.categories)
    }

    @Test fun pickerOnlyIncludesInstalledKnownAppsAndExplicitUserPicks() {
        install("com.phonepe.app", "PhonePe")
        install("example.payment", "My bank")
        install("example.unrelated", "Other app")
        assertEquals(listOf("com.phonepe.app"), PaymentApps.installed(context).map { it.packageName })
        assertTrue(PaymentApps.pick(context, "example.payment"))
        assertEquals(setOf("com.phonepe.app", "example.payment"), PaymentApps.installed(context).map { it.packageName }.toSet())
        assertFalse(PaymentApps.pick(context, "example.missing"))
        PaymentApps.foreground(context, "example.payment")
        PaymentApps.rememberPausedApp(context)
        assertEquals("example.payment", PaymentApps.selected(context)?.packageName)
        PaymentApps.foreground(context, "example.unrelated")
        PaymentApps.rememberPausedApp(context)
        assertNull(PaymentApps.selected(context))
    }

    @Test fun pauseEventSelectsOnlyAnInstalledPaymentAppAndReopenNeedsAnExplicitPause() {
        install("com.phonepe.app", "PhonePe")
        install("example.unrelated", "Other app")
        PaymentApps.rememberPausedApp(context, "example.unrelated")
        assertNull(PaymentApps.selected(context))
        PaymentApps.rememberPausedApp(context, "com.phonepe.app")
        assertEquals("com.phonepe.app", PaymentApps.selected(context)?.packageName)
        assertFalse(PaymentApps.reopen(context, "com.phonepe.app"))
        settings.whatsAppPaymentPaused = true
        assertTrue(PaymentApps.reopen(context, "com.phonepe.app"))
        val started = shadowOf(context).nextStartedActivity
        assertEquals("com.phonepe.app", started.component?.packageName)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK,
            started.flags and (Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        assertFalse(PaymentApps.reopen(context, "example.unrelated"))
    }
}
