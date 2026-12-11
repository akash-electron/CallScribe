package com.callscribe.app.recording

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.AtomicFile
import com.callscribe.app.core.WhatsAppAudioMatrix
import com.callscribe.app.core.WhatsAppAudioSetup
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

enum class MatrixOutcome { PENDING, RECORDING, RECORDED, PARTIAL, FAILED }

data class MatrixSample(
    val index: Int, val setup: WhatsAppAudioSetup,
    val outcome: MatrixOutcome = MatrixOutcome.PENDING, val startSucceeded: Boolean? = null,
    val uri: String? = null, val rms: Double = 0.0, val peak: Int = 0,
    val durationMs: Long = 0, val error: String? = null
) {
    val fileName: String get() = WhatsAppAudioMatrix.fileName(index, setup)
}

data class MatrixRun(
    val timestamp: String, val samples: List<MatrixSample>, val speakerRequested: Boolean,
    val complete: Boolean = false, val reportUri: String? = null, val error: String? = null
) {
    val relativePath: String get() = "Download/CallScribe-tests/$timestamp/"
}

/** Test audio is explicitly exported by the owner. It never enters RecordingStore or uploads. */
class WhatsAppAudioTestStore(private val context: Context) {
    private val resolver = context.contentResolver
    private val index = AtomicFile(File(context.noBackupFilesDir, "whatsapp-audio-test.json"))

    fun load(): MatrixRun? = runCatching {
        val json = index.openRead().bufferedReader().use { JSONObject(it.readText()) }
        val timestamp = json.getString("timestamp")
        require(timestamp.matches(Regex("[0-9]{8}-[0-9]{6}-[0-9]{3}")))
        val samples = json.getJSONArray("samples")
        MatrixRun(timestamp, (0 until samples.length()).map { position ->
            val item = samples.getJSONObject(position)
            MatrixSample(item.getInt("index"), WhatsAppAudioSetup(item.getInt("source"), item.getBoolean("hints"), item.getInt("gain")),
                MatrixOutcome.valueOf(item.getString("outcome")).let { if (it == MatrixOutcome.RECORDING) MatrixOutcome.PARTIAL else it },
                if (item.isNull("start")) null else item.getBoolean("start"), item.optString("uri").takeIf(String::isNotBlank),
                item.optDouble("rms", 0.0), item.optInt("peak"), item.optLong("duration"), item.optString("error").takeIf(String::isNotBlank))
        }, json.optBoolean("speaker"), json.optBoolean("complete"), json.optString("report").takeIf(String::isNotBlank),
            json.optString("error").takeIf(String::isNotBlank))
    }.getOrNull()

    fun save(run: MatrixRun): MatrixRun {
        writeIndex(run) // The private review survives a public-storage failure.
        val report = run.reportUri?.let(Uri::parse) ?: insert(run, "results.txt", "text/plain")
        val updated = run.copy(reportUri = report.toString())
        try {
            checkNotNull(resolver.openOutputStream(report, "wt")).bufferedWriter().use { it.write(report(updated)) }
            publish(report)
        } catch (failure: Exception) {
            // Remove only a newly created, unpublished row from this operation.
            if (run.reportUri == null) runCatching { resolver.delete(report, null, null) }
            throw failure
        }
        writeIndex(updated)
        return updated
    }

    fun saveIndex(run: MatrixRun) = writeIndex(run)

    fun export(run: MatrixRun, sample: MatrixSample, file: File): String {
        val uri = insert(run, sample.fileName, "audio/mp4")
        try {
            checkNotNull(resolver.openOutputStream(uri, "w")).use { output -> file.inputStream().use { it.copyTo(output) } }
            publish(uri)
            return uri.toString()
        } catch (failure: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw failure
        }
    }

    private fun insert(run: MatrixRun, name: String, mime: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, run.relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            } else {
                @Suppress("DEPRECATION")
                val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CallScribe-tests/${run.timestamp}")
                check(directory.isDirectory || directory.mkdirs())
                @Suppress("DEPRECATION")
                put(MediaStore.MediaColumns.DATA, File(directory, name).absolutePath)
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= 29) MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Files.getContentUri("external")
        return checkNotNull(resolver.insert(collection, values)) { "Test export unavailable" }
    }

    private fun publish(uri: Uri) {
        if (Build.VERSION.SDK_INT >= 29) check(resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null) == 1)
    }

    private fun writeIndex(run: MatrixRun) {
        val json = JSONObject().put("timestamp", run.timestamp).put("speaker", run.speakerRequested)
            .put("complete", run.complete).put("report", run.reportUri.orEmpty()).put("error", run.error.orEmpty())
            .put("samples", JSONArray().apply { run.samples.forEach { sample ->
                put(JSONObject().put("index", sample.index).put("source", sample.setup.source).put("hints", sample.setup.hints)
                    .put("gain", sample.setup.gain).put("outcome", sample.outcome.name).put("start", sample.startSucceeded ?: JSONObject.NULL)
                    .put("uri", sample.uri.orEmpty()).put("rms", sample.rms).put("peak", sample.peak)
                    .put("duration", sample.durationMs).put("error", sample.error.orEmpty()))
            } })
        val stream = index.startWrite()
        try {
            stream.write(json.toString().toByteArray(Charsets.UTF_8))
            index.finishWrite(stream)
        } catch (failure: Exception) { index.failWrite(stream); throw failure }
    }

    companion object {
        fun report(run: MatrixRun): String = buildString {
            appendLine("CallScribe WhatsApp audio test · ${run.timestamp}")
            appendLine("AAC LC · 48000 Hz · mono · 6 seconds per setup (last segment may be shorter)")
            appendLine("manual_speaker_requested=${run.speakerRequested}; complete=${run.complete}")
            appendLine("Vendor hints may be ignored by the phone. RMS/peak describe recorded PCM, not whether both voices are audible.")
            run.error?.let { appendLine("session_error=$it") }
            run.samples.forEach { sample ->
                appendLine(String.format(Locale.ROOT, "%s | start=%s | status=%s | gain=x%d | RMS=%.2f | peak=%d | duration_ms=%d | error=%s",
                    sample.fileName, sample.startSucceeded?.let { if (it) "succeeded" else "failed" } ?: "not_attempted",
                    sample.outcome.name, sample.setup.gain, sample.rms, sample.peak, sample.durationMs, sample.error ?: "none"))
            }
        }
    }
}
