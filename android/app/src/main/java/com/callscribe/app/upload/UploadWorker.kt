package com.callscribe.app.upload

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.WorkerParameters
import com.callscribe.app.core.ApiUrlBuilder
import com.callscribe.app.data.EnhancementStatus
import com.callscribe.app.data.RecordingStatus
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SummaryEngine
import com.callscribe.app.data.SummaryState
import com.callscribe.app.summary.callActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataOutputStream

class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val store = RecordingStore(context)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString(KEY_RECORDING_ID) ?: return@withContext Result.failure()
        val pairing = runCatching { com.callscribe.app.data.AppSettings(applicationContext).pairing() }.getOrElse { return@withContext Result.failure() }
        val recording = store.all().firstOrNull { it.id == id } ?: return@withContext Result.failure()
        if (recording.audioDeleted) return@withContext Result.failure()
        if (applicationContext.callActive()) return@withContext Result.retry()
        store.update(id) { it.copy(status = RecordingStatus.UPLOADING, error = null,
            summaryEngine = SummaryEngine.DESKTOP, summaryState = SummaryState.SUMMARIZING) }

        runCatching {
            val boundary = "CallScribe-${System.currentTimeMillis()}"
            val plain = store.exportAudio(recording, original = recording.enhancementStatus == EnhancementStatus.FAILED)
            try {
                val connection = PinnedDesktopClient.open(ApiUrlBuilder.upload(pairing.address), pairing)
                try {
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    val mime = if (plain.extension == "wav") "audio/wav" else "audio/mp4"
                    val partHeader = "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"recording.${plain.extension}\"\r\nContent-Type: $mime\r\n\r\n"
                    val ending = "\r\n--$boundary--\r\n"
                    connection.setFixedLengthStreamingMode(partHeader.toByteArray(Charsets.UTF_8).size.toLong() + plain.length() + ending.toByteArray(Charsets.UTF_8).size)
                    connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
                    connection.setRequestProperty("X-CallScribe-Created-At", recording.createdAt.toString())
                    DataOutputStream(connection.outputStream).use { output ->
                        output.write(partHeader.toByteArray(Charsets.UTF_8))
                        plain.inputStream().use { it.copyTo(output) }
                        output.write(ending.toByteArray(Charsets.UTF_8))
                    }
                    if (connection.responseCode !in 200..299) error("Upload failed (${connection.responseCode})")
                    JSONObject(connection.inputStream.bufferedReader().use { reader ->
                        buildString {
                            val buffer = CharArray(4_096)
                            while (true) {
                                val count = reader.read(buffer)
                                if (count < 0) break
                                require(length + count <= 16_384) { "Invalid upload response" }
                                append(buffer, 0, count)
                            }
                        }
                    }).getString("id")
                } finally { connection.disconnect() }
            } finally { plain.delete() }
        }.fold(
            onSuccess = { noteId ->
                store.update(id) { it.copy(status = RecordingStatus.UPLOADING, noteId = noteId) }
                Result.success()
            },
            onFailure = {
                store.update(id) { it.copy(status = RecordingStatus.FAILED, summaryState = SummaryState.FAILED,
                    error = applicationContext.getString(com.callscribe.app.R.string.upload_error)) }
                if (runAttemptCount < 3) Result.retry() else Result.failure()
            }
        )
    }

    companion object {
        const val KEY_RECORDING_ID = "recordingId"

        fun constraints(): Constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .build()
    }
}
