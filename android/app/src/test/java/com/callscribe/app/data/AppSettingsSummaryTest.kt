package com.callscribe.app.data

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import com.callscribe.app.core.AutoSummaryMode
import com.callscribe.app.core.AutoSummaryRules
import com.callscribe.app.core.DesktopPairing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class AppSettingsSummaryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val desktop = DesktopPairing.manual("localhost:8765", "test-token", "ab".repeat(32))
    private lateinit var prefs: SharedPreferences

    @Before fun isolateSettings() {
        prefs = context.getSharedPreferences("summary-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val cache = field.get(null) as MutableMap<String, SharedPreferences>
        cache["settings"] = prefs
    }

    @Test fun upgradeWithPairingMigratesOnce() {
        AppSettings(context).apply {
            desktopAddress = desktop.address
            token = desktop.token
            fingerprint = desktop.sha256
        }
        val upgraded = AppSettings(context)
        assertEquals(AutoSummaryMode.ALL, upgraded.autoSummary.mode)
        assertEquals(SummaryEngine.DESKTOP, upgraded.summaryEngine)
        upgraded.autoSummary = AutoSummaryRules(AutoSummaryMode.OFF)
        assertEquals(AutoSummaryMode.OFF, AppSettings(context).autoSummary.mode)
    }

    @Test fun freshInstallLeavesBothKeysUnset() {
        val settings = AppSettings(context)
        assertEquals(AutoSummaryMode.OFF, settings.autoSummary.mode)
        assertEquals(SummaryEngine.OFFLINE, settings.summaryEngine)
        assertFalse(prefs.contains("autoSummary"))
        assertFalse(prefs.contains("summaryEngine"))
    }

    @Test fun explicitOffPreventsEngineDefault() {
        val settings = AppSettings(context)
        settings.autoSummary = AutoSummaryRules(AutoSummaryMode.OFF)
        settings.savePairing(desktop)
        assertEquals(AutoSummaryMode.OFF, AppSettings(context).autoSummary.mode)
        assertFalse(prefs.contains("summaryEngine"))
    }

    @Test fun explicitOfflinePreventsModeDefault() {
        val settings = AppSettings(context)
        settings.summaryEngine = SummaryEngine.OFFLINE
        settings.savePairing(desktop)
        assertEquals(SummaryEngine.OFFLINE, AppSettings(context).summaryEngine)
        assertFalse(prefs.contains("autoSummary"))
    }

    @Test fun firstPairingSetsBothDefaultsImmediately() {
        val settings = AppSettings(context)
        settings.savePairing(desktop)
        assertEquals(AutoSummaryMode.ALL, settings.autoSummary.mode)
        assertEquals(SummaryEngine.DESKTOP, settings.summaryEngine)
    }
}
