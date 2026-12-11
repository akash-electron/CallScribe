package com.callscribe.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallScreenDetectionTest {
    @Test fun detectsCapturedWhatsApp2026CallScreenAndCaller() {
        val result = CallScreenDetection.detect("com.whatsapp", listOf(
            CallScreenNode(viewId = "com.whatsapp:id/call_screen_root"),
            CallScreenNode(viewId = "com.whatsapp:id/call_controls_card"),
            CallScreenNode(text = "End", description = "Leave call", viewId = "com.whatsapp:id/end_call_button", clickable = true),
            CallScreenNode(description = "Microphone", viewId = "com.whatsapp:id/mute_button", clickable = true),
            CallScreenNode(text = "Speaker", description = "Turn speaker phone on", viewId = "com.whatsapp:id/audio_route_button", clickable = true),
            CallScreenNode(description = "Camera", viewId = "com.whatsapp:id/camera_button", clickable = true),
            CallScreenNode(description = "More menu", viewId = "com.whatsapp:id/more_button", clickable = true),
            CallScreenNode(description = "Start screen sharing", viewId = "com.whatsapp:id/screen_sharing_button", clickable = true),
            CallScreenNode(description = "Add people to this call", viewId = "com.whatsapp:id/participant_btn", clickable = true),
            CallScreenNode(description = "Minimize call", viewId = "com.whatsapp:id/minimize_btn", clickable = true),
            CallScreenNode(description = "End-to-end encrypted voice call with Test Contact", viewId = "com.whatsapp:id/title"),
            CallScreenNode(text = "00:12", viewId = "com.whatsapp:id/subtitle"),
        ))
        assertEquals(CallApp.WHATSAPP, result?.app)
        assertEquals("Test Contact", result?.caller?.name)
    }

    @Test fun whatsAppLeaveCallLabelsWorkInEnglishAndHindiForBothPackages() {
        for (app in listOf(CallApp.WHATSAPP, CallApp.WHATSAPP_BUSINESS)) {
            for (label in listOf("Leave call", "कॉल छोड़ें")) {
                val result = CallScreenDetection.detect(app.packages.first(), listOf(
                    CallScreenNode(description = label), CallScreenNode(description = "Microphone")))
                assertEquals("${app.name}: $label", app, result?.app)
            }
        }
    }

    @Test fun whatsAppViewIdSuffixesDetectEachCompanionControlWithoutLabels() {
        for (app in listOf(CallApp.WHATSAPP, CallApp.WHATSAPP_BUSINESS)) {
            val pkg = app.packages.first()
            for (control in listOf("mute_button", "audio_route_button", "camera_button")) {
                val result = CallScreenDetection.detect(pkg, listOf(
                    CallScreenNode(viewId = "$pkg:id/call_screen_root"),
                    CallScreenNode(viewId = "$pkg:id/end_call_button"),
                    CallScreenNode(viewId = "$pkg:id/$control")))
                assertEquals("$pkg: $control", app, result?.app)
            }
            assertNull(CallScreenDetection.detect(pkg, listOf(CallScreenNode(viewId = "$pkg:id/end_call_button"))))
            assertNull(CallScreenDetection.detect(pkg, listOf(CallScreenNode(viewId = "$pkg:id/audio_route_button"))))
        }
    }

    @Test fun extractsCallerFromVoiceAndVideoCallTitleDescriptions() {
        for (app in listOf(CallApp.WHATSAPP, CallApp.WHATSAPP_BUSINESS)) {
            for (description in listOf("End-to-end encrypted voice call with Test Contact",
                "End-to-end encrypted video call with Test Contact", "video call with Test Contact")) {
                val result = CallScreenDetection.detect(app.packages.first(), listOf(
                    CallScreenNode(description = description, viewId = "id/title"),
                    CallScreenNode(description = "Mute"), CallScreenNode(description = "End call")))
                assertEquals(description, "Test Contact", result?.caller?.name)
            }
        }
    }

    @Test fun composeCallControlsCanUseStableViewIdsWithoutEnglishLabels() {
        val result = CallScreenDetection.detect("com.whatsapp", listOf(
            CallScreenNode(viewId = "com.whatsapp:id/voip_end_call", clickable = true),
            CallScreenNode(viewId = "com.whatsapp:id/voip_mute", clickable = true)))
        assertEquals(CallApp.WHATSAPP, result?.app)
    }

    @Test fun minimisedOngoingCallBarIsRecognizedWithoutFullScreenControls() {
        val result = CallScreenDetection.detect("com.whatsapp", listOf(
            CallScreenNode(text = "Tap to return to call", viewId = "com.whatsapp:id/ongoing_call", clickable = true)))
        assertEquals(CallApp.WHATSAPP, result?.app)
    }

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
