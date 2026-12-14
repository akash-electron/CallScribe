package com.callscribe.app.upload

import android.content.Context
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStatus
import com.callscribe.app.enhance.EnhanceWorker
import com.callscribe.app.summary.SummaryWorker
import com.callscribe.app.summary.shouldSummarize
import com.callscribe.app.data.SummaryEngine

/** All finalized recordings use the same paired desktop / configured desktop-cloud pipeline. */
object RecordingProcessing {
    fun enqueueIfConfigured(context: Context, recording: Recording): androidx.work.Operation? {
        if (recording.status != RecordingStatus.RECORDED || recording.audioDeleted) return null
        val settings = AppSettings(context)
        val auto = settings.shouldSummarize(recording)
        val enhance = if (!auto || settings.summaryEngine != SummaryEngine.DESKTOP) EnhanceWorker.enqueue(context, recording) else null
        return if (auto) SummaryWorker.enqueue(context, recording, auto = true) else enhance
    }

    fun enqueue(context: Context, recording: Recording): androidx.work.Operation {
        val upload = OneTimeWorkRequestBuilder<UploadWorker>().setConstraints(UploadWorker.constraints())
            .setInputData(Data.Builder().putString(UploadWorker.KEY_RECORDING_ID, recording.id).build())
            .addTag("callscribe-upload-${recording.id}").build()
        val poll = OneTimeWorkRequestBuilder<NotePollWorker>()
            .setInputData(Data.Builder().putString(NotePollWorker.KEY_RECORDING_ID, recording.id).build())
            .addTag("callscribe-note-${recording.id}").build()
        val manager = WorkManager.getInstance(context)
        val enhance = EnhanceWorker.request(context, recording)
        val chain = if (enhance != null) manager.beginUniqueWork("recording-processing-${recording.id}", ExistingWorkPolicy.KEEP, enhance).then(upload)
            else manager.beginUniqueWork("recording-processing-${recording.id}", ExistingWorkPolicy.KEEP, upload)
        return chain.then(poll).enqueue()
    }
}
