package com.callscribe.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuRecordingTest {
    @Test fun vivoWhatsAppNeverAttemptsSilentOutputCaptureEvenWithASavedShellPreference() {
        for (manufacturer in listOf("vivo", "VIVO", "iQOO")) {
            assertTrue(ShizukuSources.availableFor(CallType.WHATSAPP, 36, manufacturer).isEmpty())
            assertTrue(ShizukuSources.fallbackOrder(CallType.WHATSAPP, ShizukuSources.PLAYBACK, 36, manufacturer).isEmpty())
            assertFalse(ShizukuSources.availableFor(CallType.PHONE, 36, manufacturer).isEmpty())
        }
        assertFalse(ShizukuSources.availableFor(CallType.WHATSAPP, 36, "samsung").isEmpty())
    }
    @Test fun installationAndBinderAndPermissionMapToActionableStatus() {
        assertEquals(ShizukuStatus.NOT_INSTALLED, ShizukuStatus.from(false, false, false))
        assertEquals(ShizukuStatus.NOT_RUNNING, ShizukuStatus.from(true, false, true))
        assertEquals(ShizukuStatus.PERMISSION_NEEDED, ShizukuStatus.from(true, true, false))
        assertEquals(ShizukuStatus.READY, ShizukuStatus.from(true, true, true))
        assertEquals(ShizukuStatus.READY, ShizukuStatus.from(false, true, true))
    }

    @Test fun unavailableOrDeniedOrDisabledShizukuAlwaysUsesTheOrdinaryRecorder() {
        ShizukuStatus.entries.forEach { status ->
            assertFalse(ShizukuRecordingDecision.useShizuku(false, status))
            assertEquals(status == ShizukuStatus.READY, ShizukuRecordingDecision.useShizuku(true, status))
        }
    }

    @Test fun phoneCallDefaultsTryCombinedThenSplitTelephonyBeforeOutput() {
        assertEquals(listOf(ShizukuSources.VOICE_CALL, ShizukuSources.UPLINK_DOWNLINK, ShizukuSources.REMOTE_SUBMIX, ShizukuSources.PLAYBACK),
            ShizukuSources.fallbackOrder(CallType.PHONE, null, 35))
    }

    @Test fun aReviewedOrdinarySourceWinsForThatCallTypeEvenWhenShizukuIsEnabled() {
        assertFalse(ShizukuRecordingDecision.useShizuku(true, ShizukuStatus.READY, AudioSources.VOICE_COMMUNICATION))
        assertTrue(ShizukuRecordingDecision.useShizuku(true, ShizukuStatus.READY, ShizukuSources.PLAYBACK))
        assertTrue(ShizukuRecordingDecision.useShizuku(true, ShizukuStatus.READY, null))
        assertFalse(ShizukuRecordingDecision.useShizuku(true, ShizukuStatus.NOT_RUNNING, ShizukuSources.PLAYBACK))
    }

    @Test fun whatsappDefaultsTryOutputBeforeSplitTelephony() {
        assertEquals(listOf(ShizukuSources.VOICE_CALL, ShizukuSources.REMOTE_SUBMIX, ShizukuSources.PLAYBACK, ShizukuSources.UPLINK_DOWNLINK),
            ShizukuSources.fallbackOrder(CallType.WHATSAPP, null, 35))
    }

    @Test fun perCallTypeSavedChoiceComesFirstWithoutLosingOtherSources() {
        val phone = ShizukuSources.fallbackOrder(CallType.PHONE, ShizukuSources.UPLINK_DOWNLINK, 35)
        val whatsapp = ShizukuSources.fallbackOrder(CallType.WHATSAPP, ShizukuSources.PLAYBACK, 35)
        assertEquals(ShizukuSources.UPLINK_DOWNLINK, phone.first())
        assertEquals(ShizukuSources.PLAYBACK, whatsapp.first())
        assertEquals(4, phone.size)
        assertEquals(4, whatsapp.distinct().size)
    }

    @Test fun ordinaryAndInvalidChoicesNeverEnterShellSourceList() {
        for (preferred in listOf(AudioSources.MIC, -1, 999)) {
            val order = ShizukuSources.fallbackOrder(CallType.PHONE, preferred, 35)
            assertEquals(ShizukuSources.VOICE_CALL, order.first())
            assertTrue(order.all(ShizukuSources::isShizuku))
        }
    }

    @Test fun oldAndroidSkipsPrivilegedPlaybackButKeepsDirectSources() {
        for (sdk in listOf(26, 28, 29, 30, 31, 32)) {
            val order = ShizukuSources.fallbackOrder(CallType.WHATSAPP, ShizukuSources.PLAYBACK, sdk)
            assertFalse(ShizukuSources.PLAYBACK in order)
            assertTrue(ShizukuSources.REMOTE_SUBMIX in order)
        }
        assertTrue(ShizukuSources.PLAYBACK in ShizukuSources.fallbackOrder(CallType.WHATSAPP, null, 33))
    }

    @Test fun ordinaryFallbackPreservesChoiceAndFiltersPrivilegedAndUnsupportedSources() {
        val ordinary = AudioSources.fallbackOrder()
        assertEquals(listOf(AudioSources.MIC, AudioSources.VOICE_RECOGNITION, AudioSources.VOICE_COMMUNICATION, AudioSources.CAMCORDER),
            ShizukuRecordingDecision.normalOrder(AudioSources.MIC, ordinary))
        assertEquals(ordinary, ShizukuRecordingDecision.normalOrder(ShizukuSources.VOICE_CALL, ordinary))
        assertEquals(ordinary, ShizukuRecordingDecision.normalOrder(AudioSources.UNPROCESSED, ordinary))
    }

    @Test fun silenceRequiresFullFiveSecondWindow() {
        assertFalse(ShizukuRecordingDecision.shouldFallback(0, 0))
        assertFalse(ShizukuRecordingDecision.shouldFallback(4_999, 0))
        assertTrue(ShizukuRecordingDecision.shouldFallback(5_000, 0))
        assertTrue(ShizukuRecordingDecision.shouldFallback(5_001, ShizukuRecordingDecision.SILENCE_PEAK))
    }

    @Test fun aRemoteSignalInTheWindowPreventsSilenceFallback() {
        assertFalse(ShizukuRecordingDecision.shouldFallback(5_000, ShizukuRecordingDecision.SILENCE_PEAK + 1))
        assertFalse(ShizukuRecordingDecision.shouldFallback(60_000, 12_000))
    }

    @Test fun startupOrConnectionFailureFallsBackImmediatelyEvenWithSignal() {
        assertTrue(ShizukuRecordingDecision.shouldFallback(0, 0, failed = true))
        assertTrue(ShizukuRecordingDecision.shouldFallback(1_000, 20_000, failed = true))
    }

    @Test fun shellCalibrationDoesNotSuggestSpeakerUntilReadySourcesAreReviewed() {
        val sources = AudioSources.fallbackOrder() + ShizukuSources.all
        val ordinaryFailures = AudioSources.fallbackOrder().map { AudioTestResult(it, AudioTestOutcome.FAILED, true) }
        assertEquals(AudioTestRecommendation.KeepTesting, AudioTestDecision.recommend(sources, ordinaryFailures))
        val working = AudioTestResult(ShizukuSources.PLAYBACK, AudioTestOutcome.OTHER_SIDE_AUDIBLE, true)
        assertEquals(AudioTestRecommendation.SpeakerNotNeeded(ShizukuSources.PLAYBACK), AudioTestDecision.recommend(sources, ordinaryFailures + working))
        assertEquals(AudioTestRecommendation.KeepTesting, AudioTestDecision.recommend(sources, ordinaryFailures + working.copy(speakerWasOff = false)))
    }
}
