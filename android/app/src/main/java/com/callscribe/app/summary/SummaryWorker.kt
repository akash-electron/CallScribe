package com.callscribe.app.summary

import android.content.Context
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import androidx.work.BackoffPolicy
import java.util.concurrent.TimeUnit
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallType
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.EnhancementStatus
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SummaryEngine
import com.callscribe.app.data.SummaryState
import com.callscribe.app.recording.RecordingService
import com.callscribe.app.upload.RecordingProcessing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal const val MODELS_AVAILABLE = false

internal fun AppSettings.shouldSummarize(recording: Recording): Boolean {
    val app = CallApp.entries.find { it.name == recording.callApp }
        ?: if (recording.callType == CallType.PHONE) CallApp.PHONE else CallApp.WHATSAPP
    return autoSummary.decide(recording.caller, app)
}

internal fun Context.callActive(): Boolean = RecordingService.isRecording.value || RecordingService.activeCall.value != null ||
    getSystemService(AudioManager::class.java).mode in setOf(AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION)

class SummaryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private class Deferred : Exception()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString("id") ?: return@withContext Result.failure()
        val settings = AppSettings(applicationContext)
        val store = RecordingStore(applicationContext)
        val recording = store.all().find { it.id == id } ?: return@withContext Result.failure()
        val engine = recording.summaryEngine ?: return@withContext Result.failure()
        val cloud = settings.cloud
        val job = currentCoroutineContext()
        fun checkAllowed() {
            job.ensureActive()
            check(engine == settings.summaryEngine && engine.name == inputData.getString("engine"))
            if (engine == SummaryEngine.CLOUD) check(settings.cloudRevision == inputData.getString("revision"))
            check(store.all().any { it.id == id })
            if (applicationContext.callActive() || settings.summaryCharging &&
                !applicationContext.getSystemService(BatteryManager::class.java).isCharging) throw Deferred()
            if (engine == SummaryEngine.CLOUD && settings.summaryWifi) {
                val network = applicationContext.getSystemService(ConnectivityManager::class.java)
                if (network.getNetworkCapabilities(network.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) throw Deferred()
            }
        }
        try {
            if (inputData.getBoolean("auto", false) && !settings.shouldSummarize(recording)) {
                store.update(id) { it.copy(summaryState = SummaryState.NONE) }
                return@withContext Result.success()
            }
            checkAllowed()
            if (engine == SummaryEngine.DESKTOP) {
                settings.pairing()
                RecordingProcessing.enqueue(applicationContext, recording).result.get()
                return@withContext Result.success()
            }
            val transcript = recording.transcript?.takeIf { it.isNotBlank() } ?: run {
                store.update(id) { it.copy(summaryState = SummaryState.TRANSCRIBING) }
                val transcriber: Transcriber = UnavailableTranscriber
                // The stub fails before reading audio. Avoid creating a decrypted copy for it.
                val file = if (MODELS_AVAILABLE) store.exportAudio(recording, original = recording.enhancementStatus != EnhancementStatus.READY)
                    else java.io.File(recording.filePath)
                try {
                    transcriber.transcribe(file, "auto") { progress ->
                        checkAllowed()
                        store.update(id) { it.copy(summaryProgress = progress.coerceIn(0, 100)) }
                    }
                } finally { if (MODELS_AVAILABLE) file.delete() }
            }
            checkAllowed()
            check(engine == SummaryEngine.CLOUD)
            store.update(id) { it.copy(summaryState = SummaryState.SUMMARIZING, transcript = transcript) }
            val result = CloudSummarizer(cloud, checkAllowed = ::checkAllowed).summarize(transcript, SummaryMeta())
            checkAllowed()
            store.update(id) { it.copy(summaryState = SummaryState.DONE, summaryProgress = 100,
                title = result.title, summary = result.summary, actionChecks = emptyMap()) }
            Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Deferred) {
            store.update(id) { it.copy(summaryState = SummaryState.QUEUED) }
            Result.retry()
        } catch (_: Exception) {
            store.update(id) { it.copy(summaryState = SummaryState.FAILED) }
            Result.failure()
        }
    }

    companion object {
        fun enqueue(context: Context, recording: Recording, auto: Boolean = false): androidx.work.Operation? {
            val settings = AppSettings(context)
            val engine = settings.summaryEngine
            val constraints = Constraints.Builder().setRequiresCharging(settings.summaryCharging)
            if (engine == SummaryEngine.CLOUD) constraints.setRequiredNetworkType(NetworkType.CONNECTED)
            val work = OneTimeWorkRequestBuilder<SummaryWorker>().setConstraints(constraints.build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
                .setInputData(workDataOf("id" to recording.id, "auto" to auto, "engine" to engine.name,
                    "revision" to settings.cloudRevision)).build()
            RecordingStore(context).update(recording.id) {
                it.copy(summaryState = SummaryState.QUEUED, summaryProgress = 0, summaryEngine = engine)
            } ?: return null
            return WorkManager.getInstance(context).enqueueUniqueWork("summary-${recording.id}", ExistingWorkPolicy.KEEP, work)
        }
    }
}
