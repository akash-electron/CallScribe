package com.callscribe.app.selfadb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.*
import com.callscribe.app.data.AppSettings
import kotlinx.coroutines.flow.first

class SelfAdbReconnectReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!AppSettings(context).selfAdbEnabled) return
        if (intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_USER_UNLOCKED, Intent.ACTION_MY_PACKAGE_REPLACED)) return
        SelfAdbController.initialize(context)
        schedule(context)
    }
    companion object {
        fun schedule(context: Context) {
            if (android.os.Build.VERSION.SDK_INT < 30 || !AppSettings(context).selfAdbEnabled) return
            val work = OneTimeWorkRequestBuilder<SelfAdbReconnectWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniqueWork("self-adb-reconnect", ExistingWorkPolicy.KEEP, work)
        }
    }
}
class SelfAdbReconnectWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        if (!AppSettings(applicationContext).selfAdbEnabled) return Result.success()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            SelfAdbController.initialize(applicationContext); SelfAdbController.refresh()
        }
        val state = kotlinx.coroutines.withTimeoutOrNull(25_000) {
            SelfAdbController.status.first { it.state in setOf(SelfAdbState.CONNECTED, SelfAdbState.RETRY_PAIR, SelfAdbState.OFF, SelfAdbState.NEEDS_PAIR) }
        }
        return if (state == null && runAttemptCount < 3) Result.retry() else Result.success()
    }
}
