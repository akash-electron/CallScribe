package com.callscribe.app.upload

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.WorkerParameters
import com.callscribe.app.core.ApiUrlBuilder
import com.callscribe.app.data.RecordingStatus
import com.callscribe.app.data.RecordingStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataOutputStream

class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val store = RecordingStore(context)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString(KEY_RECORDING_ID) ?: return@withContext Result.failure()
        val base = inputData.getString(KEY_BASE_URL) ?: return@withContext Result.failure()
        val pairing = runCatching { com.callscribe.app.data.AppSettings(applicationContext).pairing() }.getOrElse { return@withContext Result.failure() }
        val recording = store.all().firstOrNull { it.id == id } ?: return@withContext Result.failure()
        if (recording.audioDeleted) return@withContext Result.failure()
        store.save(recording.copy(status = RecordingStatus.UPLOADING, error = null))

        runCatching {
            val boundary = "CallScribe-${System.currentTimeMillis()}"
            val plain = store.exportAudio(recording)
            val connection = PinnedDesktopClient.open(ApiUrlBuilder.upload(base), pairing)
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            try { DataOutputStream(connection.outputStream).use { output ->
                output.writeBytes("--$boundary\r\n")
                output.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"${recording.id}.m4a\"\r\n")
                output.writeBytes("Content-Type: audio/mp4\r\n\r\n")
                plain.inputStream().use { it.copyTo(output) }
                output.writeBytes("\r\n--$boundary--\r\n")
            } } finally { plain.delete(); connection.disconnect() }
            if (connection.responseCode !in 200..299) error("Upload failed (${connection.responseCode})")
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).getString("id")
        }.fold(
            onSuccess = { noteId ->
                store.save(recording.copy(status = RecordingStatus.UPLOADING, noteId = noteId))
                Result.success()
            },
            onFailure = { error ->
                store.save(recording.copy(status = RecordingStatus.FAILED, error = "Upload failed. Verify the desktop pairing and network connection."))
                if (runAttemptCount < 3) Result.retry() else Result.failure()
            }
        )
    }

    companion object {
        const val KEY_RECORDING_ID = "recordingId"
        const val KEY_BASE_URL = "baseUrl"
        const val KEY_TOKEN = "token"

        fun constraints(): Constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .build()
    }
}
