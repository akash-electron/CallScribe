package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class AudioLevelPresentationTest {
    @Test fun quietMicSignalsRemainVisibleAndRespondBelowEightPercent() {
        val silence = recordingLevelHeight(0f)
        val quiet = recordingLevelHeight(0.001f)
        val speech = recordingLevelHeight(0.02f)
        assertTrue("A nonzero mic signal must rise above the silent dashes", quiet > silence)
        assertTrue("Quiet speech must change the meter height", speech > quiet)
        assertTrue(recordingLevelHeight(0.5f) > speech)
    }

    @Test fun silenceAndOutOfRangeInputStayBounded() {
        assertEquals(0.08f, recordingLevelHeight(0f), 0.0001f)
        assertEquals(recordingLevelHeight(0f), recordingLevelHeight(-1f), 0.0001f)
        assertEquals(1f, recordingLevelHeight(1f), 0.0001f)
        assertEquals(1f, recordingLevelHeight(2f), 0.0001f)
    }
}
