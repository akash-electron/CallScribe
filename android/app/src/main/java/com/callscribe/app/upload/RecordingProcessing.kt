package com.callscribe.app.upload

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStatus

/** All finalized recordings use the same paired desktop / configured desktop-cloud pipeline. */
object RecordingProcessing {
    fun enqueueIfConfigured(context: Context, recording: Recording): androidx.work.Operation? {
        if (recording.status != RecordingStatus.RECORDED || recording.audioDeleted ||
            runCatching { AppSettings(context).pairing() }.isFailure) return null
        return enqueue(context, recording)
    }

    fun enqueue(context: Context, recording: Recording): androidx.work.Operation {
        val upload = OneTimeWorkRequestBuilder<UploadWorker>().setConstraints(UploadWorker.constraints())
            .setInputData(Data.Builder().putString(UploadWorker.KEY_RECORDING_ID, recording.id).build())
            .addTag("callscribe-upload-${recording.id}").build()
        val poll = OneTimeWorkRequestBuilder<NotePollWorker>()
            .setInputData(Data.Builder().putString(NotePollWorker.KEY_RECORDING_ID, recording.id).build())
            .addTag("callscribe-note-${recording.id}").build()
        return WorkManager.getInstance(context).beginUniqueWork("recording-processing-${recording.id}", ExistingWorkPolicy.KEEP, upload)
            .then(poll).enqueue()
    }
}
