package com.callscribe.app.upload

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.callscribe.app.core.ApiUrlBuilder
import com.callscribe.app.data.RecordingStatus
import com.callscribe.app.data.RecordingStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

class NotePollWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val store = RecordingStore(context)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val recordingId = inputData.getString(KEY_RECORDING_ID) ?: return@withContext Result.failure()
        val base = inputData.getString(KEY_BASE_URL) ?: return@withContext Result.failure()
        val pairing = runCatching { com.callscribe.app.data.AppSettings(applicationContext).pairing() }.getOrElse { return@withContext Result.failure() }
        val recording = store.all().firstOrNull { it.id == recordingId } ?: return@withContext Result.failure()
        val noteId = recording.noteId ?: return@withContext Result.retry()
        runCatching {
            val connection = PinnedDesktopClient.open(ApiUrlBuilder.note(base, noteId), pairing)
            try { when (connection.responseCode) {
                HttpURLConnection.HTTP_ACCEPTED -> PollResult.NotReady
                in 200..299 -> PollResult.Ready(connection.inputStream.bufferedReader().use { it.readText() })
                else -> error("Notes failed (${connection.responseCode})")
            } } finally { connection.disconnect() }
        }.fold(
            onSuccess = { result ->
                when (result) {
                    PollResult.NotReady -> if (runAttemptCount < 30) Result.retry() else Result.failure()
                    is PollResult.Ready -> {
                        val json = JSONObject(result.body)
                        val markdown = result.body.takeUnless { it.trimStart().startsWith("{") }
                        store.save(recording.copy(
                            status = RecordingStatus.SUMMARIZED,
                            summary = json.optString("summary").takeIf { it.isNotBlank() } ?: markdown,
                            transcript = json.optString("transcript").takeIf { it.isNotBlank() }
                        ))
                        Result.success()
                    }
                }
            },
            onFailure = { if (runAttemptCount < 3) Result.retry() else Result.failure() }
        )
    }

    private sealed interface PollResult {
        data object NotReady : PollResult
        data class Ready(val body: String) : PollResult
    }

    companion object {
        const val KEY_RECORDING_ID = "recordingId"
        const val KEY_BASE_URL = "baseUrl"
        const val KEY_TOKEN = "token"
    }
}
