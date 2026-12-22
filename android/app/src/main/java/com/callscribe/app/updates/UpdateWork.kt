package com.callscribe.app.updates

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.callscribe.app.BuildConfig
import com.callscribe.app.R
import com.callscribe.app.accessibility.CallConsentCoordinator
import com.callscribe.app.data.AppSettings
import com.callscribe.app.recording.AudioTestSession
import com.callscribe.app.recording.RecordingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class UpdateDeferred : Exception()

object UpdateActivityGuard {
    @Suppress("DEPRECATION")
    fun busy(context: Context): Boolean {
        val mode = context.getSystemService(AudioManager::class.java)?.mode ?: AudioManager.MODE_NORMAL
        val phoneBusy = if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED)
            runCatching { context.getSystemService(TelephonyManager::class.java)?.callState != TelephonyManager.CALL_STATE_IDLE }.getOrDefault(true)
        else false
        return UpdatePolicy.deferred(RecordingService.serviceActive, RecordingService.isRecording.value,
            phoneBusy || mode >= AudioManager.MODE_RINGTONE ||
                CallConsentCoordinator.hasOngoingCall(), AudioTestSession.isActive || com.callscribe.app.recording.WhatsAppAudioTest.blocksRecording)
    }
}

/** Injectable I/O keeps the safety boundaries testable without live GitHub requests. */
class UpdateTasks(
    private val store: UpdateStore,
    private val current: String,
    private val busy: () -> Boolean,
    private val text: (String, Long) -> String,
    private val download: (AndroidRelease, File) -> ByteArray,
    private val verifyApk: (File) -> Unit,
    private val notifyReady: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val notifyAvailable: (AndroidRelease) -> Boolean = { false }
) {
    private fun idle() { if (busy()) throw UpdateDeferred() }

    fun check(manual: Boolean, automatic: Boolean) {
        if (!manual && !UpdatePolicy.automaticDue(automatic, current, store.lastAttempt, clock())) {
            // A response received just as a call starts can be offered later without
            // issuing a second automatic HTTP request inside the same 24-hour window.
            if (automatic && store.pendingAutomaticCheck) {
                idle()
                finishCheck(false)
            }
            return
        }
        idle()
        store.status = UpdateStatus.CHECKING
        store.pendingAutomaticCheck = false
        // Persist before sending, including failed attempts and process death.
        store.lastAttempt = clock()
        val release = AndroidRelease.fromApi(JSONObject(text(UpdatePolicy.LATEST_URL, 2L * 1024 * 1024)))
        if (release?.tag != store.release?.tag) {
            store.verifiedSha = ""
            store.apk.delete()
        }
        store.release = release
        store.offered = false
        store.pendingAutomaticCheck = !manual
        idle()
        finishCheck(manual)
    }

    private fun finishCheck(manual: Boolean) {
        val release = store.release
        store.offered = release != null && UpdatePolicy.newer(release.tag, current, manual)
        store.status = when {
            store.ready -> UpdateStatus.READY
            store.offered -> UpdateStatus.AVAILABLE
            else -> UpdateStatus.CURRENT
        }
        if (store.offered && release != null && release.tag !in store.notifiedVersions) {
            idle()
            if (notifyAvailable(release)) store.notifiedVersions = store.notifiedVersions + release.tag
        }
        store.pendingAutomaticCheck = false
    }

    fun prepare() {
        idle()
        val release = store.release ?: error("No complete release")
        check(store.offered)
        if (store.ready) {
            verifyReady()
            idle()
            store.status = UpdateStatus.READY
            notifyReady()
            return
        }
        store.status = UpdateStatus.DOWNLOADING
        check(store.directory.isDirectory || store.directory.mkdirs())
        store.verifiedSha = ""
        try {
            val expected = UpdatePolicy.checksum(text(release.checksumUrl, 1024L * 1024))
            idle()
            val digest = download(release, store.partial)
            idle()
            require(store.partial.length() == release.size && UpdatePolicy.matchesDigest(digest, expected)) { "APK checksum mismatch" }
            verifyApk(store.partial)
            idle()
            check(store.partial.renameTo(store.apk))
            store.verifiedSha = expected
            store.status = UpdateStatus.READY
            idle()
            notifyReady()
        } finally { store.partial.delete() }
    }

    fun verifyReady() {
        idle()
        require(store.ready && store.apk.length() == store.release?.size && store.apk.length() <= UpdatePolicy.MAX_APK_BYTES)
        val digest = MessageDigest.getInstance("SHA-256")
        store.apk.inputStream().use { input ->
            val bytes = ByteArray(64 * 1024)
            while (true) {
                idle()
                val count = input.read(bytes)
                if (count == -1) break
                digest.update(bytes, 0, count)
            }
        }
        require(UpdatePolicy.matchesDigest(digest.digest(), store.verifiedSha))
        verifyApk(store.apk)
        idle()
    }
}

object UpdateScheduler {
    const val AUTO = "automatic"
    const val CHECK = "manual"
    const val DOWNLOAD = "download"
    const val READY = "ready"
    private const val PERIODIC = "release-update-daily"
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun initialize(context: Context) {
        val store = UpdateStore(context)
        val release = store.release
        if (release != null && !UpdatePolicy.newer(release.tag, BuildConfig.VERSION_NAME, true)) {
            store.offered = false
            store.verifiedSha = ""
            store.apk.delete()
        }
        if (store.installSession < 0 && store.status in setOf(UpdateStatus.CHECKING, UpdateStatus.DOWNLOADING, UpdateStatus.QUEUED, UpdateStatus.INSTALLING)) {
            store.status = when { store.ready -> UpdateStatus.READY; store.offered -> UpdateStatus.AVAILABLE; else -> UpdateStatus.IDLE }
        }
        schedule(context)
    }

    fun schedule(context: Context) {
        val manager = WorkManager.getInstance(context)
        // The shared daily job also refreshes public news when update checks are switched off.
        manager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS).setConstraints(network)
                    .setInputData(workDataOf("action" to AUTO)).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build())
    }

    fun enqueue(context: Context, action: String) {
        require(action in setOf(CHECK, DOWNLOAD, READY))
        val work = OneTimeWorkRequestBuilder<UpdateWorker>().setInputData(workDataOf("action" to action))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
        if (action != READY) work.setConstraints(network)
        WorkManager.getInstance(context).enqueueUniqueWork("release-update-$action", ExistingWorkPolicy.KEEP, work.build())
    }

    fun tasks(context: Context, guard: () -> Unit = {}): UpdateTasks {
        fun idle() { guard(); if (UpdateActivityGuard.busy(context)) throw UpdateDeferred() }
        val http = UpdateHttp(::idle)
        return UpdateTasks(UpdateStore(context), BuildConfig.VERSION_NAME, { guard(); UpdateActivityGuard.busy(context) },
            http::text, { release, target ->
                val digest = MessageDigest.getInstance("SHA-256")
                http.read(release.apkUrl, UpdatePolicy.MAX_APK_BYTES, release.size) { input ->
                    target.outputStream().use { output ->
                        val bytes = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(bytes)
                            if (count == -1) break
                            output.write(bytes, 0, count)
                            digest.update(bytes, 0, count)
                        }
                    }
                }
                digest.digest()
            }, { UpdateInstaller.verifyArchive(context, it) }, { UpdateNotifications.ready(context) },
            notifyAvailable = { UpdateNotifications.available(context, it) })
    }
}

class UpdateWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = lock.withLock {
        withContext(Dispatchers.IO) {
            val store = UpdateStore(applicationContext)
            val action = inputData.getString("action") ?: UpdateScheduler.AUTO
            try {
                val tasks = UpdateScheduler.tasks(applicationContext) { coroutineContext.ensureActive() }
                if (action == UpdateScheduler.AUTO) {
                    // A bad/offline news feed must not break release checking. Calls defer both.
                    try {
                        com.callscribe.app.news.NewsWorker.lock.withLock {
                            com.callscribe.app.news.NewsScheduler.check(applicationContext) { coroutineContext.ensureActive() }
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (deferred: UpdateDeferred) { throw deferred }
                    catch (_: Exception) { }
                }
                when (action) {
                    UpdateScheduler.AUTO, UpdateScheduler.CHECK -> tasks.check(action == UpdateScheduler.CHECK, AppSettings(applicationContext).autoUpdateCheck)
                    UpdateScheduler.DOWNLOAD -> tasks.prepare()
                    UpdateScheduler.READY -> if (store.ready) tasks.prepare()
                }
                Result.success()
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: UpdateDeferred) {
                store.status = UpdateStatus.DEFERRED
                UpdateNotifications.cancel(applicationContext)
                Result.retry()
            } catch (_: Exception) {
                store.status = if (action in setOf(UpdateScheduler.AUTO, UpdateScheduler.CHECK)) UpdateStatus.CHECK_FAILED else UpdateStatus.REJECTED
                if (store.status == UpdateStatus.REJECTED) { store.verifiedSha = ""; store.apk.delete() }
                UpdateNotifications.cancel(applicationContext)
                Result.failure()
            }
        }
    }

    companion object { internal val lock = Mutex() }
}

object UpdateNotifications {
    private const val ID = 1404
    private const val CHANNEL = "app-updates"
    fun cancel(context: Context) { context.getSystemService(NotificationManager::class.java).cancel(ID) }
    fun available(context: Context, release: AndroidRelease): Boolean {
        if (UpdateActivityGuard.busy(context)) throw UpdateDeferred()
        if (!AppSettings(context).updateNotifications) return true
        com.callscribe.app.notifications.AppNotifications.channels(context)
        if (!com.callscribe.app.notifications.AppNotifications.allowed(context, CHANNEL)) return false
        val strings = com.callscribe.app.notifications.AppNotifications.localized(context)
        val notes = release.notes.lineSequence().filter(String::isNotBlank).take(3).joinToString(" ")
            .replace(Regex("[#*`]"), "").take(240)
        try {
            context.getSystemService(NotificationManager::class.java).notify(ID,
                NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
                    .setOnlyAlertOnce(true)
                    .setContentTitle(strings.getString(R.string.update_available_title))
                    .setContentText(strings.getString(R.string.update_available_notification, release.tag, notes))
                    .setContentIntent(com.callscribe.app.notifications.AppNotifications.destination(context,
                        com.callscribe.app.notifications.AppNotifications.DEST_UPDATE)).setAutoCancel(true).build())
        } catch (_: SecurityException) { return false }
        return true
    }
    fun installed(context: Context) {
        com.callscribe.app.notifications.AppNotifications.channels(context)
        if (!com.callscribe.app.notifications.AppNotifications.allowed(context, CHANNEL)) return
        val strings = com.callscribe.app.notifications.AppNotifications.localized(context)
        val open = PendingIntent.getActivity(context, ID + 1, Intent(context, com.callscribe.app.MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try {
            context.getSystemService(NotificationManager::class.java).notify(ID,
                NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(strings.getString(R.string.update_installed_title))
                    .setContentText(strings.getString(R.string.update_installed_text, BuildConfig.VERSION_NAME.removePrefix("v")))
                    .setContentIntent(open).setAutoCancel(true).build())
        } catch (_: SecurityException) { }
    }
    fun ready(context: Context) {
        if (UpdateActivityGuard.busy(context)) throw UpdateDeferred()
        if (!AppSettings(context).updateNotifications) return
        val language = AppSettings(context).uiLanguage
        val localized = if (android.os.Build.VERSION.SDK_INT >= 33 || language.isEmpty()) context else context.createConfigurationContext(
            android.content.res.Configuration(context.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(language)) })
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, localized.getString(R.string.updates_title), NotificationManager.IMPORTANCE_DEFAULT))
        if (!com.callscribe.app.notifications.AppNotifications.allowed(context, CHANNEL)) return
        val intent = PendingIntent.getActivity(context, ID, Intent(context, UpdateInstallActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(ID, NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(localized.getString(R.string.update_ready_notification))
            .setContentText(localized.getString(R.string.update_install_confirmation))
            .setContentIntent(intent).setAutoCancel(true).build())
    }
}
