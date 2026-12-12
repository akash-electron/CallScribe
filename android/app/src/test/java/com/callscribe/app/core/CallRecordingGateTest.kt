package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class CallRecordingGateTest {
    @Test fun voipFirstNameIsRetainedWithoutResettingConsentWhenWindowLabelsChange() {
        val gate = CallRecordingGate()
        val first = gate.observe(CallApp.WHATSAPP, CallerIdentity(name = "Priya"), RecordingRules(), true, 0)
        gate.requestStart(first.app, first.id, RecordingRules(), apps)
        for (name in listOf("Ringing", "घंटी बज रही है", "Other label", "Unknown caller")) {
            val next = gate.observe(first.app, CallerIdentity(name = name, number = "+919876543210"), RecordingRules(), true, 1)
            assertEquals(first.id, next.id)
            assertEquals("Priya", next.caller.name)
            assertEquals("+919876543210", next.caller.number)
            assertTrue(next.startRequested)
        }
    }

    private val caller = CallerIdentity(number = "+919876543210")
    private val apps = CallApp.entries.toSet()
    private val ask = RecordingRules(mode = RuleMode.ASK)

    @Test fun lateExcludedWhatsAppNameRevokesStartedSessionAndCannotRestart() {
        for (app in listOf(CallApp.WHATSAPP, CallApp.WHATSAPP_BUSINESS)) {
            val gate = CallRecordingGate()
            val rules = RecordingRules(neverRecord = listOf(ContactRule("never", name = "Priya")))
            val initial = gate.observe(app, CallerIdentity(), rules, true, 0)
            assertNotNull(gate.requestStart(app, initial.id, rules, apps))
            val identified = gate.observe(app, CallerIdentity(name = " PRIYA "), rules, true, 1)
            assertEquals(initial.id, identified.id)
            assertEquals(RuleDecision.SKIP, identified.decision)
            assertFalse(gate.canStart(app, initial.id, rules, apps))
            assertNull(gate.requestStart(app, initial.id, rules, apps))
            assertEquals(RuleDecision.SKIP, gate.observe(app, CallerIdentity(), rules, true, 2).decision)
        }
    }

    @Test fun selectedModeWaitsForWhatsAppIdentityThenStartsOnlyOnce() {
        val gate = CallRecordingGate()
        val rules = RecordingRules(mode = RuleMode.ALLOWLIST, alwaysRecord = listOf(ContactRule("always", name = "Priya")))
        val call = gate.observe(CallApp.WHATSAPP, CallerIdentity(), rules, true, 0)
        assertNull(gate.requestStart(call.app, call.id, rules, apps))
        gate.observe(call.app, CallerIdentity(name = "Priya"), rules, true, 1)
        assertNotNull(gate.requestStart(call.app, call.id, rules, apps))
        assertNull(gate.requestStart(call.app, call.id, rules, apps))
    }

    @Test fun ringingNeverStartsAudioAndAnswerKeepsTheNumber() {
        val gate = CallRecordingGate()
        val ringing = gate.observe(CallApp.PHONE, caller, RecordingRules(), connected = false, now = 0)
        assertNull(gate.requestStart(CallApp.PHONE, ringing.id, RecordingRules(), apps))
        val answered = gate.observe(CallApp.PHONE, CallerIdentity(), RecordingRules(), connected = true, now = 1_000)
        assertEquals(caller, answered.caller)
        assertEquals(ringing.id, answered.id)
        assertNotNull(gate.requestStart(CallApp.PHONE, answered.id, RecordingRules(), apps))
        assertNull(gate.requestStart(CallApp.PHONE, answered.id, RecordingRules(), apps))
    }

    @Test fun blockedNumberCannotBecomeAnUnknownAllowedCallerOnAnswer() {
        val gate = CallRecordingGate()
        val rules = RecordingRules(mode = RuleMode.BLOCKLIST, entries = listOf(ContactRule("blocked", number = caller.number)))
        gate.observe(CallApp.PHONE, caller, rules, connected = false, now = 0)
        val answered = gate.observe(CallApp.PHONE, CallerIdentity(), rules, connected = true, now = 1)
        assertEquals(RuleDecision.SKIP, answered.decision)
        assertNull(gate.requestStart(CallApp.PHONE, answered.id, rules, apps))
    }

    @Test fun duplicateBroadcastEnrichesCallerWithoutResettingConsent() {
        val gate = CallRecordingGate()
        val first = gate.observe(CallApp.PHONE, CallerIdentity(), ask, connected = false, now = 0)
        val second = gate.observe(CallApp.PHONE, caller, ask, connected = false, now = 5)
        assertEquals(first.id, second.id)
        assertEquals(0L, second.createdAt)
        gate.resolve(CallApp.PHONE, first.id, RuleDecision.SKIP)
        val answer = gate.observe(CallApp.PHONE, CallerIdentity(), ask, connected = true, now = 10)
        assertEquals(RuleDecision.SKIP, answer.decision)
        assertNull(gate.requestStart(CallApp.PHONE, first.id, ask, apps))
    }

    @Test fun askDefaultRecordsIfTimeoutOccursBeforeOrAfterAnswer() {
        for (answerFirst in listOf(false, true)) {
            val gate = CallRecordingGate()
            val rules = ask.copy(askDefault = RuleDecision.RECORD)
            val call = gate.observe(CallApp.PHONE, caller, rules, connected = false, now = 0)
            if (answerFirst) gate.observe(CallApp.PHONE, CallerIdentity(), rules, connected = true, now = 5_000)
            assertEquals(RuleDecision.ASK, gate.expire(CallApp.PHONE, call.id, 9_999)?.decision)
            assertEquals(RuleDecision.RECORD, gate.expire(CallApp.PHONE, call.id, 10_000)?.decision)
            if (!answerFirst) {
                assertNull(gate.requestStart(CallApp.PHONE, call.id, rules, apps))
                gate.observe(CallApp.PHONE, CallerIdentity(), rules, connected = true, now = 11_000)
            }
            assertNotNull(gate.requestStart(CallApp.PHONE, call.id, rules, apps))
        }
    }

    @Test fun outgoingCallAlsoAsksAndSkipDoesNotOpenMicrophone() {
        val gate = CallRecordingGate()
        val call = gate.observe(CallApp.PHONE, CallerIdentity(), ask, connected = true, now = 0)
        assertEquals(RuleDecision.ASK, call.decision)
        assertNull(gate.requestStart(CallApp.PHONE, call.id, ask, apps))
        gate.expire(CallApp.PHONE, call.id, 10_000)
        assertNull(gate.requestStart(CallApp.PHONE, call.id, ask, apps))
    }

    @Test fun choicesAndTimeoutsCannotReviveAnEndedCallOrAReplacement() {
        val gate = CallRecordingGate()
        val old = gate.observe(CallApp.SIGNAL, caller, ask, connected = true, now = 0)
        gate.end(CallApp.SIGNAL)
        assertNull(gate.resolve(CallApp.SIGNAL, old.id, RuleDecision.RECORD))
        assertNull(gate.expire(CallApp.SIGNAL, old.id, 20_000))
        val next = gate.observe(CallApp.SIGNAL, caller, ask, connected = true, now = 30_000)
        assertNotEquals(old.id, next.id)
        assertNull(gate.requestStart(CallApp.SIGNAL, old.id, ask, apps))
        assertFalse(gate.canStart(CallApp.SIGNAL, next.id, ask, apps))
    }

    @Test fun serviceRechecksSelectedAppsAndRulesBeforeOpeningMicrophone() {
        val gate = CallRecordingGate()
        val call = gate.observe(CallApp.WHATSAPP, caller, RecordingRules(), connected = true, now = 0)
        assertNotNull(gate.requestStart(CallApp.WHATSAPP, call.id, RecordingRules(), apps))
        assertTrue(gate.canStart(CallApp.WHATSAPP, call.id, RecordingRules(), apps))
        assertFalse(gate.canStart(CallApp.WHATSAPP, call.id, RecordingRules(), emptySet()))
        assertFalse(gate.canStart(CallApp.WHATSAPP, call.id, RecordingRules(mode = RuleMode.ALLOWLIST), apps))
        gate.end(CallApp.WHATSAPP)
        assertFalse(gate.canStart(CallApp.WHATSAPP, call.id, RecordingRules(), apps))
    }

    @Test fun everyVoipAppHonorsRecordAndSkipWithoutRepeatedPrompts() {
        for (app in CallApp.entries.filter { it != CallApp.PHONE }) {
            val gate = CallRecordingGate()
            val call = gate.observe(app, caller, ask, connected = true, now = 0)
            gate.resolve(app, call.id, RuleDecision.SKIP)
            assertNull(gate.resolve(app, call.id, RuleDecision.RECORD))
            assertNull(gate.requestStart(app, call.id, ask, apps))
            assertEquals(RuleDecision.SKIP, gate.observe(app, caller, ask, connected = true, now = 1).decision)
        }
    }

    @Test fun timeoutAndExplicitSkipCannotBeOverriddenByALateAction() {
        val gate = CallRecordingGate()
        val call = gate.observe(CallApp.TELEGRAM, caller, ask, connected = true, now = 0)
        gate.expire(CallApp.TELEGRAM, call.id, 10_000)
        assertNull(gate.resolve(CallApp.TELEGRAM, call.id, RuleDecision.RECORD))
        gate.observe(CallApp.TELEGRAM, caller, RecordingRules(), connected = true, now = 12_000)
        assertNull(gate.requestStart(CallApp.TELEGRAM, call.id, RecordingRules(), apps))
    }

    @Test fun disablingAnAppDuringConsentSkipsTheRestOfThatCall() {
        val gate = CallRecordingGate()
        val call = gate.observe(CallApp.WHATSAPP, caller, ask, connected = true, now = 0)
        gate.skip(CallApp.WHATSAPP)
        assertNull(gate.resolve(CallApp.WHATSAPP, call.id, RuleDecision.RECORD))
        gate.observe(CallApp.WHATSAPP, caller, RecordingRules(), connected = true, now = 20_000)
        assertNull(gate.requestStart(CallApp.WHATSAPP, call.id, RecordingRules(), apps))
    }

    @Test fun aDifferentCallerCannotUseAnEarlierCallersConsent() {
        val gate = CallRecordingGate()
        val first = gate.observe(CallApp.PHONE, caller, ask, connected = false, now = 0)
        gate.resolve(CallApp.PHONE, first.id, RuleDecision.RECORD)
        val next = gate.observe(CallApp.PHONE, CallerIdentity(number = "+14155552671"), ask, connected = false, now = 1)
        assertNotEquals(first.id, next.id)
        assertEquals(RuleDecision.ASK, next.decision)
        assertNull(gate.resolve(CallApp.PHONE, first.id, RuleDecision.RECORD))
        assertNull(gate.requestStart(CallApp.PHONE, next.id, ask, apps))
    }

    @Test fun callWaitingBeginsANewUnansweredSession() {
        val gate = CallRecordingGate()
        val first = gate.observe(CallApp.PHONE, caller, RecordingRules(), connected = true, now = 0)
        gate.requestStart(CallApp.PHONE, first.id, RecordingRules(), apps)
        val ringing = gate.observe(CallApp.PHONE, CallerIdentity(), RecordingRules(), connected = false, now = 1)
        assertNotEquals(first.id, ringing.id)
        assertTrue(ringing.caller.isUnknown)
        assertNull(gate.requestStart(CallApp.PHONE, ringing.id, RecordingRules(), apps))
    }
}
