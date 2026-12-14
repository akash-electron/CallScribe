package com.callscribe.app.data

import android.content.Context
import android.content.SharedPreferences
import com.callscribe.app.core.CallType
import com.callscribe.app.core.AudioRetention
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioRouteChange
import com.callscribe.app.core.AudioRouteTimeline
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class RecordingStore(private val context: Context) {
    private val prefs = SecureStorage.preferences(context.applicationContext, "recordings")
    private val root = File(context.noBackupFilesDir, "recordings").apply { mkdirs() }
    private val captureRoot = File(context.noBackupFilesDir, "capture").apply { mkdirs() }
    private val importRoot = File(context.noBackupFilesDir, "import-staging").apply { mkdirs() }

    fun all(): List<Recording> = synchronized(LOCK) { RecordingJson.decode(prefs.getString(KEY_RECORDINGS, "[]") ?: "[]")
        .sortedByDescending { it.createdAt }
    }

    fun fileFor(id: String): File? = all().firstOrNull { it.id == id }?.let(::fileFrom)

    fun save(recording: Recording) = synchronized(LOCK) {
        val updated = all().filterNot { it.id == recording.id } + recording
        saveList(updated)
    }

    fun observe(onChanged: () -> Unit): AutoCloseable {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_RECORDINGS) onChanged()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    /** Workers must preserve the latest encrypted path and retention state, not overwrite a stale snapshot. */
    fun update(id: String, transform: (Recording) -> Recording): Recording? = synchronized(LOCK) {
        val current = all().find { it.id == id } ?: return@synchronized null
        transform(current).also(::save)
    }

    fun delete(recording: Recording) = synchronized(LOCK) {
        check(all().none { it.id == recording.id && it.filePath in activePaths })
        remove(recording)
    }

    private fun remove(recording: Recording) {
        val current = all().find { it.id == recording.id } ?: recording
        deleteAudio(current)
        saveList(all().filterNot { it.id == recording.id })
    }

    /** Called only after capture stops, for the user's Don't save action. */
    fun discardCapture(recording: Recording) = synchronized(LOCK) {
        remove(recording)
        activePaths.remove(File(recording.filePath).absolutePath)
    }

    /** Muxers need a seekable file; this private, non-backed-up staging file exists only during capture. */
    fun newFile(id: String): File {
        require(id.matches(Regex("[A-Za-z0-9-]+")))
        return File(captureRoot, "$id.m4a").also { synchronized(LOCK) { activePaths.add(it.absolutePath) } }
    }

    fun newImportFile(id: String): File {
        require(id.matches(Regex("[A-Za-z0-9-]+")))
        return File(importRoot, "$id.m4a").also { synchronized(LOCK) { activePaths.add(it.absolutePath) } }
    }

    /** Import attempts may fail before metadata is saved; never recover their partial copies as calls. */
    fun finishImportStaging(file: File) = synchronized(LOCK) {
        check(file.canonicalFile.parentFile == importRoot.canonicalFile)
        activePaths.remove(file.absolutePath)
        if (all().none { it.filePath == file.absolutePath }) check(!file.exists() || file.delete())
    }

    fun seal(recording: Recording): Recording = synchronized(LOCK) {
        val source = fileFrom(recording)
        if (recording.audioDeleted || source.extension == "enc" || !source.exists()) {
            save(recording)
            activePaths.remove(source.absolutePath)
            return@synchronized recording
        }
        val destination = File(root, "${java.util.UUID.randomUUID()}.m4a.enc")
        try {
            SecureStorage.encrypt(context, source, destination)
            val sealed = recording.copy(filePath = destination.absolutePath)
            save(sealed) // Commit the new path before removing the only plaintext copy.
            check(source.delete()) { "Could not remove temporary audio" }
            sealed
        } finally {
            // Capture is closed even if sealing fails; allow maintenance to retry recovery.
            activePaths.remove(source.absolutePath)
        }
    }

    /** Publish a separately encrypted WAV without replacing or rewriting the original. */
    fun saveEnhanced(id: String, wav: File): Boolean = synchronized(LOCK) {
        val current = all().find { it.id == id } ?: return@synchronized false
        if (current.audioDeleted || current.enhancedFilePath != null) return@synchronized false
        val destination = File(root, "${java.util.UUID.randomUUID()}.wav.enc")
        try {
            SecureStorage.encrypt(context, wav, destination)
            save(current.copy(enhancedFilePath = destination.absolutePath, enhancementStatus = EnhancementStatus.READY))
            true
        } catch (failure: Exception) { destination.delete(); throw failure }
    }

    fun exportAudio(recording: Recording, share: Boolean = false, playback: Boolean = false, original: Boolean = false): File = synchronized(LOCK) {
        check(!recording.audioDeleted) { "Audio was removed by retention; notes are still available" }
        val current = all().find { it.id == recording.id } ?: error("Recording is unavailable")
        check(!current.audioDeleted && current.filePath !in activePaths) { "Audio is unavailable or still recording" }
        val sealed = seal(current)
        check(original || sealed.enhancementStatus !in setOf(EnhancementStatus.PENDING, EnhancementStatus.FAILED)) { "Enhanced audio is not ready" }
        val selected = if (original) fileFrom(sealed) else sealed.enhancedFilePath?.let(::fileFromPath) ?: fileFrom(sealed)
        val folder = File(context.cacheDir, if (share) "shared-audio" else if (playback) "playback-audio" else "upload-audio").apply { mkdirs() }
        val extension = if (selected.name.endsWith(".wav.enc")) "wav" else "m4a"
        val output = File(folder, "${java.util.UUID.randomUUID()}.$extension")
        try { SecureStorage.decrypt(context, selected, output) }
        catch (failure: Exception) { output.delete(); throw failure }
        output
    }

    fun maintain(retentionDays: Int) = synchronized(LOCK) {
        all().forEach { recording ->
            if (recording.filePath in activePaths) return@forEach
            if (!recording.audioDeleted && AudioRetention.expired(recording.createdAt, retentionDays, System.currentTimeMillis())) {
                deleteAudio(recording)
                save(recording.copy(audioDeleted = true, enhancedFilePath = null, enhancementStatus = EnhancementStatus.NONE))
            } else if (fileFrom(recording).extension != "enc") seal(recording)
        }
        // Recover interrupted recordings without discarding usable audio.
        val referenced = all().map { it.filePath }.toSet()
        captureRoot.listFiles()?.filter { it.absolutePath !in referenced && it.absolutePath !in activePaths && it.length() > 0 }?.forEach { orphan ->
            val recovered = Recording(java.util.UUID.randomUUID().toString(), orphan.absolutePath, orphan.lastModified(),
                status = RecordingStatus.FAILED, error = "Recording was interrupted; recovered audio may be incomplete.")
            save(seal(recovered))
        }
    }

    private fun deleteAudio(recording: Recording) {
        val files = listOfNotNull(recording.filePath, recording.enhancedFilePath).map(::fileFromPath).distinct()
        files.forEach { check(!it.exists() || it.delete()) { "Could not delete recording audio" } }
    }

    private fun fileFrom(recording: Recording): File = fileFromPath(recording.filePath)

    private fun fileFromPath(path: String): File {
        val file = File(path).canonicalFile
        val allowed = listOf(root, captureRoot, importRoot, File(context.filesDir, "recordings")).map { it.canonicalFile }
        check(allowed.any { file.path.startsWith(it.path + File.separator) }) { "Invalid audio location" }
        return file
    }

    private fun saveList(items: List<Recording>) {
        check(prefs.edit().putString(KEY_RECORDINGS, RecordingJson.encode(items)).commit()) { "Could not save recordings" }
    }

    companion object {
        private val LOCK = Any()
        private val activePaths = mutableSetOf<String>()
        private const val KEY_RECORDINGS = "items"
    }
}

internal object RecordingJson {
    fun encode(items: List<Recording>): String = JSONArray().apply {
        items.forEach { item ->
            put(JSONObject().apply {
                put("id", item.id)
                put("filePath", item.filePath)
                put("createdAt", item.createdAt)
                put("durationMs", item.durationMs)
                put("source", item.source)
                put("status", item.status.name)
                put("noteId", item.noteId)
                put("summary", item.summary)
                put("summaryState", item.summaryState.name)
                put("summaryProgress", item.summaryProgress)
                put("summaryEngine", item.summaryEngine?.name)
                put("title", item.title)
                put("transcript", item.transcript)
                put("error", item.error)
                put("callType", item.callType.name)
                put("captureNote", item.captureNote)
                put("fallbackReason", item.fallbackReason)
                put("peakLevel", item.peakLevel)
                put("themPeakLevel", item.themPeakLevel)
                put("callerLabel", item.callerLabel)
                put("callerName", item.callerName)
                put("callerNumber", item.callerNumber)
                put("importedFileName", item.importedFileName)
                put("callApp", item.callApp)
                put("audioDeleted", item.audioDeleted)
                put("actionChecks", JSONObject(item.actionChecks))
                put("enhancedFilePath", item.enhancedFilePath)
                put("enhancementStatus", item.enhancementStatus.name)
                put("earbudsNote", item.earbudsNote)
                put("routeTimeline", JSONArray().apply {
                    item.routeTimeline.forEach { change ->
                        put(JSONObject().put("offsetMs", change.offsetMs).put("route", change.route.name)
                            .put("deviceName", change.deviceName).put("usb", change.usb))
                    }
                })
            })
        }
    }.toString()

    fun decode(value: String): List<Recording> = runCatching {
        val array = JSONArray(value)
        buildList {
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                add(
                    Recording(
                        id = item.getString("id"),
                        filePath = item.getString("filePath"),
                        createdAt = item.getLong("createdAt"),
                        durationMs = item.optLong("durationMs"),
                        source = item.optInt("source", 6),
                        status = runCatching { RecordingStatus.valueOf(item.optString("status")) }
                            .getOrDefault(RecordingStatus.RECORDED),
                        noteId = item.optString("noteId").takeIf { it.isNotBlank() },
                        summary = item.optString("summary").takeIf { it.isNotBlank() },
                        summaryState = SummaryState.entries.find { it.name == item.optString("summaryState") }
                            ?: if (item.optString("status") == "SUMMARIZED") SummaryState.DONE else SummaryState.NONE,
                        summaryProgress = item.optInt("summaryProgress").coerceIn(0, 100),
                        summaryEngine = SummaryEngine.entries.find { it.name == item.optString("summaryEngine") },
                        title = item.optString("title").takeIf { it.isNotBlank() && it != "null" },
                        transcript = item.optString("transcript").takeIf { it.isNotBlank() },
                        error = item.optString("error").takeIf { it.isNotBlank() && it != "null" },
                        callType = CallType.fromName(item.optString("callType")),
                        captureNote = item.optString("captureNote").takeIf { it.isNotBlank() && it != "null" },
                        fallbackReason = item.optString("fallbackReason").takeIf { it.isNotBlank() && it != "null" },
                        peakLevel = item.optInt("peakLevel"),
                        themPeakLevel = item.optInt("themPeakLevel"),
                        callerLabel = item.optString("callerLabel", "Unknown caller"),
                        callerName = item.optString("callerName").takeIf { it.isNotBlank() && it != "null" },
                        callerNumber = item.optString("callerNumber").takeIf { it.isNotBlank() && it != "null" },
                        importedFileName = item.optString("importedFileName").takeIf { it.isNotBlank() && it != "null" },
                        callApp = item.optString("callApp").takeIf { it.isNotBlank() && it != "null" },
                        audioDeleted = item.optBoolean("audioDeleted"),
                        actionChecks = item.optJSONObject("actionChecks")?.let { checks ->
                            checks.keys().asSequence().associateWith { checks.optBoolean(it) }
                        }.orEmpty(),
                        enhancedFilePath = item.optString("enhancedFilePath").takeIf { it.isNotBlank() && it != "null" },
                        enhancementStatus = runCatching { EnhancementStatus.valueOf(item.optString("enhancementStatus")) }.getOrDefault(EnhancementStatus.NONE),
                        earbudsNote = item.optString("earbudsNote").takeIf { it.isNotBlank() && it != "null" },
                        routeTimeline = decodeRoutes(item.optJSONArray("routeTimeline"))
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun decodeRoutes(array: JSONArray?): List<AudioRouteChange> {
        var changes = emptyList<AudioRouteChange>()
        for (index in 0 until (array?.length() ?: 0)) {
            val item = array?.optJSONObject(index) ?: continue
            val route = runCatching { AudioRoute.valueOf(item.optString("route")) }.getOrNull() ?: continue
            changes = AudioRouteTimeline.append(changes, route, item.optLong("offsetMs").coerceAtLeast(0),
                item.optString("deviceName").takeIf { it.isNotBlank() && it != "null" }, item.optBoolean("usb"))
        }
        return changes
    }
}
