package com.callscribe.app.recording

import com.callscribe.app.core.AudioTestOutcome
import com.callscribe.app.core.AudioTestResult
import com.callscribe.app.core.CallType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class AudioTestSample(
    val result: AudioTestResult,
    val filePath: String,
    val playedToEnd: Boolean = false,
    val error: String? = null,
    val peak: Int = 0,
    val themPeak: Int = 0,
    val remoteMeterAvailable: Boolean = true
)

/** Shared with the foreground recorder so opening WhatsApp does not interrupt a test. */
object AudioTestSession {
    @Volatile
    var isActive = false
        private set

    private val mutableSamples = MutableStateFlow<Map<Int, AudioTestSample>>(emptyMap())
    val samples = mutableSamples.asStateFlow()
    var callType: CallType = CallType.PHONE
        private set
    private val samplesByType = mutableMapOf<CallType, Map<Int, AudioTestSample>>()

    fun begin() { isActive = true }
    fun end() {
        isActive = false
        // Retain the in-process review results, but never retain finished test audio.
        samplesByType.keys.toList().forEach { type ->
            samplesByType[type] = samplesByType[type].orEmpty().mapValues { (_, sample) -> discardFinishedClip(sample) }
        }
        mutableSamples.value = mutableSamples.value.mapValues { (_, sample) -> discardFinishedClip(sample) }
    }

    fun clear() {
        end()
        samplesByType.clear()
        mutableSamples.value = emptyMap()
    }

    fun selectCallType(type: CallType) {
        if (type == callType) return
        check(mutableSamples.value.values.none { it.result.outcome == AudioTestOutcome.RECORDING })
        samplesByType[callType] = mutableSamples.value
        callType = type
        mutableSamples.value = samplesByType[type].orEmpty()
    }

    fun start(source: Int, filePath: String) {
        mutableSamples.value[source]?.filePath?.takeIf(String::isNotBlank)?.let { File(it).delete() }
        mutableSamples.value = mutableSamples.value + (source to AudioTestSample(
            AudioTestResult(source, AudioTestOutcome.RECORDING, speakerWasOff = true), filePath
        ))
    }

    fun finish(source: Int, hasAudio: Boolean, error: String? = null, peak: Int = 0, themPeak: Int = 0, remoteMeterAvailable: Boolean = true) {
        update(source) { sample ->
            sample.copy(
                result = sample.result.copy(outcome = if (hasAudio) AudioTestOutcome.NEEDS_REVIEW else AudioTestOutcome.FAILED),
                error = if (hasAudio) null else error ?: "This source could not record on this phone. Try another source.",
                peak = peak,
                themPeak = themPeak,
                remoteMeterAvailable = remoteMeterAvailable
            )
        }
        if (!hasAudio || !isActive) discardClip(source)
    }

    fun interrupt(source: Int) {
        update(source) { sample ->
            sample.copy(result = sample.result.copy(outcome = AudioTestOutcome.INTERRUPTED), error = "Test interrupted. Record this source again.")
        }
        discardClip(source)
    }

    fun listened(source: Int) {
        update(source) { it.copy(playedToEnd = true) }
        discardClip(source)
    }

    fun discardClip(source: Int) {
        update(source) { sample ->
            sample.filePath.takeIf(String::isNotBlank)?.let { File(it).delete() }
            sample.copy(filePath = "")
        }
    }

    private fun discardFinishedClip(sample: AudioTestSample): AudioTestSample {
        if (sample.result.outcome == AudioTestOutcome.RECORDING) return sample
        sample.filePath.takeIf(String::isNotBlank)?.let { File(it).delete() }
        return sample.copy(filePath = "")
    }

    fun markOtherSide(source: Int, audible: Boolean) {
        update(source) { sample ->
            if (!sample.playedToEnd || sample.result.outcome in setOf(AudioTestOutcome.RECORDING, AudioTestOutcome.FAILED, AudioTestOutcome.INTERRUPTED)) sample
            else sample.copy(result = sample.result.copy(
                outcome = if (audible) AudioTestOutcome.OTHER_SIDE_AUDIBLE else AudioTestOutcome.OTHER_SIDE_MISSING
            ))
        }
    }

    private fun update(source: Int, transform: (AudioTestSample) -> AudioTestSample) {
        val sample = mutableSamples.value[source] ?: return
        mutableSamples.value = mutableSamples.value + (source to transform(sample))
    }
}
