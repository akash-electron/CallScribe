package com.callscribe.app.core

enum class AudioTestOutcome { RECORDING, NEEDS_REVIEW, OTHER_SIDE_AUDIBLE, OTHER_SIDE_MISSING, FAILED, INTERRUPTED }

data class AudioTestResult(
    val source: Int,
    val outcome: AudioTestOutcome,
    val speakerWasOff: Boolean
)

sealed interface AudioTestRecommendation {
    data object KeepTesting : AudioTestRecommendation
    data class SpeakerNotNeeded(val source: Int) : AudioTestRecommendation
    data object OfferAutoSpeaker : AudioTestRecommendation
}

object AudioTestDecision {
    fun recommend(
        sources: List<Int>,
        results: List<AudioTestResult>,
        preferredSource: Int? = null
    ): AudioTestRecommendation {
        val bySource = results.associateBy { it.source }
        val audibleSources = sources.filter { source ->
            bySource[source]?.let { it.speakerWasOff && it.outcome == AudioTestOutcome.OTHER_SIDE_AUDIBLE } == true
        }
        if (audibleSources.isNotEmpty()) {
            return AudioTestRecommendation.SpeakerNotNeeded(
                preferredSource?.takeIf { it in audibleSources } ?: audibleSources.first()
            )
        }
        val allTestedWithoutSpeaker = sources.isNotEmpty() && sources.all { source ->
            bySource[source]?.let {
                it.speakerWasOff && it.outcome in setOf(AudioTestOutcome.OTHER_SIDE_MISSING, AudioTestOutcome.FAILED)
            } == true
        }
        return if (allTestedWithoutSpeaker) AudioTestRecommendation.OfferAutoSpeaker else AudioTestRecommendation.KeepTesting
    }
}
