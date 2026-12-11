package com.callscribe.app.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

class PrivacyMaintenance(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            cleanTemporaryAudio(applicationContext)
            RecordingStore(applicationContext).maintain(AppSettings(applicationContext).retentionDays)
            Result.success()
        } catch (_: Exception) { Result.retry() }
    }

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork("privacy-maintenance-startup", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<PrivacyMaintenance>().build())
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("privacy-maintenance", ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<PrivacyMaintenance>(1, TimeUnit.DAYS).build())
        }

        fun cleanShareLater(context: Context) {
            WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<PrivacyMaintenance>().setInitialDelay(16, TimeUnit.MINUTES).build())
        }

        fun cleanTemporaryAudio(context: Context, startup: Boolean = false) {
            val now = System.currentTimeMillis()
            listOf("shared-audio" to 15 * 60_000L, "upload-audio" to 15 * 60_000L).forEach { (name, age) ->
                File(context.cacheDir, name).listFiles()?.filter { startup || now - it.lastModified() >= age }?.forEach { it.delete() }
            }
            if (startup) context.cacheDir.listFiles()?.filter { it.name.startsWith("audio-test-") }?.forEach { it.delete() }
            // Playback files are removed on stop/leave; also recover after process death.
            if (startup) File(context.cacheDir, "playback-audio").listFiles()?.forEach { it.delete() }
            if (startup) File(context.noBackupFilesDir, "enhance-staging").listFiles()?.forEach { directory ->
                directory.listFiles()?.forEach { it.delete() }
                directory.delete()
            }
            // Failed copies can be retried from their untouched OEM source after process death.
            if (startup) File(context.noBackupFilesDir, "import-staging").listFiles()?.forEach { file ->
                val referenced = RecordingStore(context).all().any { it.filePath == file.absolutePath }
                if (!referenced) file.delete()
            }
        }
    }
}
