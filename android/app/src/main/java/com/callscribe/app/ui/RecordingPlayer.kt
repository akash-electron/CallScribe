package com.callscribe.app.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class PlaybackState(
    val loading: Boolean = false, val playing: Boolean = false, val ready: Boolean = false,
    val positionMs: Long = 0, val durationMs: Long = 0, val speed: Float = 1f, val failed: Boolean = false
)

/** Owns only its decrypted playback copy. Never opens a sealed file with MediaPlayer. */
internal class RecordingPlayer(context: Context) : AutoCloseable {
    private val appContext = context.applicationContext
    private val store = RecordingStore(appContext)
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
        .setWillPauseWhenDucked(true).setOnAudioFocusChangeListener { change ->
            if (change != AudioManager.AUDIOFOCUS_GAIN) pause()
        }.build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loadJob: Job? = null
    private var ticker: Job? = null
    private var player: MediaPlayer? = null
    private var file: File? = null
    private val mutableState = MutableStateFlow(PlaybackState())
    val state = mutableState.asStateFlow()

    fun toggle(recording: Recording, original: Boolean = false) {
        if (state.value.playing) { pause(); return }
        if (state.value.loading) return
        if (state.value.ready) { start(); return }
        mutableState.value = state.value.copy(loading = true, failed = false)
        loadJob = scope.launch {
            var exported: File? = null
            try {
                // Keep ownership even if cancellation happens as IO returns.
                withContext(Dispatchers.IO) { exported = store.exportAudio(recording, playback = true, original = original) }
                file = exported
                exported = null
                val next = MediaPlayer()
                player = next
                next.setAudioAttributes(attributes)
                next.setDataSource(file!!.absolutePath)
                next.setOnPreparedListener { prepared ->
                    if (player === prepared) {
                        mutableState.value = state.value.copy(ready = true, loading = false, durationMs = prepared.duration.toLong().coerceAtLeast(0))
                        val position = state.value.positionMs.takeIf { it < state.value.durationMs } ?: 0
                        seek(position)
                        start()
                    }
                }
                next.setOnCompletionListener { completed ->
                    if (player === completed) {
                        mutableState.value = state.value.copy(positionMs = state.value.durationMs)
                        release()
                    }
                }
                next.setOnErrorListener { failed, _, _ -> if (player === failed) fail(); true }
                next.prepareAsync()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { fail() }
            finally { exported?.delete() }
        }
    }

    private fun start() {
        val current = player ?: return
        if (audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { fail(); return }
        runCatching {
            current.playbackParams = current.playbackParams.setSpeed(state.value.speed)
            current.start()
            mutableState.value = state.value.copy(playing = true, failed = false)
            ticker?.cancel()
            ticker = scope.launch {
                while (player === current && state.value.playing) {
                    mutableState.value = state.value.copy(positionMs = current.currentPosition.toLong())
                    delay(250)
                }
            }
        }.onFailure { fail() }
    }

    fun pause() {
        if (state.value.ready) runCatching { player?.pause() }.onFailure { fail() }
        ticker?.cancel()
        mutableState.value = state.value.copy(playing = false)
        audioManager.abandonAudioFocusRequest(focus)
    }

    fun seek(position: Long) {
        val bounded = position.coerceIn(0, state.value.durationMs)
        if (state.value.ready) runCatching { player?.seekTo(bounded, MediaPlayer.SEEK_CLOSEST) }.onFailure { fail() }
        mutableState.value = state.value.copy(positionMs = bounded)
    }

    fun speed(value: Float) {
        val wasPlaying = state.value.playing
        mutableState.value = state.value.copy(speed = value)
        if (state.value.ready) runCatching {
            player?.let { it.playbackParams = it.playbackParams.setSpeed(value); if (!wasPlaying) it.pause() }
        }.onFailure { fail() }
    }

    private fun fail() { release(); mutableState.value = state.value.copy(failed = true) }

    fun release() {
        loadJob?.cancel()
        ticker?.cancel()
        player?.setOnPreparedListener(null)
        player?.setOnCompletionListener(null)
        player?.setOnErrorListener(null)
        player?.release()
        player = null
        file?.delete()
        file = null
        audioManager.abandonAudioFocusRequest(focus)
        mutableState.value = state.value.copy(ready = false, playing = false, loading = false, failed = false)
    }

    override fun close() { release(); scope.cancel() }
}
