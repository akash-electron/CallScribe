package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class AudioDeviceLabelsTest {
    @Test fun labelsEveryOutputAndKeepsTheProductNameWithAPermissionSafeFallback() {
        assertEquals("Earpiece", AudioDeviceLabels.label(AudioRoute.EARPIECE))
        assertEquals("Speaker", AudioDeviceLabels.label(AudioRoute.SPEAKER))
        assertEquals("Wired earphones", AudioDeviceLabels.label(AudioRoute.WIRED_HEADSET))
        assertEquals("Bluetooth: boAt Airdopes 141", AudioDeviceLabels.label(AudioRoute.BLUETOOTH, "boAt Airdopes 141"))
        assertEquals("Bluetooth earbuds", AudioDeviceLabels.label(AudioRoute.BLUETOOTH))
        assertEquals("USB headset: Jabra", AudioDeviceLabels.label(AudioRoute.WIRED_HEADSET, "Jabra", usb = true))
        assertEquals("स्पीकर", AudioDeviceLabels.label(AudioRoute.SPEAKER, language = "hi"))
    }

    @Test fun keepsSameTypeDeviceSwitchesAndReturnRoutesButDeduplicatesIdenticalCallbacks() {
        var changes = AudioRouteTimeline.append(emptyList(), AudioRoute.EARPIECE, 800)
        changes = AudioRouteTimeline.append(changes, AudioRoute.BLUETOOTH, 1_000, "boAt Airdopes 141")
        assertSame(changes, AudioRouteTimeline.append(changes, AudioRoute.BLUETOOTH, 1_500, "boAt Airdopes 141"))
        changes = AudioRouteTimeline.append(changes, AudioRoute.BLUETOOTH, 2_000, "Sony WF")
        changes = AudioRouteTimeline.append(changes, AudioRoute.WIRED_HEADSET, 2_500, "Jabra", usb = true)
        changes = AudioRouteTimeline.append(changes, AudioRoute.EARPIECE, 3_000)
        assertEquals(listOf(0L, 1_000L, 2_000L, 2_500L, 3_000L), changes.map { it.offsetMs })
        assertEquals("Earpiece → Bluetooth: boAt Airdopes 141 → Bluetooth: Sony WF → USB headset: Jabra → Earpiece", AudioDeviceLabels.timeline(changes))
    }
}
