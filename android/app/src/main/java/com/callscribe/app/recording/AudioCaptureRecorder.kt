package com.callscribe.app.recording

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaMuxer
import java.io.File

/** Small PCM -> AAC/MP4 encoder. Keeping this in the app avoids a third-party recorder dependency. */
class AudioCaptureRecorder(
    private val output: File,
    private val audioSource: Int
) {
    private val capture = PcmAacRecorder(44_100, createInput = {
        val minBuffer = AudioRecord.getMinBufferSize(44_100, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer > 0) { "Unsupported audio format" }
        val audio = try {
            AudioRecord(audioSource, 44_100, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer * 2, 8_192))
        } catch (denied: SecurityException) {
            throw IllegalStateException("Allow microphone permission in Android Settings, then try again", denied)
        }
        try {
            check(audio.state == AudioRecord.STATE_INITIALIZED) { "Audio source unavailable" }
            audio.startRecording()
            check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Audio source could not start" }
        } catch (failure: Exception) {
            audio.release()
            throw failure
        }
        object : PcmInput {
            override val channels = 1
            override fun read(buffer: ShortArray) = audio.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
            override fun stop() { runCatching { audio.stop() } }
            override fun close() { stop(); audio.release() }
        }
    }, createMuxer = {
        output.parentFile?.mkdirs()
        MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    })

    val hasAudio: Boolean get() = capture.hasAudio && output.length() >= 32
    val error: String? get() = capture.error
    val peak: Int get() = capture.peak
    val level: Int get() = capture.level
    val isRunning: Boolean get() = capture.isRunning
    val isTerminated: Boolean get() = capture.isTerminated
    fun start(): Boolean = capture.start()
    fun stop() = capture.stop()
}
