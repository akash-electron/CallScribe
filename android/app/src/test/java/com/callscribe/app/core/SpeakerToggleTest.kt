package com.callscribe.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeakerToggleTest {
    @Test fun handlesWhatsApp2026SpeakerPhoneCommands() {
        assertEquals(SpeakerToggleState.NEEDS_ENABLE, SpeakerToggle.state("Turn speaker phone on", "Speaker"))
        assertEquals(SpeakerToggleState.ALREADY_ON, SpeakerToggle.state("Turn speaker phone off", "Speaker"))
    }

    @Test fun recognizesEnglishSpeakerLabelsIgnoringCaseAndWhitespace() {
        listOf("Speaker", "SPEAKERPHONE", "  speaker  ", "Speaker button").forEach { label ->
            assertEquals(label, SpeakerToggleState.NEEDS_ENABLE, SpeakerToggle.state(label))
        }
    }

    @Test fun recognizesOffStatesAndCommandsToEnableSpeaker() {
        listOf("Speaker off", "Speakerphone: off", "Turn on speaker", "Turn speaker on", "Enable speaker").forEach { label ->
            assertEquals(label, SpeakerToggleState.NEEDS_ENABLE, SpeakerToggle.state(label))
        }
    }

    @Test fun recognizesHindiSpeakerLabelsAndEnableCommands() {
        listOf("स्पीकर", "स्पीकर बंद", "स्पीकर बंद है", "स्पीकर ऑफ", "स्पीकर चालू करें", "स्पीकर ऑन करें").forEach { label ->
            assertEquals(label, SpeakerToggleState.NEEDS_ENABLE, SpeakerToggle.state(label))
        }
    }

    @Test fun leavesEnabledEnglishSpeakerAlone() {
        listOf("Speaker on", "SPEAKERPHONE ON", "Speaker is on", "Speaker: on", "Turn off speaker", "Turn speaker off", "Disable speaker").forEach { label ->
            assertEquals(label, SpeakerToggleState.ALREADY_ON, SpeakerToggle.state(label))
        }
    }

    @Test fun leavesEnabledHindiSpeakerAlone() {
        listOf("स्पीकर चालू", "स्पीकर चालू है", "स्पीकर ऑन", "स्पीकर बंद करें", "स्पीकर ऑफ करें").forEach { label ->
            assertEquals(label, SpeakerToggleState.ALREADY_ON, SpeakerToggle.state(label))
        }
    }

    @Test fun checkedOrSelectedSpeakerIsAlreadyOn() {
        assertEquals(SpeakerToggleState.ALREADY_ON, SpeakerToggle.state("Speaker", isChecked = true))
        assertEquals(SpeakerToggleState.ALREADY_ON, SpeakerToggle.state("स्पीकर", isSelected = true))
        assertEquals(SpeakerToggleState.ALREADY_ON, SpeakerToggle.state("Speaker off", isChecked = true))
    }

    @Test fun examinesBothDescriptionAndTextAndPrefersEvidenceThatSpeakerIsOn() {
        assertEquals(SpeakerToggleState.NEEDS_ENABLE, SpeakerToggle.state(null, text = "Speaker"))
        assertEquals(SpeakerToggleState.NEEDS_ENABLE, SpeakerToggle.state("Audio output", text = "स्पीकर"))
        assertEquals(SpeakerToggleState.ALREADY_ON, SpeakerToggle.state("Speaker", text = "Speaker on"))
        assertEquals(SpeakerToggleState.ALREADY_ON, SpeakerToggle.state("Speaker on", text = "Speaker"))
    }

    @Test fun recognizesOnStateInASeparateLabelOnlyForSpeakerControls() {
        assertEquals(SpeakerToggleState.ALREADY_ON, SpeakerToggle.state("Speaker", text = "On"))
        assertEquals(SpeakerToggleState.ALREADY_ON, SpeakerToggle.state("स्पीकर", text = "चालू"))
        assertEquals(SpeakerToggleState.ALREADY_ON, SpeakerToggle.state("ON", text = "Speaker"))
        assertEquals(SpeakerToggleState.NOT_SPEAKER, SpeakerToggle.state("Video", text = "On"))
        assertEquals(SpeakerToggleState.NOT_SPEAKER, SpeakerToggle.state("On"))
    }

    @Test fun unrelatedButtonsAndMessagesDoNotMatchEvenIfSelected() {
        listOf("Mute", "Unmute", "Video", "Turn on video", "Microphone on", "Bluetooth", "End call", "Speaker settings", "Please turn on speaker", "स्पीकर के बारे में").forEach { label ->
            assertEquals(label, SpeakerToggleState.NOT_SPEAKER, SpeakerToggle.state(label, isSelected = true))
        }
    }

    @Test fun emptyLabelsDoNotMatchEvenIfChecked() {
        assertEquals(SpeakerToggleState.NOT_SPEAKER, SpeakerToggle.state(null))
        assertEquals(SpeakerToggleState.NOT_SPEAKER, SpeakerToggle.state("", text = "  ", isChecked = true))
    }
}
