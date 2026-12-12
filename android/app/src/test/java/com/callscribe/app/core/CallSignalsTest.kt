package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class CallSignalsTest {
    @Test fun ringingIdentitySurvivesAnswerMinimisingAndStatusUpdatesUntilHangup() {
        val tracker = CallSignals()
        val app = CallApp.WHATSAPP
        val ringing = DetectedCall(app, CallerIdentity(name = "प्रिया शर्मा"))
        assertNull(tracker.update(false, app, incoming = ringing))
        assertEquals("प्रिया शर्मा", tracker.update(true, app, DetectedCall(app, CallerIdentity()))?.caller?.name)
        val changed = DetectedCall(app, CallerIdentity(name = "Incoming voice call"))
        assertEquals("प्रिया शर्मा", tracker.update(true, app, changed)?.caller?.name)
        assertEquals("प्रिया शर्मा", tracker.update(true, null)?.caller?.name)
        assertEquals("प्रिया शर्मा", tracker.update(true, app, DetectedCall(app, CallerIdentity(name = "Other label")))?.caller?.name)
        assertNull(tracker.update(false, null))
        assertNull(tracker.update(true, app, DetectedCall(app, CallerIdentity()))?.caller?.name) // A new call cannot inherit the old identity.
    }

    @Test fun notificationNameEnrichesAnAlreadyStartedUnknownCallAndKeepsItsNumber() {
        val tracker = CallSignals()
        val app = CallApp.WHATSAPP_BUSINESS
        tracker.update(true, app, DetectedCall(app, CallerIdentity()))
        val identity = CallerIdentity(name = "Priya", number = "+919876543210")
        assertEquals(identity, tracker.update(true, null, notifications = setOf(app), notificationCallers = mapOf(app to identity))?.caller)
        assertEquals(identity, tracker.update(true, null, notifications = setOf(app), notificationCallers = mapOf(app to CallerIdentity()))?.caller)
        assertNull(tracker.update(false, null))
    }

    @Test fun lateIncomingHeaderCanEnrichACallWithoutFullScreenControls() {
        val tracker = CallSignals()
        val app = CallApp.WHATSAPP
        assertTrue(tracker.update(true, app, DetectedCall(app, CallerIdentity()))!!.caller.isUnknown)
        assertEquals("Priya", tracker.update(true, app, incoming = DetectedCall(app, CallerIdentity(name = "Priya")))?.caller?.name)
    }

    @Test fun modeRequiresCallScreenOrNotificationRatherThanAnOrdinaryChatWindow() {
        val tracker = CallSignals()
        assertNull(tracker.update(true, CallApp.WHATSAPP))
        assertEquals(CallApp.WHATSAPP, tracker.update(true, CallApp.WHATSAPP,
            DetectedCall(CallApp.WHATSAPP, CallerIdentity()))?.app)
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
