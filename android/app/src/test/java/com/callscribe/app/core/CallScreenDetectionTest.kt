package com.callscribe.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallScreenDetectionTest {
    @Test fun detectsVoipCallAndCallerName() {
        val result = CallScreenDetection.detect("org.telegram.messenger", listOf(
            CallScreenNode(text = "Akash", viewId = "org.telegram.messenger:id/contact_name"),
            CallScreenNode(description = "Mute"), CallScreenNode(description = "End call"),
        ))
        assertEquals(CallApp.TELEGRAM, result?.app)
        assertEquals("akash", result?.caller?.normalizedName)
    }

    @Test fun ignoresHistoryAndAmbiguousScreens() {
        assertNull(CallScreenDetection.detect("com.whatsapp", listOf(CallScreenNode(text = "End call"), CallScreenNode(text = "Mute"))))
        assertNull(CallScreenDetection.detect("com.whatsapp", listOf(CallScreenNode(text = "Missed call"), CallScreenNode(text = "Mute"), CallScreenNode(text = "End call"))))
    }

    @Test fun detectsEverySupportedVoipPackage() {
        val labels = mapOf(CallApp.WHATSAPP to "End call", CallApp.WHATSAPP_BUSINESS to "End call",
            CallApp.TELEGRAM to "End call", CallApp.MEET to "Leave meeting", CallApp.SIGNAL to "End call")
        labels.forEach { (app, end) -> app.packages.forEach { pkg ->
            val result = CallScreenDetection.detect(pkg, listOf(
                CallScreenNode(text = "Akash", viewId = "$pkg:id/contact_name"),
                CallScreenNode(description = "Mute"), CallScreenNode(description = end)))
            assertEquals(app, result?.app)
            assertEquals("akash", result?.caller?.normalizedName)
        } }
    }

    @Test fun readsLocalOrInternationalNumberOnCallScreen() {
        for (number in listOf("9876543210", "09876543210", "+91 98765-43210")) {
            val result = CallScreenDetection.detect("org.thoughtcrime.securesms", listOf(
                CallScreenNode(text = number, viewId = "id/phone_number"),
                CallScreenNode(description = "Mute"), CallScreenNode(description = "End call")))
            assertEquals("+919876543210", result?.caller?.normalizedNumber)
        }
    }

    @Test fun groupParticipantsAreUnknownAndIncomingControlsDoNotStartRecording() {
        val group = CallScreenDetection.detect("com.google.android.apps.meetings", listOf(
            CallScreenNode(text = "Akash", viewId = "id/participant_name"),
            CallScreenNode(text = "Alice", viewId = "id/participant_name"),
            CallScreenNode(description = "Mute"), CallScreenNode(description = "Leave meeting")))
        assertEquals(true, group?.caller?.isUnknown)
        assertNull(CallScreenDetection.detect("org.telegram.messenger", listOf(
            CallScreenNode(text = "Incoming call"), CallScreenNode(description = "Mute"),
            CallScreenNode(description = "Decline call"), CallScreenNode(description = "Answer"))))
    }

    @Test fun phoneAndUnrelatedPackagesAreNotVoipCalls() {
        for (pkg in listOf("com.android.dialer", "com.example.chat", "com.whatsapp.fake")) {
            assertNull(CallScreenDetection.detect(pkg, listOf(CallScreenNode(description = "Mute"), CallScreenNode(description = "End call"))))
        }
    }

    @Test fun textInsideClickableControlsIsAcceptedAndClickableCallerTitlesStillMatch() {
        val result = CallScreenDetection.detect("com.whatsapp", listOf(
            CallScreenNode(text = "Akash", viewId = "id/contact_name", clickable = true),
            CallScreenNode(text = "Mute", clickable = true), CallScreenNode(text = "End call", clickable = true)))
        assertEquals("akash", result?.caller?.normalizedName)
    }

    @Test fun multipleParticipantNumbersCannotMatchOneAllowlistedMember() {
        val result = CallScreenDetection.detect("com.google.android.apps.meetings", listOf(
            CallScreenNode(text = "+919876543210", viewId = "id/phone_number"),
            CallScreenNode(text = "+14155552671", viewId = "id/phone_number"),
            CallScreenNode(description = "Mute"), CallScreenNode(description = "Leave meeting")))
        val rules = RecordingRules(mode = RuleMode.ALLOWLIST, entries = listOf(ContactRule("1", number = "+919876543210")))
        assertEquals(RuleDecision.SKIP, rules.decide(result!!.caller, result.app))
    }
}
