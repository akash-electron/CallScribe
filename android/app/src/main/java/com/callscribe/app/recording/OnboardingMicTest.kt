package com.callscribe.app.recording

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

enum class MicTestPhase { IDLE, STARTING, RECORDING, PLAYING, FINISHED, FAILED, INTERRUPTED }

data class MicTestState(val phase: MicTestPhase = MicTestPhase.IDLE, val level: Float = 0f, val secondsLeft: Int = 5) {
    val busy: Boolean get() = phase in setOf(MicTestPhase.STARTING, MicTestPhase.RECORDING, MicTestPhase.PLAYING)
}

/** Foreground-only microphone check. Temporary audio never enters the recordings/upload store. */
class OnboardingMicTest(private val context: Context) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(MicTestState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null

    @SuppressLint("MissingPermission") // Rechecked immediately before opening the recorder.
    fun start() {
        if (job?.isActive == true) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            RecordingService.isRecording.value || AudioTestSession.isActive) {
            mutableState.value = MicTestState(MicTestPhase.FAILED)
            return
        }
        mutableState.value = MicTestState(MicTestPhase.STARTING)
        job = scope.launch {
            var clip: File? = null
            var recorder: MediaRecorder? = null
            var player: MediaPlayer? = null
            var recordingStarted = false
            try {
                withContext(Dispatchers.IO) {
                    clip = File.createTempFile("audio-test-onboarding-", ".m4a", context.cacheDir)
                    @Suppress("DEPRECATION")
                    val capture = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
                    recorder = capture
                    capture.setAudioSource(MediaRecorder.AudioSource.MIC)
                    capture.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    capture.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    capture.setAudioSamplingRate(44_100)
                    capture.setAudioEncodingBitRate(96_000)
                    capture.setOutputFile(checkNotNull(clip).absolutePath)
                    capture.prepare()
                    capture.start()
                    recordingStarted = true
                }
                val capture = checkNotNull(recorder)
                val began = SystemClock.elapsedRealtime()
                while (SystemClock.elapsedRealtime() - began < 5_000) {
                    val elapsed = SystemClock.elapsedRealtime() - began
                    val level = withContext(Dispatchers.IO) { capture.maxAmplitude / 32768f }
                    mutableState.value = MicTestState(MicTestPhase.RECORDING, level.coerceIn(0f, 1f), ceil((5_000 - elapsed) / 1000.0).toInt())
                    delay(100)
                }
                withContext(Dispatchers.IO) {
                    capture.stop()
                    recordingStarted = false
                    capture.release()
                    recorder = null
                }
                check(checkNotNull(clip).length() > 32)
                mutableState.value = MicTestState(MicTestPhase.PLAYING)
                val playback = MediaPlayer()
                player = playback
                playback.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                playback.setDataSource(checkNotNull(clip).absolutePath)
                suspendCancellableCoroutine { continuation ->
                    playback.setOnPreparedListener {
                        if (continuation.isActive) runCatching { it.start() }.onFailure { error ->
                            if (continuation.isActive) continuation.resumeWithException(error)
                        }
                    }
                    playback.setOnCompletionListener { if (continuation.isActive) continuation.resume(Unit) }
                    playback.setOnErrorListener { _, _, _ ->
                        if (continuation.isActive) continuation.resumeWithException(IllegalStateException("Microphone test playback failed"))
                        true
                    }
                    playback.prepareAsync()
                }
                mutableState.value = MicTestState(MicTestPhase.FINISHED)
            } catch (cancelled: CancellationException) {
                mutableState.value = MicTestState(MicTestPhase.INTERRUPTED)
                throw cancelled
            } catch (_: Exception) {
                mutableState.value = MicTestState(MicTestPhase.FAILED)
            } finally {
                try { player?.release() } catch (_: RuntimeException) { /* Continue cleaning the clip. */ }
                withContext(NonCancellable + Dispatchers.IO) {
                    recorder?.let { capture ->
                        if (recordingStarted) try { capture.stop() } catch (_: RuntimeException) { /* Discard incomplete audio. */ }
                        try { capture.release() } catch (_: RuntimeException) { /* Always remove the temporary clip. */ }
                    }
                    clip?.delete()
                }
            }
        }
    }

    fun stop() { job?.cancel() }
    override fun close() { scope.cancel() }
}
