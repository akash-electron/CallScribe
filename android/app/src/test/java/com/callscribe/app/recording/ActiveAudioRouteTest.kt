package com.callscribe.app.recording

import android.app.Application
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import com.callscribe.app.core.CallType
import com.callscribe.app.core.EarbudsWarning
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
        assertNull(ActiveAudioRoute.earbudsNote(CallType.WHATSAPP, audio))
        assertTrue(audio.setCommunicationDevice(headset))
        assertEquals(EarbudsWarning.NOTE, ActiveAudioRoute.earbudsNote(CallType.WHATSAPP, audio))
        assertNull(ActiveAudioRoute.earbudsNote(CallType.PHONE, audio))
        assertNull(ActiveAudioRoute.earbudsNote(CallType.WHATSAPP, null))
    }
}
