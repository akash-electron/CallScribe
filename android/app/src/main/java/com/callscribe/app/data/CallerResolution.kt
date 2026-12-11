package com.callscribe.app.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.callscribe.app.core.BuiltInRecordings
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallerIdentity
import com.callscribe.app.core.CallerLabels
import com.callscribe.app.core.PhoneNumbers
import com.callscribe.app.importing.BuiltInRecorderImport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Optional local lookups only. The OEM filename is authoritative for imported SIM audio. */
object CallerResolution {
    private fun allowed(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun resolve(context: Context, recording: Recording, importedFileName: String? = recording.importedFileName): Recording {
        if (recording.callApp != CallApp.PHONE.name) return recording
        val filenameCaller = importedFileName?.let(BuiltInRecordings::parseFilename)?.caller?.let(CallerLabels::identity)
        var caller = filenameCaller?.takeUnless { it.isUnknown } ?: recording.caller
        // A timestamp match must never override an identity parsed from the original OEM filename.
        if (filenameCaller?.isUnknown != false && allowed(context, Manifest.permission.READ_CALL_LOG)) {
            caller = caller.keepFirstGood(callLogCaller(context, recording, caller.normalizedNumber))
        }
        val number = caller.normalizedNumber
        if (number != null && caller.normalizedName == null && allowed(context, Manifest.permission.READ_CONTACTS)) {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            val name = try {
                context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            } catch (_: RuntimeException) { null } // Optional lookup failures never interrupt saving audio.
            caller = caller.keepFirstGood(CallerLabels.identity(name))
        }
        return recording.copy(importedFileName = importedFileName).withCaller(caller)
    }

    private fun callLogCaller(context: Context, recording: Recording, knownNumber: String?): CallerIdentity {
        val start = recording.createdAt
        val projection = arrayOf(CallLog.Calls.DATE, CallLog.Calls.DURATION, CallLog.Calls.NUMBER, CallLog.Calls.TYPE)
        val matches = try {
            context.contentResolver.query(CallLog.Calls.CONTENT_URI, projection,
                "${CallLog.Calls.DATE} >= ? AND ${CallLog.Calls.DATE} <= ?",
                arrayOf((start - 120_000).toString(), (start + 5_000).toString()), "${CallLog.Calls.DATE} DESC")?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val date = cursor.getLong(0)
                        val duration = cursor.getLong(1).coerceAtLeast(0) * 1_000
                        val number = PhoneNumbers.normalize(cursor.getString(2)) ?: continue
                        if (cursor.getInt(3) !in setOf(CallLog.Calls.INCOMING_TYPE, CallLog.Calls.OUTGOING_TYPE) ||
                            date < start - 120_000 || date > start + 5_000 || (knownNumber != null && number != knownNumber)) continue
                        if (date + duration < start - 5_000 || duration + 5_000 < recording.durationMs) continue
                        add(number to abs(date - start))
                    }
                }
            }.orEmpty()
        } catch (_: RuntimeException) { emptyList() }
        val closest = matches.minOfOrNull { it.second } ?: return CallerIdentity()
        val number = matches.filter { it.second == closest }.map { it.first }.distinct().singleOrNull()
        return CallerIdentity(number = number)
    }

    fun enqueue(context: Context, recordingId: String? = null) {
        val request = OneTimeWorkRequestBuilder<CallerResolutionWorker>()
        if (recordingId != null) request.setInputData(Data.Builder().putString(CallerResolutionWorker.RECORDING_ID, recordingId).build())
            .setInitialDelay(2, TimeUnit.SECONDS)
        WorkManager.getInstance(context).enqueueUniqueWork("caller-resolution-${recordingId ?: "backfill-v1"}",
            ExistingWorkPolicy.KEEP, request.build())
    }

    /** One upgrade pass, with another pass only when optional data access becomes available. */
    internal fun backfill(context: Context) {
        val capability = listOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS,
            BuiltInRecorderImport.permission()).joinToString("") { if (allowed(context, it)) "1" else "0" }
        val prefs = SecureStorage.preferences(context, "caller-backfill")
        val completed = prefs.getStringSet("v1", emptySet()).orEmpty()
        if (capability in completed) return
        val store = RecordingStore(context)
        val candidates = store.all().filter { it.callApp == CallApp.PHONE.name && it.caller.normalizedName == null }
        val filenames = if (candidates.any { it.source == BuiltInRecorderImport.BUILT_IN_SOURCE && it.importedFileName == null })
            BuiltInRecorderImport.callerFilenames(context) else emptyMap()
        candidates.forEach { recording ->
            val resolved = resolve(context, recording, recording.importedFileName ?: filenames[recording.id])
            store.update(recording.id) { current -> current.copy(importedFileName = resolved.importedFileName)
                .withCaller(current.caller.keepFirstGood(resolved.caller)) }
        }
        check(prefs.edit().putStringSet("v1", completed + capability).commit())
    }
}

class CallerResolutionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val id = inputData.getString(RECORDING_ID)
            if (id == null) CallerResolution.backfill(applicationContext) else {
                val store = RecordingStore(applicationContext)
                val recording = store.all().find { it.id == id } ?: return@withContext Result.success()
                val resolved = CallerResolution.resolve(applicationContext, recording)
                store.update(id) { current -> current.withCaller(current.caller.keepFirstGood(resolved.caller)) }
                if (resolved.callApp == CallApp.PHONE.name && resolved.caller.isUnknown && runAttemptCount < 3 &&
                    ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED)
                    return@withContext Result.retry()
            }
            Result.success()
        } catch (_: Exception) { if (runAttemptCount < 3) Result.retry() else Result.failure() }
    }

    companion object { const val RECORDING_ID = "recordingId" }
}
