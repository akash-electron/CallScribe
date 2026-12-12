package com.callscribe.app.news

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import com.callscribe.app.notifications.AppNotifications
import com.callscribe.app.updates.UpdateActivityGuard
import com.callscribe.app.updates.UpdateDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.URL
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

class NewsTasks(private val store: NewsStore, private val busy: () -> Boolean, private val fetch: () -> String,
                private val notify: (NewsItem) -> Boolean, private val clock: () -> Long = System::currentTimeMillis) {
    fun check() {
        fun idle() { if (busy()) throw UpdateDeferred() }
        idle()
        if (NewsPolicy.due(store.lastAttempt, clock())) {
            store.lastAttempt = clock()
            val parsed = NewsPolicy.parse(fetch())
            if (parsed != null) store.items = parsed
        }
        idle()
        NewsPolicy.newItems(store.items, store.seen).forEach { item ->
            idle()
            if (notify(item)) store.seen = store.seen + item.id
        }
    }
}

object NewsScheduler {
    fun onOpen(context: Context) {
        val work = OneTimeWorkRequestBuilder<NewsWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueueUniqueWork("electron-news-open", ExistingWorkPolicy.KEEP, work)
    }

    fun check(context: Context, guard: () -> Unit = {}) {
        fun idle() { guard(); if (UpdateActivityGuard.busy(context)) throw UpdateDeferred() }
        NewsTasks(NewsStore(context), { guard(); UpdateActivityGuard.busy(context) }, {
            idle()
            // A fixed public URL, no identifiers, cookies, analytics, or redirect destinations.
            val connection = URL(NewsPolicy.URL).openConnection() as HttpsURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", "CallScribe-Android-News")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Accept-Encoding", "identity")
            try {
                require(connection.responseCode == 200 && connection.contentLengthLong <= NewsPolicy.MAX_BYTES)
                connection.inputStream.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val bytes = ByteArray(8192)
                    while (true) {
                        idle()
                        val count = input.read(bytes)
                        if (count < 0) break
                        require(output.size() + count <= NewsPolicy.MAX_BYTES)
                        output.write(bytes, 0, count)
                    }
                    output.toString(Charsets.UTF_8.name())
                }
            } finally { connection.disconnect() }
        }, { item -> idle(); NewsNotifications.post(context, item) }).check()
    }
}

class NewsWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = lock.withLock {
        withContext(Dispatchers.IO) {
            try { NewsScheduler.check(applicationContext) { coroutineContext.ensureActive() }; Result.success() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: UpdateDeferred) { Result.retry() }
            catch (_: Exception) { Result.success() } // Offline/malformed feeds leave the last good list intact.
        }
    }
    companion object { val lock = Mutex() }
}

object NewsNotifications {
    fun post(context: Context, item: NewsItem): Boolean {
        if (UpdateActivityGuard.busy(context)) throw UpdateDeferred()
        if (!AppSettings(context).newsNotifications) return true
        AppNotifications.channels(context)
        if (!AppNotifications.allowed(context, AppNotifications.NEWS)) return false
        val strings = AppNotifications.localized(context)
        val language = strings.resources.configuration.locales[0].language
        try {
            context.getSystemService(NotificationManager::class.java).notify("news-${item.id}", 19,
                NotificationCompat.Builder(context, AppNotifications.NEWS).setSmallIcon(R.drawable.ic_notification)
                    .setOnlyAlertOnce(true)
                    .setContentTitle(item.title(language)).setContentText(item.body(language))
                    .setStyle(NotificationCompat.BigTextStyle().bigText(item.body(language)))
                    .setContentIntent(AppNotifications.destination(context, AppNotifications.DEST_NEWS, item.id))
                    .setAutoCancel(true).build())
        } catch (_: SecurityException) { return false }
        return true
    }
}
