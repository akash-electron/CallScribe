package com.callscribe.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingRulesTest {
    private val known = CallerIdentity(number = "+91 98765 43210", name = "Akash")
    private val unknown = CallerIdentity()

    @Test fun normalizesIndianNumbersAndInternationalFormats() {
        assertEquals("+919876543210", PhoneNumbers.normalize("9876543210"))
        assertEquals("+919876543210", PhoneNumbers.normalize("09876543210"))
        assertEquals("+919876543210", PhoneNumbers.normalize("+91 98765-43210"))
        assertEquals("+14155552671", PhoneNumbers.normalize("001 415 555 2671"))
        assertEquals("+442079460018", PhoneNumbers.normalize("+44 (20) 7946-0018"))
        assertNull(PhoneNumbers.normalize("not a number"))
        assertNull(PhoneNumbers.normalize("Akash 9876543210"))
    }

    @Test fun matchingAndUnknownDefaultsCoverEveryModeAndApp() {
        val entry = ContactRule("1", name = "  AKASH  ", number = "09876543210")
        for (app in CallApp.entries) {
            for ((mode, matched, unmatched) in listOf(
                Triple(RuleMode.EVERYONE, RuleDecision.RECORD, RuleDecision.RECORD),
                Triple(RuleMode.BLOCKLIST, RuleDecision.SKIP, RuleDecision.RECORD),
                Triple(RuleMode.ALLOWLIST, RuleDecision.RECORD, RuleDecision.SKIP),
                Triple(RuleMode.ASK, RuleDecision.ASK, RuleDecision.ASK))) {
                val rules = RecordingRules(mode = mode, entries = listOf(entry))
                assertEquals(matched, rules.decide(known, app))
                assertEquals(unmatched, rules.decide(CallerIdentity(number = "+14155552671", name = "Alice"), app))
                assertEquals(unmatched, rules.decide(unknown, app))
                assertEquals(RuleDecision.SKIP, rules.copy(recordUnknown = false).decide(unknown, app))
            }
            if (app != CallApp.PHONE) assertTrue(entry.matches(CallerIdentity(name = "akash"), app))
        }
        assertEquals("Unknown caller", CallerIdentity(name = "Unknown").label)
    }

    @Test fun askTimeoutBoundsAndExplicitChoices() {
        val rules = RecordingRules(mode = RuleMode.ASK)
        assertEquals(10, rules.askSeconds)
        assertEquals(RuleDecision.ASK, rules.afterAsk(9_999))
        assertEquals(RuleDecision.SKIP, rules.afterAsk(10_000))
        assertEquals(RuleDecision.RECORD, rules.afterAsk(0, RuleDecision.RECORD))
        assertEquals(RuleDecision.SKIP, rules.afterAsk(20_000, RuleDecision.SKIP))
        assertEquals(RuleDecision.SKIP, rules.copy(askSeconds = 0).afterAsk(1_000))
        assertEquals(RuleDecision.SKIP, rules.copy(askSeconds = 999).afterAsk(120_000))
    }

    @Test fun retentionIsOffByDefaultAndExpiresOnlyOldAudio() {
        val day = 86_400_000L
        assertEquals(false, AudioRetention.expired(0, 0, day * 100))
        assertEquals(false, AudioRetention.expired(day + 1, 1, day * 2))
        assertTrue(AudioRetention.expired(day, 1, day * 2))
    }

    @Test fun selectedPackagesIncludeOnlySelectedAppsAndNeverAllApps() {
        assertEquals(setOf("org.telegram.messenger"), CallApp.selectedPackages(setOf(CallApp.TELEGRAM)))
        assertTrue(CallApp.selectedPackages(emptySet()).isNotEmpty())
        assertTrue("com.oem.dialer" in CallApp.selectedPackages(setOf(CallApp.PHONE), "com.oem.dialer"))
        assertEquals(false, "com.oem.dialer" in CallApp.selectedPackages(setOf(CallApp.SIGNAL), "com.oem.dialer"))
    }

    @Test fun modesMatchPhoneNumbersAndVoipNames() {
        val entry = ContactRule("1", name = "Akash", number = "+919876543210")
        assertEquals(RuleDecision.RECORD, RecordingRules(RuleMode.EVERYONE, entries = listOf(entry)).decide(unknown, CallApp.PHONE))
        assertEquals(RuleDecision.SKIP, RecordingRules(RuleMode.BLOCKLIST, entries = listOf(entry)).decide(known, CallApp.PHONE))
        assertEquals(RuleDecision.RECORD, RecordingRules(RuleMode.ALLOWLIST, entries = listOf(entry)).decide(known, CallApp.PHONE))
        assertEquals(RuleDecision.RECORD, RecordingRules(RuleMode.ALLOWLIST, entries = listOf(entry)).decide(CallerIdentity(name = "Akash"), CallApp.WHATSAPP))
        assertEquals(RuleDecision.SKIP, RecordingRules(RuleMode.ALLOWLIST, entries = listOf(entry)).decide(CallerIdentity(name = "Akash"), CallApp.PHONE))
    }

    @Test fun unknownSettingAndAskDefaultAreEnforced() {
        val rules = RecordingRules(RuleMode.EVERYONE, recordUnknown = false)
        assertEquals(RuleDecision.SKIP, rules.decide(unknown, CallApp.WHATSAPP))
        val ask = RecordingRules(RuleMode.ASK, askSeconds = 10, askDefault = RuleDecision.RECORD)
        assertEquals(RuleDecision.ASK, ask.decide(known, CallApp.WHATSAPP))
        assertEquals(RuleDecision.RECORD, ask.afterAsk(10_000))
        assertEquals(RuleDecision.SKIP, ask.afterAsk(0, RuleDecision.SKIP))
        assertTrue(unknown.isUnknown)
        for (label in listOf("Unknown number", "Private caller", "No caller ID", "Restricted", "Unavailable")) {
            val caller = CallerIdentity(name = label)
            assertTrue(caller.isUnknown)
            assertEquals("Unknown caller", caller.label)
            assertEquals(RuleDecision.SKIP, rules.decide(caller, CallApp.SIGNAL))
        }
    }
}
