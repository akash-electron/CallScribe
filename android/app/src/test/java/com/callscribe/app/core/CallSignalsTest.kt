package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class CallSignalsTest {
    @Test fun modeAndOwningWindowStartEvenWithoutRecognizableControls() {
        val tracker = CallSignals()
        assertEquals(CallApp.WHATSAPP, tracker.update(true, CallApp.WHATSAPP)?.app)
    }

    @Test fun notificationAnsweredInBackgroundStartsAndMinimisingDoesNotStop() {
        val tracker = CallSignals()
        assertNull(tracker.update(false, null, notifications = setOf(CallApp.WHATSAPP)))
        assertEquals(CallApp.WHATSAPP, tracker.update(true, null, notifications = setOf(CallApp.WHATSAPP))?.app)
        repeat(3) { assertEquals(CallApp.WHATSAPP, tracker.update(true, null)?.app) }
        assertNull(tracker.update(false, null))
    }

    @Test fun unrelatedCommunicationAndStaleScreenCannotRecordWhatsApp() {
        val tracker = CallSignals()
        assertNull(tracker.update(true, null))
        val screen = DetectedCall(CallApp.WHATSAPP, CallerIdentity())
        assertNotNull(tracker.update(true, CallApp.WHATSAPP, screen))
        assertNull(tracker.update(false, CallApp.WHATSAPP, screen))
        assertNull(tracker.update(false, CallApp.WHATSAPP, screen))
    }

    @Test fun ambiguousNotificationOwnersNeedAudioAttributionOrWindow() {
        val tracker = CallSignals()
        val apps = setOf(CallApp.WHATSAPP, CallApp.SIGNAL)
        assertNull(tracker.update(true, null, notifications = apps))
        assertEquals(CallApp.WHATSAPP, tracker.update(true, null, notifications = apps,
            audioApps = setOf(CallApp.WHATSAPP))?.app)
    }

    @Test fun defaultsAllowAutomaticUnknownWhatsAppCallsAndSkipStillVetoes() {
        val gate = CallRecordingGate()
        val rules = RecordingRules()
        val call = gate.observe(CallApp.WHATSAPP, CallerIdentity(), rules, true, 0)
        assertNotNull(gate.requestStart(call.app, call.id, rules, CallApp.defaults))
        assertTrue(gate.canStart(call.app, call.id, rules, CallApp.defaults))
        gate.skip(call.app)
        assertFalse(gate.canStart(call.app, call.id, rules, CallApp.defaults))
    }
}
