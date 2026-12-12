package com.callscribe.app.importing

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.callscribe.app.R
import com.callscribe.app.core.BuiltInRecordings
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallType
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.data.CallerResolution
import com.callscribe.app.upload.RecordingProcessing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

data class BuiltInImportState(
    val enabled: Boolean = false, val permission: Boolean = false, val recorderDetected: Boolean = false,
    val olderCount: Int = 0, val running: Boolean = false, val failed: Boolean = false
)

/** Reads OEM audio through MediaStore. Never opens an OEM file for writing or deletes it. */
object BuiltInRecorderImport {
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private val mutableState = MutableStateFlow(BuiltInImportState())
    val state = mutableState.asStateFlow()
    private var initialized = false
    private var observer: ContentObserver? = null
    private var settingsObserver: AutoCloseable? = null
    private var rulesObserver: AutoCloseable? = null

    @Suppress("InlinedApi") // The parameter permits unit testing the API 33 boundary.
    fun permission(sdk: Int = Build.VERSION.SDK_INT): String =
        if (sdk >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, permission()) == PackageManager.PERMISSION_GRANTED

    @Synchronized fun initialize(context: Context) {
        if (initialized) return
        initialized = true
        val app = context.applicationContext
        val settings = AppSettings(app)
        observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { refresh() }
        }
        try {
            app.contentResolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer!!)
        } catch (_: RuntimeException) { mutableState.value = mutableState.value.copy(failed = true) }
        settingsObserver = settings.observeSetupStatus { refresh() }
        rulesObserver = settings.observeRules { refresh() }
        scope.launch {
            for (ignored in changes) {
                delay(750) // Coalesce the insert / pending / finalized notifications.
                scan(app)
            }
        }
        if (settings.builtInImportEnabledAt > 0) schedule(app)
        scanNow(app)
    }

    fun refresh() { changes.trySend(Unit) }

    /** Foreground opens bypass the observer debounce and the periodic worker. */
    fun scanNow(context: Context) { scope.launch { scan(context.applicationContext) } }

    suspend fun enable(context: Context) = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(hasPermission(context))
            val settings = AppSettings(context)
            if (settings.builtInImportEnabledAt == 0L) {
                val enabledAt = System.currentTimeMillis()
                // Only history before the 24-hour window belongs in the explicit-import snapshot.
                val older = query(context, includeUnfinished = true)
                    .filter { BuiltInRecordings.isOlder(it.addedAt, enabledAt, false) }.map { it.key }.toSet()
                check(preferences(context).edit().putStringSet("presentWhenEnabled", older)
                    .putBoolean("recentWindowSnapshot", true).commit())
                settings.builtInImportEnabledAt = enabledAt
            }
            schedule(context)
        }
        scan(context)
    }

    fun importOlder(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork("built-in-import-older", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<BuiltInImportWorker>()
                .setInputData(Data.Builder().putBoolean(BuiltInImportWorker.IMPORT_OLDER, true).build()).build())
    }

    private fun schedule(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("built-in-recorder-import", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<BuiltInImportWorker>(15, TimeUnit.MINUTES).build())
    }

    /** Observer, startup and workers share one lock and a durable source ledger. */
    suspend fun scan(context: Context, importOlder: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val settings = AppSettings(context)
            val enabledAt = settings.builtInImportEnabledAt
            val allowed = hasPermission(context)
            mutableState.value = mutableState.value.copy(enabled = enabledAt > 0, permission = allowed, running = true)
            try {
                val candidates = if (allowed) query(context) else emptyList()
                val prefs = preferences(context)
                val baseline = prefs.getStringSet("presentWhenEnabled", emptySet()).orEmpty().toMutableSet()
                val imported = prefs.getStringSet("imported", emptySet()).orEmpty().toMutableSet()
                // Earlier builds snapshotted every existing row. Release recent rows once on upgrade.
                val migrateWindow = enabledAt > 0 && allowed && !prefs.getBoolean("recentWindowSnapshot", false)
                if (migrateWindow) query(context, includeUnfinished = true)
                    .filter { !BuiltInRecordings.isOlder(it.addedAt, enabledAt, false) }.forEach {
                        baseline.remove(it.key); baseline.remove(it.legacyKey)
                    }
                // Preserve installations created by the initial row-identity importer.
                val baselineChanged = baseline.addAll(candidates.filter { it.legacyKey in baseline }.map { it.key })
                val importedChanged = imported.addAll(candidates.filter { it.legacyKey in imported }.map { it.key })
                if (migrateWindow || baselineChanged || importedChanged) check(prefs.edit()
                    .putStringSet("presentWhenEnabled", baseline.toSet()).putStringSet("imported", imported.toSet())
                    .putBoolean("recentWindowSnapshot", true).commit())
                fun older(item: Candidate) = BuiltInRecordings.isOlder(item.addedAt, enabledAt, item.key in baseline || item.legacyKey in baseline)
                fun alreadyImported(item: Candidate) = item.key in imported || item.legacyKey in imported
                fun permitted(item: Candidate) = settings.rules.allowsImport(importMetadata(context, item, "").caller)
                var failed = false
                if (enabledAt > 0 && allowed) {
                    val store = RecordingStore(context)
                    for (item in candidates) {
                        if (alreadyImported(item) || (older(item) && !importOlder) ||
                            (!importOlder && CallApp.PHONE !in settings.selectedApps) || !permitted(item)) continue
                        try {
                            val recording = importOne(context, store, item) ?: continue
                            // Enqueue before ledger commit. Unique work and deterministic IDs cover interruptions.
                            RecordingProcessing.enqueueIfConfigured(context, recording)?.result?.get()
                            imported.add(item.key)
                             check(prefs.edit().putStringSet("imported", imported.toSet()).commit())
                             com.callscribe.app.notifications.AppNotifications.saved(context, recording)
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { failed = true } // Leave source eligible for the next scan.
                    }
                }
                val detected = candidates.isNotEmpty() || vivoRecorderEnabled(context)
                mutableState.value = BuiltInImportState(enabledAt > 0, allowed, detected,
                    if (enabledAt > 0 && allowed) candidates.count { !alreadyImported(it) && older(it) && permitted(it) } else 0,
                    failed = failed)
                !failed
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                mutableState.value = mutableState.value.copy(running = false, failed = true)
                false
            } finally {
                mutableState.value = mutableState.value.copy(running = false)
            }
        }
    }

    private data class Candidate(val uri: android.net.Uri, val name: String, val addedAt: Long,
                                 val modifiedAt: Long, val size: Long, val key: String) {
        val legacyKey: String get() = "$uri@$addedAt"
    }

    private fun importMetadata(context: Context, item: Candidate, id: String): Recording {
        val parsed = BuiltInRecordings.parseFilename(item.name)
        return CallerResolution.resolve(context, Recording(id, "", parsed?.time ?: item.addedAt,
            source = BUILT_IN_SOURCE, callType = CallType.PHONE, callApp = CallApp.PHONE.name,
            callerLabel = parsed?.caller ?: item.name.substringBeforeLast('.'), importedFileName = item.name))
    }

    private fun importOne(context: Context, store: RecordingStore, item: Candidate): Recording? {
        val id = UUID.nameUUIDFromBytes(item.key.toByteArray(Charsets.UTF_8)).toString()
        val legacyId = UUID.nameUUIDFromBytes(item.legacyKey.toByteArray(Charsets.UTF_8)).toString()
        store.all().find { it.id == id || it.id == legacyId }?.let { return store.seal(it) }
        val file = store.newImportFile(id)
        try {
            context.contentResolver.openInputStream(item.uri)?.use { input ->
                file.outputStream().use { input.copyTo(it) }
            } ?: error("Audio unavailable")
            check(file.length() == item.size && file.length() > 0)
            // Do not commit an in-progress recorder file, including on pre-scoped-storage devices.
            context.contentResolver.query(item.uri,
                arrayOf(MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED), null, null, null)?.use { cursor ->
                check(cursor.moveToFirst() && cursor.getLong(0) == item.size && cursor.getLong(1) == item.modifiedAt)
            } ?: error("Audio unavailable")
            val metadata = MediaMetadataRetriever()
            val duration = try {
                metadata.setDataSource(file.absolutePath)
                metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            } finally { metadata.release() }
            check(duration > 0)
            val recording = CallerResolution.resolve(context, importMetadata(context, item, id).copy(filePath = file.absolutePath,
                durationMs = duration, captureNote = context.getString(R.string.builtin_capture_note)))
            // Recheck after copying: a rule or a late local caller lookup may have changed.
            if (!AppSettings(context).rules.allowsImport(recording.caller)) return null
            return store.seal(recording.copy(routeTimeline = com.callscribe.app.recording.PhoneAudioDevices.forImport(context, recording.createdAt, duration)))
        } finally { store.finishImportStaging(file) }
    }

    @Suppress("DEPRECATION")
    private fun query(context: Context, includeUnfinished: Boolean = false): List<Candidate> {
        val modern = Build.VERSION.SDK_INT >= 29
        val pathColumn = if (modern) MediaStore.Audio.Media.RELATIVE_PATH else MediaStore.Audio.Media.DATA
        val projection = (listOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DATE_MODIFIED, MediaStore.Audio.Media.SIZE, pathColumn) +
            if (modern) listOf(MediaStore.MediaColumns.VOLUME_NAME) else emptyList()).toTypedArray()
        val selection = if (modern) "LOWER($pathColumn) IN (${BuiltInRecordings.folders.joinToString { "?" }})" +
            if (includeUnfinished) "" else " AND is_pending = 0" else null
        val args = if (modern) BuiltInRecordings.folders.map { it.lowercase(java.util.Locale.ROOT) }.toTypedArray() else null
        val root = Environment.getExternalStorageDirectory().absolutePath + "/"
        return context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection, selection, args, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val path = cursor.getString(5).orEmpty()
                    val relative = if (modern) path else path.substringBeforeLast('/').removePrefix(root).removePrefix("/sdcard/") + "/"
                    if (!BuiltInRecordings.matchesFolder(relative) || (!includeUnfinished && cursor.getLong(4) <= 0)) continue
                    val name = cursor.getString(1).orEmpty()
                    val volume = if (modern) cursor.getString(6).orEmpty() else "external"
                    add(Candidate(ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0)),
                        name, cursor.getLong(2) * 1_000, cursor.getLong(3), cursor.getLong(4),
                        BuiltInRecordings.sourceKey(volume, relative, name)))
                }
            }
        } ?: error("MediaStore unavailable")
    }

    @Suppress("DEPRECATION")
    private fun vivoRecorderEnabled(context: Context): Boolean =
        runCatching { Settings.Global.getInt(context.contentResolver, "call_record_state_global", 0) == 1 }.getOrDefault(false) ||
            File(Environment.getExternalStorageDirectory(), BuiltInRecordings.folders.first()).isDirectory

    private fun preferences(context: Context) = SecureStorage.preferences(context.applicationContext, "built-in-import")

    /** Correlate pre-upgrade encrypted copies without importing or opening any audio. */
    internal fun callerFilenames(context: Context): Map<String, String> {
        if (!hasPermission(context)) return emptyMap()
        return query(context).flatMap { item -> listOf(item.key, item.legacyKey).map { key ->
            UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8)).toString() to item.name
        } }.toMap()
    }

    const val BUILT_IN_SOURCE = -14
}

class BuiltInImportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (BuiltInRecorderImport.scan(applicationContext, inputData.getBoolean(IMPORT_OLDER, false))) Result.success() else Result.retry()

    companion object { const val IMPORT_OLDER = "importOlder" }
}
