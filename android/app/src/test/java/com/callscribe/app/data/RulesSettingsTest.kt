package com.callscribe.app.data

import android.app.Application
import android.content.Context
import com.callscribe.app.core.*
import org.junit.Assert.*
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
class RulesSettingsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = SecureStorage.preferences(context, "settings")

    @Before fun isolate() {
        @Suppress("UNCHECKED_CAST")
        val cache = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }.get(null) as MutableMap<String, android.content.SharedPreferences>
        cache["settings"] = context.getSharedPreferences("rules-settings-test", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
    }

    @Test fun defaultAndBothListsSurviveReopeningAndModeSwitches() {
        val settings = AppSettings(context)
        assertEquals(RuleMode.EVERYONE, settings.rules.mode)
        val never = ContactRule("never", "Priya", "+919876543210")
        val always = ContactRule("always", "Alice", "+14155552671")
        val rules = RecordingRules(neverRecord = listOf(never), alwaysRecord = listOf(always))
        settings.rules = rules
        assertEquals(rules, AppSettings(context).rules)
        settings.rules = settings.rules.copy(mode = RuleMode.ALLOWLIST)
        assertEquals(rules.copy(mode = RuleMode.ALLOWLIST), AppSettings(context).rules)
        settings.rules = settings.rules.copy(mode = RuleMode.EVERYONE)
        assertEquals(rules, AppSettings(context).rules)
    }

    @Test fun legacyListsMigrateToTheCorrectIndependentListWithoutChangingDecisions() {
        for (mode in listOf("BLOCKLIST", "ALLOWLIST")) {
            prefs.edit().putString("rules", """{"mode":"$mode","entries":[{"id":"old","name":"Priya","number":"09876543210"}]}""").commit()
            val settings = AppSettings(context)
            val rules = settings.rules
            assertEquals(if (mode == "BLOCKLIST") RuleMode.EVERYONE else RuleMode.ALLOWLIST, rules.mode)
            assertEquals(1, if (mode == "BLOCKLIST") rules.neverRecord.size else rules.alwaysRecord.size)
            assertEquals(if (mode == "BLOCKLIST") RuleDecision.SKIP else RuleDecision.RECORD,
                rules.decide(CallerIdentity(name = "Priya"), CallApp.WHATSAPP))
            settings.rules = rules
            assertEquals(rules, AppSettings(context).rules)
        }
    }

    @Test fun upgradeRetainsAskConsentAndUnknownPreference() {
        prefs.edit().putString("rules", """{"mode":"ASK","unknown":false,"seconds":15,"default":"SKIP"}""").commit()
        val settings = AppSettings(context)
        assertEquals(RuleMode.ASK, settings.rules.mode)
        assertFalse(settings.rules.recordUnknown)
        assertEquals(15, settings.rules.askSeconds)
        settings.rules = settings.rules
        assertEquals(RuleDecision.ASK, AppSettings(context).rules.decide(CallerIdentity(name = "Priya"), CallApp.WHATSAPP))
    }
}
