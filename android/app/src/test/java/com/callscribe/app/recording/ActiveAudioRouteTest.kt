package com.callscribe.app.recording

import android.app.Application
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import com.callscribe.app.core.CallType
import com.callscribe.app.core.EarbudsWarning
import com.callscribe.app.core.AudioRoute
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.AudioDeviceInfoBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class ActiveAudioRouteTest {
    @Test fun namedDeviceSnapshotsUseTheSelectedOutputAndRespectBluetoothPermission() {
        val context: Context = RuntimeEnvironment.getApplication()
        val audio = context.getSystemService(AudioManager::class.java)
        val speaker = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER).build()
        val bluetooth = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()
        val usb = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_USB_HEADSET).build()
        shadowOf(audio).setAvailableCommunicationDevices(listOf(speaker, bluetooth, usb))
        shadowOf(audio).setOutputDevices(listOf(speaker, bluetooth, usb))
        assertTrue(audio.setCommunicationDevice(speaker))
        assertEquals(AudioRoute.SPEAKER, ActiveAudioRoute.device(audio, true).route)
        assertNull(ActiveAudioRoute.device(audio, true).productName)
        assertTrue(audio.setCommunicationDevice(bluetooth))
        assertEquals(AudioRoute.BLUETOOTH, ActiveAudioRoute.device(audio, false).route)
        assertNull(ActiveAudioRoute.device(audio, false).productName)
        assertEquals(com.callscribe.app.core.AudioDeviceLabels.cleanName(bluetooth.productName.toString()),
            ActiveAudioRoute.device(audio, true).productName)
        assertTrue(audio.setCommunicationDevice(usb))
        assertTrue(ActiveAudioRoute.device(audio, false).usb)
        assertEquals(AudioRoute.WIRED_HEADSET, ActiveAudioRoute.device(audio, false).route)
    }

    @Suppress("DEPRECATION")
    @Test fun connectedHeadphonesDoNotWarnUntilTheyAreTheSelectedCallRoute() {
        val context: Context = RuntimeEnvironment.getApplication()
        val audio = context.getSystemService(AudioManager::class.java)
        val speaker = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER).build()
        val headset = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO).build()
        shadowOf(audio).setAvailableCommunicationDevices(listOf(speaker, headset))
        shadowOf(audio).setOutputDevices(listOf(speaker, headset))
        audio.isBluetoothScoOn = true
        assertTrue(audio.setCommunicationDevice(speaker))
        assertEquals(AudioRoute.SPEAKER, ActiveAudioRoute.current(audio))
        assertNull(ActiveAudioRoute.earbudsNote(CallType.WHATSAPP, audio))
        assertTrue(audio.setCommunicationDevice(headset))
        assertEquals(AudioRoute.BLUETOOTH, ActiveAudioRoute.current(audio))
        assertEquals(EarbudsWarning.NOTE, ActiveAudioRoute.earbudsNote(CallType.WHATSAPP, audio))
        assertNull(ActiveAudioRoute.earbudsNote(CallType.PHONE, audio))
        assertNull(ActiveAudioRoute.earbudsNote(CallType.WHATSAPP, null))
    }

    @Suppress("DEPRECATION")
    @Config(sdk = [28])
    @Test fun legacySpeakerTogglesAreObservedWithoutDeviceConnectionChangesAndStopAfterClose() {
        val context: Context = RuntimeEnvironment.getApplication()
        val audio = context.getSystemService(AudioManager::class.java)
        val routes = mutableListOf<AudioRoute>()
        val monitor = AudioRouteMonitor(audio, routes::add)
        monitor.start()
        assertEquals(listOf(AudioRoute.EARPIECE), routes)
        audio.isBluetoothScoOn = true
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        assertEquals(AudioRoute.BLUETOOTH, routes.last())
        audio.isSpeakerphoneOn = true
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        assertEquals(AudioRoute.SPEAKER, routes.last())
        monitor.refresh()
        assertEquals(3, routes.size)
        monitor.close()
        audio.isSpeakerphoneOn = false
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertEquals(3, routes.size)
    }

    @Test fun monitorTracksSelectedDevicesAndIgnoresConnectionsThatDoNotChangeTheRoute() {
        val context: Context = RuntimeEnvironment.getApplication()
        val audio = context.getSystemService(AudioManager::class.java)
        val speaker = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER).build()
        val headset = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_BLE_HEADSET).build()
        shadowOf(audio).setAvailableCommunicationDevices(listOf(speaker, headset))
        assertTrue(audio.setCommunicationDevice(speaker))
        val routes = mutableListOf<AudioRoute>()
        val monitor = AudioRouteMonitor(audio, routes::add)
        monitor.start()
        shadowOf(audio).setOutputDevices(listOf(speaker, headset))
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf(AudioRoute.SPEAKER), routes)
        assertTrue(audio.setCommunicationDevice(headset))
        // The selected-device listener reports a toggle even without any connection callback or poll.
        // Robolectric stores the selected device but requires explicit callback delivery.
        shadowOf(audio).callOnCommunicationDeviceChangedListeners(headset)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf(AudioRoute.SPEAKER, AudioRoute.BLUETOOTH), routes)
        monitor.close()
        assertTrue(audio.setCommunicationDevice(speaker))
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        assertEquals(2, routes.size)
    }

    @Suppress("DEPRECATION")
    @Config(sdk = [28])
    @Test fun deviceConnectionCallbackRefreshesTheLegacyRouteBeforeTheNextPoll() {
        val context: Context = RuntimeEnvironment.getApplication()
        val audio = context.getSystemService(AudioManager::class.java)
        val headset = AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_WIRED_HEADSET).build()
        val routes = mutableListOf<AudioRoute>()
        val monitor = AudioRouteMonitor(audio, routes::add)
        monitor.start()
        audio.isWiredHeadsetOn = true
        shadowOf(audio).addOutputDevice(headset, true)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf(AudioRoute.EARPIECE, AudioRoute.WIRED_HEADSET), routes)
        monitor.close()
        audio.isWiredHeadsetOn = false
        shadowOf(audio).removeOutputDevice(headset, true)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(2, routes.size)
    }
}
