package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class AnswerConnectionTest {
    private val app = CallApp.WHATSAPP
    private val caller = CallerIdentity(name = "Test Contact")
    private val screen = DetectedCall(app, caller)
    private val controls = listOf(CallScreenNode(description = "End call"), CallScreenNode(description = "Mute"))

    @Test fun callingAndAnswerControlsVetoEarlyAudioModeInEnglishAndHindi() {
        for (label in listOf("Calling…", "Calling...", "Ringing", "घंटी बज रही है", "आने वाली वॉइस कॉल")) {
            val nodes = controls + CallScreenNode(text = label, viewId = "id/subtitle")
            val evidence = CallScreenDetection.connection("com.whatsapp", nodes)
            val signals = CallSignals()
            assertTrue(label, evidence.ringing)
            assertNull(signals.update(true, app, screen, connection = evidence, nowMs = 1_000))
            assertEquals(app, signals.preparing?.app)
        }
        val nodes = controls + CallScreenNode(description = "Answer call", viewId = "id/accept_call_button")
        assertTrue(CallScreenDetection.connection("com.whatsapp", nodes).ringing)
    }

    @Test fun timerAloneConfirmsAnswerAndBackdatesToTheConnectPoint() {
        val signals = CallSignals()
        val evidence = CallScreenDetection.connection("com.whatsapp", controls + CallScreenNode(text = "00:01"))
        assertEquals(1_000L, evidence.durationMs)
        assertEquals(9_000L, signals.update(false, app, screen, connection = evidence, nowMs = 10_000)?.connectedAtMs)
        assertNull(signals.preparing)
    }

    @Test fun disappearingRingingLabelWithCallControlsConfirmsAnswerWithoutTimer() {
        val signals = CallSignals()
        assertNull(signals.update(false, app, screen, connection = CallConnectionEvidence(true, false, false)))
        assertEquals(app, signals.update(false, app, screen, nowMs = 5_000)?.app)
    }

    @Test fun isolatedControlsCannotProveAnswerWithoutAudioModeOrEarlierRinging() {
        val signals = CallSignals()
        assertNull(signals.update(false, app, screen))
        assertEquals(app, signals.preparing?.app)
        assertEquals(app, signals.update(true, app, screen, nowMs = 1_000)?.app)
    }

    @Test fun preparationCannotBypassConsentSelectionExclusionsOrAnEndedCall() {
        val gate = CallRecordingGate()
        val rules = RecordingRules()
        val call = gate.observe(app, caller, rules, false, 0)
        assertNull(gate.requestStart(app, call.id, rules, CallApp.defaults))
        assertFalse(gate.canPrepare(app, call.id, rules, emptySet()))
        assertFalse(gate.canPrepare(app, call.id, rules.copy(neverRecord = listOf(ContactRule("exclude", name = caller.name))), CallApp.defaults))
        assertNotNull(gate.requestPrepare(app, call.id, rules, CallApp.defaults))
        assertNull(gate.requestPrepare(app, call.id, rules, CallApp.defaults))
        val answer = gate.observe(app, caller, rules, true, 5_000, connectedAtMs = 4_000)
        assertFalse(gate.canPrepare(app, call.id, rules, CallApp.defaults))
        assertEquals(4_000L, answer.connectedAtMs)
        assertNotNull(gate.requestStart(app, call.id, rules, CallApp.defaults))
        gate.end(app)
        assertFalse(gate.canPrepare(app, call.id, rules, CallApp.defaults))
        val ask = rules.copy(mode = RuleMode.ASK)
        val pending = gate.observe(app, caller, ask, false, 6_000)
        assertNull(gate.requestPrepare(app, pending.id, ask, CallApp.defaults))
    }

    @Test fun ringingNotificationAndEarlyAudioModeCannotStartABackgroundCall() {
        val signals = CallSignals()
        val incoming = CallNotificationDetection.detect(app, true, false, false, listOf("Test Contact", "Incoming voice call"))!!
        assertTrue(incoming.ringing)
        assertNull(signals.update(false, app, incoming = screen, connection = CallConnectionEvidence(true, false, false)))
        assertNull(signals.update(true, null, notifications = setOf(app), ringingNotifications = setOf(app)))
        val ongoing = CallNotificationDetection.detect(app, true, false, true, listOf("Test Contact", "Ongoing call"))!!
        assertFalse(ongoing.ringing)
        assertEquals(app, signals.update(true, null, notifications = setOf(app))?.app)
    }

    @Test fun staleCallControlsAfterDeclineDoNotReviveAnUnansweredCall() {
        val signals = CallSignals()
        assertNull(signals.update(true, app, screen, connection = CallConnectionEvidence(true, false, false)))
        assertNull(signals.update(true, app, screen, connection = CallConnectionEvidence(false, false, true)))
        assertNull(signals.update(true, app, screen))
        signals.update(false, null)
        assertNotNull(signals.update(true, app, screen))
    }

    @Test fun terminalUnansweredLabelsCannotBeMistakenForRingingDisappearing() {
        for (label in listOf("No answer", "Call declined", "Busy", "Call failed", "कॉल नहीं उठाई गई")) {
            val signals = CallSignals()
            signals.update(true, app, screen, connection = CallConnectionEvidence(true, false, false))
            val evidence = CallScreenDetection.connection("com.whatsapp", controls + CallScreenNode(text = label))
            assertTrue(label, evidence.ended)
            assertNull(signals.update(true, app, screen, connection = evidence))
        }
    }
}
