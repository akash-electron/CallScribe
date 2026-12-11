package com.callscribe.app.accessibility

import org.junit.Assert.*
import org.junit.Test

class DetectionHealthTest {
    @Test fun killedOrStalledServiceCannotLookActive() {
        assertTrue(DetectionHealth(true, 1_000).active(2_000))
        assertFalse(DetectionHealth(false, 1_000).active(2_000))
        assertFalse(DetectionHealth(true, 1_000).active(17_000))
        assertFalse(DetectionHealth(true, 1_000, DetectionEvent.FGS_START_BLOCKED).active(2_000))
    }
    @Test fun logIsBoundedAndAcceptsOnlyEnumeratedMetadata() {
        repeat(220) { DetectionDiagnostics.record(DetectionEvent.HEARTBEAT) }
        assertEquals(200, DetectionDiagnostics.entries.value.size)
        assertTrue(DetectionDiagnostics.entries.value.all { it.app == null && it.event == DetectionEvent.HEARTBEAT })
    }
}
