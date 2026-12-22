package com.callscribe.app.enhance

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.EnhancementStatus
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class EnhanceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString(KEY_ID) ?: return@withContext Result.failure()
        // A local-only job and a later manual send may overlap. Publish only one enhanced copy.
        lock.withLock {
            try {
                val job = currentCoroutineContext()
                EnhancementTask(applicationContext).run(id) { job.ensureActive() }
                Result.success()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                RecordingStore(applicationContext).update(id) { it.copy(enhancementStatus = EnhancementStatus.FAILED) }
                // Enhancement is optional: a failure must not cancel the desktop upload chained after it.
                if (runAttemptCount < 2) Result.retry() else Result.success()
            }
        }
    }

    companion object {
        private val lock = Mutex()
        const val KEY_ID = "recordingId"

        internal fun request(context: Context, recording: Recording): androidx.work.OneTimeWorkRequest? {
            val enabled = AppSettings(context).smartEnhance
            val current = RecordingStore(context).update(recording.id) {
                when {
                    EnhancementPolicy.needed(it, enabled) -> it.copy(enhancementStatus = EnhancementStatus.PENDING)
                    !enabled && it.enhancedFilePath == null -> it.copy(enhancementStatus = EnhancementStatus.NONE)
                    else -> it
                }
            } ?: return null
            if (!EnhancementPolicy.needed(current, enabled)) return null
            return OneTimeWorkRequestBuilder<EnhanceWorker>()
                .setInputData(Data.Builder().putString(KEY_ID, recording.id).build())
                .addTag("callscribe-enhance-${recording.id}").build()
        }

        fun enqueue(context: Context, recording: Recording): androidx.work.Operation? {
            val work = request(context, recording) ?: return null
            return WorkManager.getInstance(context).enqueueUniqueWork("recording-enhance-${recording.id}", ExistingWorkPolicy.KEEP, work)
        }
    }
}
