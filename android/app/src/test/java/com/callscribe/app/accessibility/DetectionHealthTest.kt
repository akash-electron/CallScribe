package com.callscribe.app.accessibility

import org.junit.Assert.*
import org.junit.Test

class DetectionHealthTest {
    @Test fun idleScreenDoesNotTurnAConnectedServiceOff() {
        val health = DetectionHealth(true, 1_000)
        for (now in listOf(2_000L, 17_000L, 31_000L, 121_000L)) {
            assertTrue(health.active(enabled = true, microphone = true))
            assertEquals(DetectionStatus.ACTIVE, health.status(enabled = true, microphone = true, now))
        }
    }

    @Test fun activeRequiresConnectionSettingsAndMicrophoneButNotEventRecencyOrRecordingSuccess() {
        assertFalse(DetectionHealth(false, 1_000).active(enabled = true, microphone = true))
        assertFalse(DetectionHealth(true, 1_000).active(enabled = false, microphone = true))
        assertFalse(DetectionHealth(true, 1_000).active(enabled = true, microphone = false))
        for (failure in listOf(DetectionEvent.FGS_START_BLOCKED, DetectionEvent.MICROPHONE_PERMISSION_BLOCKED, DetectionEvent.START_FAILED)) {
            val health = DetectionHealth(true, 1_000, failure)
            assertTrue(health.active(enabled = true, microphone = true))
            assertEquals(DetectionStatus.ACTIVE, health.status(enabled = true, microphone = true, now = 17_000))
        }
    }

    @Test fun staleHeartbeatWarnsOnlyAfterTwoMinutesAndNeverTurnsDetectionOff() {
        val health = DetectionHealth(true, 1_000)
        assertEquals(DetectionStatus.ACTIVE, health.status(true, true, 121_000))
        assertEquals(DetectionStatus.MAY_BE_PAUSED, health.status(true, true, 121_001))
        assertTrue(health.status(true, true, 600_000).active)
        assertEquals(DetectionStatus.ACTIVE, health.copy(heartbeat = 600_000).status(true, true, 600_000))
        assertEquals(DetectionStatus.DISCONNECTED, health.copy(connected = false).status(true, true, 600_000))
        assertEquals(DetectionStatus.DISABLED, health.status(false, true, 600_000))
        assertEquals(DetectionStatus.MICROPHONE_MISSING, health.status(true, false, 600_000))
    }

    @Test fun logIsBoundedAndAcceptsOnlyEnumeratedMetadata() {
        repeat(220) { DetectionDiagnostics.record(DetectionEvent.HEARTBEAT) }
        assertEquals(200, DetectionDiagnostics.entries.value.size)
        assertTrue(DetectionDiagnostics.entries.value.all { it.app == null && it.event == DetectionEvent.HEARTBEAT })
    }
}
