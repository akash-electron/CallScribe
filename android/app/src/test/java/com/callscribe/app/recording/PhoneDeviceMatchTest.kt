package com.callscribe.app.recording

import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioRouteChange
import org.junit.Assert.*
import org.junit.Test

class PhoneDeviceMatchTest {
    private val routes = listOf(AudioRouteChange(0, AudioRoute.EARPIECE), AudioRouteChange(50_000, AudioRoute.BLUETOOTH, "boAt Airdopes 141"))
    private val session = PhoneDeviceSession(1_000_000, 1_300_000, routes)

    @Test fun importsTheObservedCallRouteWithTheRecordingRatherThanTheCurrentDevice() {
        assertEquals(routes, PhoneDeviceMatch.routes(listOf(session), 1_002_000, 298_000))
    }
    @Test fun absentAmbiguousUnfinishedOrMismatchedObservationsNeverInventARoute() {
        for (sessions in listOf(emptyList(), listOf(session, session.copy(start = 1_001_000)), listOf(session.copy(end = 0)),
            listOf(session.copy(start = 100)), listOf(session.copy(end = 9_000_000)))) {
            assertTrue(PhoneDeviceMatch.routes(sessions, 1_000_000, 300_000).isEmpty())
        }
    }
}
