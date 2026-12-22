package com.callscribe.app.upload

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.callscribe.app.core.ApiUrlBuilder
import com.callscribe.app.data.RecordingStatus
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SummaryState
import com.callscribe.app.data.SummaryEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import org.json.JSONObject

class NotePollWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val store = RecordingStore(context)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val recordingId = inputData.getString(KEY_RECORDING_ID) ?: return@withContext Result.failure()
        val pairing = runCatching { com.callscribe.app.data.AppSettings(applicationContext).pairing() }.getOrElse { return@withContext Result.failure() }
        val recording = store.all().firstOrNull { it.id == recordingId } ?: return@withContext Result.failure()
        val noteId = recording.noteId ?: return@withContext Result.retry()
        runCatching {
            val connection = PinnedDesktopClient.open(ApiUrlBuilder.note(pairing.address, noteId), pairing)
            try { when (connection.responseCode) {
                HttpURLConnection.HTTP_ACCEPTED -> PollResult.NotReady
                in 200..299 -> PollResult.Ready(connection.inputStream.bufferedReader().use { reader ->
                    buildString { val buffer = CharArray(8_192); var total = 0; while (true) {
                        val count = reader.read(buffer); if (count < 0) break
                        total += count; require(total <= 4 * 1024 * 1024) { "Desktop note response is too large" }; append(buffer, 0, count)
                    } }
                })
                else -> error("Notes failed (${connection.responseCode})")
            } } finally { connection.disconnect() }
        }.fold(
            onSuccess = { result ->
                when (result) {
                    PollResult.NotReady -> if (runAttemptCount < MAX_POLLS) Result.retry() else failed(recordingId)
                    is PollResult.Ready -> {
                        val json = runCatching { JSONObject(result.body) }.getOrDefault(JSONObject())
                        val markdown = result.body.takeUnless { it.trimStart().startsWith("{") }
                        store.update(recordingId) { it.copy(
                            status = RecordingStatus.SUMMARIZED,
                            summaryEngine = SummaryEngine.DESKTOP, summaryState = SummaryState.DONE, summaryProgress = 100,
                            title = json.optString("title").takeIf { it.isNotBlank() },
                            summary = json.optString("summary").takeIf { it.isNotBlank() } ?: markdown,
                            transcript = json.optString("transcript").takeIf { it.isNotBlank() }
                        ) }
                        Result.success()
                    }
                }
            },
            onFailure = { if (retryPoll(it, runAttemptCount)) Result.retry() else failed(recordingId) }
        )
    }

    private fun failed(id: String): Result {
        store.update(id) { it.copy(status = RecordingStatus.FAILED, summaryState = SummaryState.FAILED) }
        return Result.failure()
    }

    private sealed interface PollResult {
        data object NotReady : PollResult
        data class Ready(val body: String) : PollResult
    }

    companion object {
        const val KEY_RECORDING_ID = "recordingId"
        private const val MAX_POLLS = 30

        /** Waiting for a long call uses up attempts, so an unreachable desktop gets the same limit as an unfinished note. */
        internal fun retryPoll(failure: Throwable, attempts: Int) = attempts < if (failure is IOException) MAX_POLLS else 3
    }
}
