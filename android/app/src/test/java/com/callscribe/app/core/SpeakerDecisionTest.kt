package com.callscribe.app.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerDecisionTest {
    @Test fun settingOffVetoesEveryRequestIncludingStaleIntents() {
        for (requested in listOf(false, true)) {
            for (testing in listOf(false, true)) {
                assertFalse(SpeakerDecision.shouldEnable(savedOptIn = false, requested = requested, testInProgress = testing))
            }
        }
    }

    @Test fun optInAndARequestAreBothRequired() {
        assertFalse(SpeakerDecision.shouldEnable(savedOptIn = true, requested = false))
        assertTrue(SpeakerDecision.shouldEnable(savedOptIn = true, requested = true))
    }

    @Test fun privateTestsVetoEvenAnOptedInSpeakerRequest() {
        assertFalse(SpeakerDecision.shouldEnable(savedOptIn = true, requested = true, testInProgress = true))
    }
}
