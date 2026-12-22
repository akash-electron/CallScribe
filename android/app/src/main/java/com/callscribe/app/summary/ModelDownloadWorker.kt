package com.callscribe.app.summary

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal fun Context.speechNotification(id: Int, title: String, text: String, percent: Int): ForegroundInfo {
    val channel = "speech"
    getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(channel, getString(R.string.sum_speech), NotificationManager.IMPORTANCE_LOW))
    val notification = NotificationCompat.Builder(this, channel).setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(title).setContentText(text).setOnlyAlertOnce(true).setOngoing(true)
        .setProgress(100, percent, false).build()
    return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(id, notification)
}

/** Android 12+ may refuse a foreground notification from the background; the work itself can still run. */
internal suspend fun CoroutineWorker.tryForeground(info: ForegroundInfo): Boolean =
    try { setForeground(info); true }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: IllegalStateException) { false }

class ModelDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private class WaitingForWifi : IOException()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val model = SpeechModel.entries.find { it.name == inputData.getString("model") } ?: return@withContext Result.failure()
        val context = applicationContext
        val store = ModelStore(context, model)
        if (store.installed) return@withContext Result.success()
        val network = context.getSystemService(ConnectivityManager::class.java)
        val settings = AppSettings(context)
        fun checkNetwork(): Network {
            ensureActive()
            val active = network.activeNetwork ?: throw IOException("No active network")
            if (settings.modelWifi && network.getNetworkCapabilities(active)
                    ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) throw WaitingForWifi()
            return active
        }
        try {
            checkNetwork()
            var last = -1
            store.download({ start, consume -> fetch(model, start, ::checkNetwork, consume) }) { bytes ->
                ensureActive()
                val percent = (bytes * 100 / model.bytes).coerceAtMost(99).toInt()
                if (percent != last) {
                    checkNetwork()
                    last = percent
                    tryForeground(context.speechNotification(7200 + model.ordinal, context.getString(R.string.sum_speech),
                        context.getString(R.string.speech_downloading, percent), percent))
                    setProgress(workDataOf("percent" to percent))
                }
            }
            Result.success()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: WaitingForWifi) { Result.retry() }
        catch (_: ModelStore.NoSpace) { Result.failure(workDataOf("space" to true)) }
        catch (_: IOException) { if (runAttemptCount < 2) Result.retry() else Result.failure() }
        catch (_: Exception) { Result.failure() }
    }

    private suspend fun fetch(model: SpeechModel, start: Long, checkNetwork: () -> Network,
                              consume: suspend (InputStream, Long) -> Unit) {
        var url = URL(model.url)
        repeat(6) {
            val active = checkNetwork()
            val host = url.host.lowercase()
            require(url.protocol == "https" && url.userInfo == null && (host == "huggingface.co" ||
                host == "cas-bridge.xethub.hf.co" || host.endsWith(".cdn.hf.co") || host.matches(Regex("cdn-lfs[-a-z0-9]*\\.hf\\.co"))))
            // Keep this request on the checked network if Android switches to cellular mid-download.
            val connection = active.openConnection(url) as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 20_000
                connection.readTimeout = 30_000
                connection.setRequestProperty("Accept-Encoding", "identity")
                if (start > 0) connection.setRequestProperty("Range", "bytes=$start-")
                when (connection.responseCode) {
                    301, 302, 303, 307, 308 -> url = URL(url, checkNotNull(connection.getHeaderField("Location")))
                    200 -> return connection.inputStream.use { consume(it, 0) }
                    206 -> {
                        require(connection.getHeaderField("Content-Range") == "bytes $start-${model.bytes - 1}/${model.bytes}")
                        return connection.inputStream.use { consume(it, start) }
                    }
                    else -> throw IOException("Speech model unavailable")
                }
            } finally { connection.disconnect() }
        }
        error("Too many model redirects")
    }

    companion object {
        fun name(model: SpeechModel) = "speech-${model.name}"
        fun enqueue(context: Context, model: SpeechModel) {
            val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf("model" to model.name)).build()
            WorkManager.getInstance(context).enqueueUniqueWork(name(model), ExistingWorkPolicy.KEEP, request)
        }
    }
}
