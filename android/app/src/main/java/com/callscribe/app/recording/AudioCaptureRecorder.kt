package com.callscribe.app.recording

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaMuxer
import java.io.File

/** Small PCM -> AAC/MP4 encoder. Keeping this in the app avoids a third-party recorder dependency. */
class AudioCaptureRecorder(
    private val output: File,
    private val audioSource: Int,
    private val sampleRate: Int = 44_100,
    gain: Int = 1,
    private val hints: (() -> AutoCloseable)? = null
) {
    private val hintLock = Any()
    private var hintLease: AutoCloseable? = null
    private var hintsStopped = false
    private val capture = PcmAacRecorder(sampleRate, createInput = {
        val minBuffer = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer > 0) { "Unsupported audio format" }
        val audio = try {
            AudioRecord(audioSource, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer * 2, 8_192))
        } catch (denied: SecurityException) {
            throw IllegalStateException("Allow microphone permission in Android Settings, then try again", denied)
        }
        try {
            check(audio.state == AudioRecord.STATE_INITIALIZED) { "Audio source unavailable" }
            audio.startRecording()
            check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Audio source could not start" }
            synchronized(hintLock) {
                check(!hintsStopped) { "Recording stopped" }
                hintLease = hints?.invoke() // Hints are applied only after AudioRecord is recording.
            }
        } catch (failure: Exception) {
            restoreHints()
            runCatching { audio.stop() }
            audio.release()
            throw failure
        }
        object : PcmInput {
            override val channels = 1
            override fun read(buffer: ShortArray) = audio.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
            override fun stop() { runCatching { audio.stop() } }
            override fun close() {
                try { stop(); audio.release() } finally { restoreHints() }
            }
        }
    }, createMuxer = {
        output.parentFile?.mkdirs()
        MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }, gain = gain)

    val hasAudio: Boolean get() = capture.hasAudio && output.length() >= 32
    val error: String? get() = capture.error
    val peak: Int get() = capture.peak
    val level: Int get() = capture.level
    val rms: Double get() = capture.rms
    val sampleCount: Long get() = capture.sampleCount
    val isRunning: Boolean get() = capture.isRunning
    val isTerminated: Boolean get() = capture.isTerminated
    fun start(): Boolean = capture.start()
    fun stop() { try { capture.stop() } finally { restoreHints() } }

    /** Synchronous service-death cleanup, also safe before asynchronous startup finishes. */
    fun restoreHints() = synchronized(hintLock) {
        hintsStopped = true
        hintLease?.close()
        hintLease = null
    }
}
