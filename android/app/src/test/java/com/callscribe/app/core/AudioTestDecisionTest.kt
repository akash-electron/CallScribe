package com.callscribe.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AudioTestDecisionTest {
    private val sources = AudioSources.fallbackOrder()

    private fun result(source: Int, outcome: AudioTestOutcome, speakerWasOff: Boolean = true) =
        AudioTestResult(source, outcome, speakerWasOff)

    @Test fun everySupportedSourceCanProveSpeakerIsNotNeeded() {
        for (source in AudioSources.fallbackOrder(supportsUnprocessed = true)) {
            assertEquals(
                AudioTestRecommendation.SpeakerNotNeeded(source),
                AudioTestDecision.recommend(AudioSources.fallbackOrder(true), listOf(result(source, AudioTestOutcome.OTHER_SIDE_AUDIBLE)))
            )
        }
    }

    @Test fun oneWorkingSourceWinsOverAllTheFailures() {
        val results = sources.map { result(it, if (it == AudioSources.CAMCORDER) AudioTestOutcome.OTHER_SIDE_AUDIBLE else AudioTestOutcome.FAILED) }
        assertEquals(AudioTestRecommendation.SpeakerNotNeeded(AudioSources.CAMCORDER), AudioTestDecision.recommend(sources, results))
    }

    @Test fun remembersTheChosenWorkingSourceWhenSeveralWork() {
        val results = sources.map { result(it, AudioTestOutcome.OTHER_SIDE_AUDIBLE) }
        assertEquals(AudioTestRecommendation.SpeakerNotNeeded(AudioSources.MIC), AudioTestDecision.recommend(sources, results, AudioSources.MIC))
    }

    @Test fun aPreferredSourceThatFailedCannotReplaceAWorkingSource() {
        val results = listOf(result(AudioSources.MIC, AudioTestOutcome.FAILED), result(AudioSources.VOICE_COMMUNICATION, AudioTestOutcome.OTHER_SIDE_AUDIBLE))
        assertEquals(AudioTestRecommendation.SpeakerNotNeeded(AudioSources.VOICE_COMMUNICATION), AudioTestDecision.recommend(sources, results, AudioSources.MIC))
    }

    @Test fun onlySuggestsOptInAfterEverySourceHasBeenReviewedOrFailed() {
        val results = sources.map { result(it, AudioTestOutcome.OTHER_SIDE_MISSING) }
        assertEquals(AudioTestRecommendation.OfferAutoSpeaker, AudioTestDecision.recommend(sources, results))
        assertEquals(AudioTestRecommendation.KeepTesting, AudioTestDecision.recommend(sources, results.dropLast(1)))
    }

    @Test fun anUnplayedOrRunningTestCannotTriggerTheSpeakerSuggestion() {
        for (pending in listOf(AudioTestOutcome.RECORDING, AudioTestOutcome.NEEDS_REVIEW, AudioTestOutcome.INTERRUPTED)) {
            val results = sources.mapIndexed { index, source -> result(source, if (index == 0) pending else AudioTestOutcome.OTHER_SIDE_MISSING) }
            assertEquals(AudioTestRecommendation.KeepTesting, AudioTestDecision.recommend(sources, results))
        }
    }

    @Test fun aTestWithSpeakerOnCannotProveSpeakerIsUnnecessaryOrExhaustPrivateTests() {
        val audible = sources.map { result(it, AudioTestOutcome.OTHER_SIDE_AUDIBLE, speakerWasOff = false) }
        val missing = sources.map { result(it, AudioTestOutcome.OTHER_SIDE_MISSING, speakerWasOff = false) }
        assertEquals(AudioTestRecommendation.KeepTesting, AudioTestDecision.recommend(sources, audible))
        assertEquals(AudioTestRecommendation.KeepTesting, AudioTestDecision.recommend(sources, missing))
    }

    @Test fun unsupportedSourcesCannotSelectARecordingSource() {
        assertEquals(AudioTestRecommendation.KeepTesting, AudioTestDecision.recommend(sources, listOf(result(AudioSources.UNPROCESSED, AudioTestOutcome.OTHER_SIDE_AUDIBLE))))
    }

    @Test fun supportedUnprocessedMustBeTestedBeforeOfferingSpeaker() {
        val results = sources.map { result(it, AudioTestOutcome.OTHER_SIDE_MISSING) }
        assertEquals(AudioTestRecommendation.KeepTesting, AudioTestDecision.recommend(AudioSources.fallbackOrder(true), results))
        assertEquals(AudioTestRecommendation.OfferAutoSpeaker, AudioTestDecision.recommend(AudioSources.fallbackOrder(true), results + result(AudioSources.UNPROCESSED, AudioTestOutcome.FAILED)))
    }

    @Test fun retestingReplacesAnOlderPositiveResult() {
        val results = sources.map { result(it, AudioTestOutcome.OTHER_SIDE_MISSING) }
        val positive = results + result(AudioSources.MIC, AudioTestOutcome.OTHER_SIDE_AUDIBLE)
        assertEquals(AudioTestRecommendation.SpeakerNotNeeded(AudioSources.MIC), AudioTestDecision.recommend(sources, positive))
        assertEquals(AudioTestRecommendation.KeepTesting, AudioTestDecision.recommend(sources, positive + result(AudioSources.MIC, AudioTestOutcome.RECORDING)))
    }

    @Test fun noSourcesOrNoResultsCannotSuggestSpeaker() {
        assertEquals(AudioTestRecommendation.KeepTesting, AudioTestDecision.recommend(emptyList(), emptyList()))
        assertEquals(AudioTestRecommendation.KeepTesting, AudioTestDecision.recommend(sources, emptyList()))
    }
}
