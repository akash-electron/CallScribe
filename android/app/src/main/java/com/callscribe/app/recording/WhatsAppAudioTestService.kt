package com.callscribe.app.recording

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.callscribe.app.R
import com.callscribe.app.core.AudioSources
import com.callscribe.app.core.WhatsAppAudioMatrix
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Sequential AudioRecord trials. No mode, audio focus, shell transport or automatic speaker changes. */
class WhatsAppAudioTestService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var capture: AudioCaptureRecorder? = null
    private var speaker: ManualTestSpeaker? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { job?.cancel(); if (job == null) stopSelf(); return START_NOT_STICKY }
        if (job != null) return START_NOT_STICKY
        if (!WhatsAppAudioTest.state.value.running || WhatsAppAudioTest.state.value.callApp == null) { stopSelf(); return START_NOT_STICKY }
        try { foreground() }
        catch (_: RuntimeException) { WhatsAppAudioTest.finished("START_FAILED"); stopSelf(); return START_NOT_STICKY }
        job = scope.launch {
            try { recordMatrix() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { WhatsAppAudioTest.finished("EXPORT_FAILED") }
            finally {
                capture?.restoreHints()
                speaker?.close()
                WhatsAppAudioTest.finished(WhatsAppAudioTest.state.value.error)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun recordMatrix() {
        val options = WhatsAppAudioTest.state.value
        val store = WhatsAppAudioTestStore(this)
        val setups = WhatsAppAudioMatrix.setups(AudioSources.UNPROCESSED in AudioSourceSupport.available(this), options.gain)
        var run = MatrixRun(SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(Date()),
            setups.mapIndexed { index, setup -> MatrixSample(index + 1, setup) }, options.manualSpeaker)

        suspend fun persist() {
            run = withContext(Dispatchers.IO) {
                try { store.save(run) }
                catch (_: Exception) { run.copy(error = "EXPORT_FAILED").also { store.saveIndex(it) } }
            }
            WhatsAppAudioTest.updateRun(run)
        }

        try {
            speaker = ManualTestSpeaker(getSystemService(AudioManager::class.java))
            if (options.manualSpeaker && speaker?.enable() != true) run = run.copy(error = "SPEAKER_FAILED")
            persist()
            for (planned in run.samples.toList()) {
                if (WhatsAppAudioTest.state.value.callApp == null) break
                var sample = planned.copy(outcome = MatrixOutcome.RECORDING)
                run = run.copy(samples = run.samples.map { if (it.index == sample.index) sample else it })
                persist()
                foreground(sample.fileName)
                val staging = File(noBackupFilesDir, "matrix-${run.timestamp}-${sample.index}.m4a")
                val recorder = AudioCaptureRecorder(staging, sample.setup.source, sampleRate = 48_000, gain = sample.setup.gain,
                    hints = if (sample.setup.hints) ({ VendorAudioHints.lease(this) }) else null)
                capture = recorder
                var started = false
                var interrupted = true
                var startAt = 0L
                try {
                    withContext(Dispatchers.IO) { started = recorder.start() }
                    if (started) {
                        startAt = SystemClock.elapsedRealtime()
                        while (recorder.isRunning && SystemClock.elapsedRealtime() - startAt < WhatsAppAudioMatrix.SEGMENT_MS) delay(50)
                    }
                    interrupted = false
                } finally {
                    withContext(NonCancellable) {
                        withContext(Dispatchers.IO) { recorder.stop() }
                        val duration = if (startAt == 0L) 0 else (recorder.sampleCount * 1000 / 48_000)
                        sample = sample.copy(startSucceeded = started, rms = recorder.rms, peak = recorder.peak, durationMs = duration,
                            outcome = when {
                                !started || !recorder.hasAudio || recorder.error != null -> MatrixOutcome.FAILED
                                interrupted -> MatrixOutcome.PARTIAL
                                else -> MatrixOutcome.RECORDED
                            }, error = when {
                                !started -> "START_FAILED"
                                recorder.error != null || !recorder.hasAudio -> "CAPTURE_FAILED"
                                interrupted -> "INTERRUPTED"
                                else -> null
                            })
                        if (recorder.hasAudio && recorder.isTerminated) {
                            sample = try { sample.copy(uri = withContext(Dispatchers.IO) { store.export(run, sample, staging) }) }
                            catch (_: Exception) { sample.copy(outcome = MatrixOutcome.FAILED, error = "EXPORT_FAILED") }
                        }
                        if (recorder.isTerminated) staging.delete()
                        capture = null
                        run = run.copy(samples = run.samples.map { if (it.index == sample.index) sample else it })
                        persist()
                    }
                }
                // Never overlap a subsequent AudioRecord with a driver that failed to stop.
                if (!recorder.isTerminated) { run = run.copy(error = "CAPTURE_FAILED"); break }
            }
            run = run.copy(complete = run.samples.none { it.outcome == MatrixOutcome.PENDING || it.outcome == MatrixOutcome.RECORDING })
        } finally {
            withContext(NonCancellable) {
                capture?.restoreHints()
                speaker?.close()
                run = run.copy(samples = run.samples.map { sample ->
                    if (sample.outcome == MatrixOutcome.RECORDING) sample.copy(outcome = MatrixOutcome.FAILED, error = "INTERRUPTED") else sample
                })
                persist()
            }
        }
    }

    private fun foreground(fileName: String? = null) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.matrix_title), NotificationManager.IMPORTANCE_LOW))
        val notification = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.matrix_title))
            .setContentText(fileName ?: getString(R.string.matrix_running))
            .setStyle(NotificationCompat.BigTextStyle().bigText(getString(R.string.matrix_running)))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setOngoing(true)
            .addAction(0, getString(R.string.stop), PendingIntent.getService(this, 0,
                Intent(this, WhatsAppAudioTestService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build()
        if (Build.VERSION.SDK_INT >= 30) startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(NOTIFICATION, notification)
    }

    override fun onDestroy() {
        // Restore synchronously before waiting for AAC finalization on the IO dispatcher.
        capture?.restoreHints()
        speaker?.close()
        job?.cancel()
        job?.invokeOnCompletion { scope.cancel() } ?: scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.callscribe.app.action.STOP_WHATSAPP_AUDIO_MATRIX"
        private const val CHANNEL = "whatsapp-audio-test"
        private const val NOTIFICATION = 24
    }
}

/** Called only for an explicit manual opt-in. The previous route is restored on every exit. */
private class ManualTestSpeaker(private val audio: AudioManager) : AutoCloseable {
    private var changed = false
    private var previous: AudioDeviceInfo? = null
    private var previousSpeaker = false

    @Suppress("DEPRECATION")
    fun enable(): Boolean = try {
        if (Build.VERSION.SDK_INT >= 31) {
            previous = audio.communicationDevice
            if (previous?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) true else {
                val speaker = audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (speaker == null) false else { changed = true; audio.setCommunicationDevice(speaker) }
            }
        } else {
            previousSpeaker = audio.isSpeakerphoneOn
            if (!previousSpeaker) { changed = true; audio.isSpeakerphoneOn = true }
            true
        }
    } catch (_: RuntimeException) { false }

    @Suppress("DEPRECATION")
    override fun close() {
        if (!changed) return
        changed = false
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val old = previous?.let { device -> audio.availableCommunicationDevices.firstOrNull { it.id == device.id } }
                if (old == null) audio.clearCommunicationDevice() else audio.setCommunicationDevice(old)
            } else audio.isSpeakerphoneOn = previousSpeaker
        }
    }
}
