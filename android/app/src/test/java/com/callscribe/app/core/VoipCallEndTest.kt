package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class VoipCallEndTest {
    @Test fun normalModeWaitsForTheFullThreeSecondsEvenWithAudibleMicrophone() {
        val end = VoipCallEnd()
        end.modeChanged(true, 0)
        end.modeChanged(false, 1_000)
        assertFalse(end.shouldFinish(3_999, normalMode = true, silent = false))
        assertTrue(end.shouldFinish(4_000, normalMode = true, silent = false))
    }

    @Test fun briefRouteChangesResetDebounceAndRepeatedNonCommunicationModesDoNotExtendIt() {
        val end = VoipCallEnd()
        end.modeChanged(false, 0)
        end.modeChanged(true, 2_999)
        assertFalse(end.shouldFinish(4_000, normalMode = false, silent = true))
        assertNull(end.debounceRemaining(4_000))
        end.modeChanged(false, 5_000)
        end.modeChanged(false, 7_000)
        assertFalse(end.shouldFinish(7_999, normalMode = false, silent = false))
        assertTrue(end.shouldFinish(8_000, normalMode = false, silent = false))
    }

    @Test fun missedModeCallbackStillHasAHardThirtySecondNormalSilenceCap() {
        val end = VoipCallEnd()
        end.modeChanged(true, 0)
        assertFalse(end.shouldFinish(1_000, normalMode = true, silent = true))
        assertFalse(end.shouldFinish(30_999, normalMode = true, silent = true))
        assertTrue(end.shouldFinish(31_000, normalMode = true, silent = true))
    }

    @Test fun audioOrNonNormalModeResetsSafetyCapAndAnActiveSilentCallNeverEnds() {
        val end = VoipCallEnd()
        end.modeChanged(true, 0)
        assertFalse(end.shouldFinish(0, true, true))
        assertFalse(end.shouldFinish(29_000, true, false))
        assertFalse(end.shouldFinish(30_000, true, true))
        assertFalse(end.shouldFinish(59_999, true, true))
        assertFalse(end.shouldFinish(60_000, false, true))
        assertFalse(end.shouldFinish(120_000, false, true))
        assertFalse(end.shouldFinish(121_000, true, true))
        assertTrue(end.shouldFinish(151_000, true, true))
    }
}
