package com.callscribe.app.recording

import android.content.Context
import com.callscribe.app.core.AudioSources
import com.callscribe.app.core.CallType
import com.callscribe.app.core.WhatsAppAudioSetup
import com.callscribe.app.core.WhatsAppRecording
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.SecureStorage
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class WhatsAppAudioSettingsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun settingsBoundary() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val prefs = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        prefs["settings"] = context.getSharedPreferences("matrix-settings", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
    }

    @Test fun approvedDefaultIsUsedWithoutSavingAChoiceOrChangingPhoneSettings() {
        val settings = AppSettings(context)
        settings.audioSource = AudioSources.VOICE_COMMUNICATION
        settings.autoSpeaker = true
        assertNull(settings.whatsAppAudioSetup)
        assertEquals(WhatsAppAudioSetup(AudioSources.VOICE_RECOGNITION, true, 1), settings.whatsAppRecordingSetup)
        assertEquals(AudioSources.VOICE_RECOGNITION, settings.normalSource(CallType.WHATSAPP))
        assertNull(settings.savedSource(CallType.WHATSAPP))
        assertEquals(AudioSources.VOICE_COMMUNICATION, settings.normalSource(CallType.PHONE))
        assertTrue(settings.autoSpeaker)
    }

    @Test fun savedUseThisSetupChoiceKeepsSourceHintsAndGainAcrossReloads() {
        val settings = AppSettings(context)
        settings.audioSource = AudioSources.VOICE_COMMUNICATION
        settings.autoSpeaker = true
        settings.whatsAppAudioSetup = WhatsAppAudioSetup(AudioSources.CAMCORDER, true, 4)
        val reloaded = AppSettings(context)
        assertEquals(WhatsAppAudioSetup(5, true, 4), reloaded.whatsAppAudioSetup)
        assertEquals(WhatsAppAudioSetup(5, true, 4), reloaded.whatsAppRecordingSetup)
        assertEquals(5, reloaded.normalSource(CallType.WHATSAPP))
        assertEquals(5, reloaded.savedSource(CallType.WHATSAPP))
        assertEquals(7, reloaded.normalSource(CallType.PHONE))
        assertTrue(reloaded.autoSpeaker)
    }

    @Test fun savedHintsOffAndUnityGainOverrideTheApprovedDefault() {
        val settings = AppSettings(context)
        settings.whatsAppAudioSetup = WhatsAppAudioSetup(AudioSources.VOICE_COMMUNICATION, false, 1)
        assertEquals(WhatsAppAudioSetup(AudioSources.VOICE_COMMUNICATION, false, 1), AppSettings(context).whatsAppRecordingSetup)
    }

    @Test fun malformedSavedSetupFallsBackToTheApprovedDefault() {
        SecureStorage.preferences(context, "settings").edit().putString("whatsAppAudioSetup", "invalid").commit()
        assertEquals(WhatsAppRecording.defaultSetup, AppSettings(context).whatsAppRecordingSetup)
    }

    @Test fun choosingTheOlderTesterExplicitlyReplacesTheMatrixChoice() {
        val settings = AppSettings(context)
        settings.whatsAppAudioSetup = WhatsAppAudioSetup(6, true, 2)
        settings.saveSpeakerFreeSource(1, CallType.WHATSAPP)
        assertNull(settings.whatsAppAudioSetup)
        assertEquals(1, settings.normalSource(CallType.WHATSAPP))
        assertEquals(WhatsAppAudioSetup(1, false, 1), settings.whatsAppRecordingSetup)
    }

    @Test fun publicReportKeepsFailuresAndVolumeSeparateFromHumanAudioJudgement() {
        val run = MatrixRun("20261211-120000-000", listOf(
            MatrixSample(1, WhatsAppAudioSetup(6, false), MatrixOutcome.RECORDED, true, rms = 123.45, peak = 789, durationMs = 6000),
            MatrixSample(2, WhatsAppAudioSetup(6, true), MatrixOutcome.FAILED, false, error = "START_FAILED")), false)
        val report = WhatsAppAudioTestStore.report(run)
        assertTrue(report.contains("01_VOICE_RECOGNITION_hints-off.m4a | start=succeeded"))
        assertTrue(report.contains("02_VOICE_RECOGNITION_hints-on.m4a | start=failed"))
        assertTrue(report.contains("RMS=123.45 | peak=789 | duration_ms=6000"))
        assertTrue(report.contains("not whether both voices are audible"))
        assertFalse(report.contains("both voices verified"))
    }
}
