package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class AudioRouteTest {
    @Test fun mapsEarpieceSpeakersBluetoothLeWiredAndUsbOutputs() {
        assertEquals(AudioRoute.EARPIECE, AudioRoute.fromDeviceType(1))
        for (type in listOf(2, 24, 27)) assertEquals(AudioRoute.SPEAKER, AudioRoute.fromDeviceType(type))
        for (type in listOf(7, 8, 26)) assertEquals(AudioRoute.BLUETOOTH, AudioRoute.fromDeviceType(type))
        for (type in listOf(3, 4, 11, 12, 22)) assertEquals(AudioRoute.WIRED_HEADSET, AudioRoute.fromDeviceType(type))
        for (type in listOf(0, 5, 15, 99)) assertEquals(AudioRoute.UNKNOWN, AudioRoute.fromDeviceType(type))
        assertEquals(AudioRoute.SPEAKER, AudioRoute.legacy(true, true, true))
        assertEquals(AudioRoute.BLUETOOTH, AudioRoute.legacy(false, true, true))
        assertEquals(AudioRoute.WIRED_HEADSET, AudioRoute.legacy(false, false, true))
        assertEquals(AudioRoute.EARPIECE, AudioRoute.legacy(false, false, false))
    }

    @Test fun timelineStartsAtZeroDeduplicatesCallbacksAndKeepsReturnRoutesInOrder() {
        var timeline = AudioRouteTimeline.append(emptyList(), AudioRoute.EARPIECE, 25)
        assertEquals(listOf(AudioRouteChange(0, AudioRoute.EARPIECE)), timeline)
        assertSame(timeline, AudioRouteTimeline.append(timeline, AudioRoute.EARPIECE, 100))
        timeline = AudioRouteTimeline.append(timeline, AudioRoute.SPEAKER, 2_000)
        timeline = AudioRouteTimeline.append(timeline, AudioRoute.BLUETOOTH, 5_000)
        timeline = AudioRouteTimeline.append(timeline, AudioRoute.WIRED_HEADSET, 6_000)
        timeline = AudioRouteTimeline.append(timeline, AudioRoute.EARPIECE, 9_000)
        assertEquals(listOf(0L, 2_000L, 5_000L, 6_000L, 9_000L), timeline.map { it.offsetMs })
        assertEquals(listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER, AudioRoute.BLUETOOTH, AudioRoute.WIRED_HEADSET, AudioRoute.EARPIECE),
            timeline.map { it.route })
        assertEquals(EarbudsWarning.NOTE, EarbudsWarning.note(CallType.WHATSAPP, timeline))
        assertNull(EarbudsWarning.note(CallType.PHONE, timeline))
        assertNull(EarbudsWarning.note(CallType.WHATSAPP, timeline.take(2)))
        assertEquals(9_000L, AudioRouteTimeline.append(timeline, AudioRoute.SPEAKER, -1).last().offsetMs)
    }

    @Test fun routingNeedsAnEarbudsRouteAndEitherATapOrSavedOptInAndNeverRunsDuringTests() {
        for (route in AudioRoute.entries) for (optIn in listOf(false, true)) for (tap in listOf(false, true)) {
            assertEquals(route.earbuds && (optIn || tap), SpeakerDecision.shouldSwitchRoute(route, optIn, tap))
            assertFalse(SpeakerDecision.shouldSwitchRoute(route, optIn, tap, testInProgress = true))
        }
        assertFalse(SpeakerDecision.shouldSwitchRoute(null, true, true))
    }
}
