package com.callscribe.app.updates

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.callscribe.app.ui.theme.MotionButton as Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import com.callscribe.app.ui.theme.MotionTextButton as TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.callscribe.app.BuildConfig
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import com.callscribe.app.ui.AppLanguage
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.CallScribeTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

object UpdateInstaller {
    @Volatile private var activeSession = -1
    private var monitor: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Suppress("DEPRECATION")
    fun verifyArchive(context: Context, apk: File) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = context.packageManager.getPackageInfo(context.packageName, flags)
        val archive = context.packageManager.getPackageArchiveInfo(apk.absolutePath, flags) ?: error("Invalid APK")
        fun signers(info: PackageInfo): Set<String> {
            val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
            return signatures.orEmpty().map { signature ->
                MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
            }.toSet()
        }
        UpdatePolicy.requireIdentity(context.packageName, archive.packageName, signers(installed), signers(archive))
        val installedCode = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
        val archiveCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        require(archiveCode >= installedCode) { "APK downgrade refused" }
    }

    fun watchPending(context: Context) {
        val application = context.applicationContext
        activeSession = UpdateStore(application).installSession
        if (activeSession < 0 || monitor?.isActive == true) return
        monitor = scope.launch {
            while (activeSession >= 0) {
                val info = application.packageManager.packageInstaller.getSessionInfo(activeSession)
                if (info == null) {
                    clearSession(application)
                    val store = UpdateStore(application)
                    store.status = if (store.ready) UpdateStatus.READY else UpdateStatus.IDLE
                    break
                }
                if (UpdateActivityGuard.busy(application)) { deferForCall(application); break }
                delay(250)
            }
        }
    }

    /** Called before recording starts as well as by the call detectors and pending-session monitor. */
    fun deferForCall(context: Context) {
        val session = activeSession
        if (session < 0) return
        try { context.packageManager.packageInstaller.abandonSession(session) } catch (_: RuntimeException) { /* Already finished. */ }
        activeSession = -1
        try {
            UpdateStore(context).apply { installSession = -1; status = UpdateStatus.DEFERRED }
            UpdateNotifications.cancel(context)
            UpdateScheduler.enqueue(context, UpdateScheduler.READY)
        } catch (_: Exception) { /* An updater/storage failure must never prevent a call or recording start. */ }
    }

    fun clearSession(context: Context) {
        activeSession = -1
        UpdateStore(context).installSession = -1
    }

    suspend fun begin(context: Context) = UpdateWorker.lock.withLock {
        withContext(Dispatchers.IO) {
            val store = UpdateStore(context)
            val installer = context.packageManager.packageInstaller
            var sessionId = -1
            var committed = false
            try {
                UpdateScheduler.tasks(context).verifyReady()
                require(installer.mySessions.isEmpty()) { "An installation is already pending" }
                val parameters = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    setSize(store.apk.length())
                    setInstallReason(PackageManager.INSTALL_REASON_USER)
                    if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                    if (Build.VERSION.SDK_INT >= 33) setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
                }
                if (UpdateActivityGuard.busy(context)) throw UpdateDeferred()
                sessionId = installer.createSession(parameters)
                store.installSession = sessionId
                activeSession = sessionId
                withContext(Dispatchers.Main.immediate) { watchPending(context) }
                installer.openSession(sessionId).use { session ->
                    session.openWrite(UpdatePolicy.APK, 0, store.apk.length()).use { output ->
                        store.apk.inputStream().use { input ->
                            val bytes = ByteArray(64 * 1024)
                            while (true) {
                                if (UpdateActivityGuard.busy(context) || activeSession != sessionId) throw UpdateDeferred()
                                val count = input.read(bytes)
                                if (count == -1) break
                                output.write(bytes, 0, count)
                            }
                        }
                        session.fsync(output)
                    }
                    // The final check and handoff share the main thread with service/call starts.
                    withContext(Dispatchers.Main.immediate) {
                        if (UpdateActivityGuard.busy(context) || activeSession != sessionId) throw UpdateDeferred()
                        val callback = Intent(context, UpdateInstallActivity::class.java)
                            .setAction("${context.packageName}.UPDATE_RESULT")
                            .setData(Uri.parse("callscribe://update-result/$sessionId"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        // PackageInstaller must fill the status, session ID and confirmation Intent.
                        val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                        val result = PendingIntent.getActivity(context, sessionId, callback, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
                        store.status = UpdateStatus.INSTALLING
                        session.commit(result.intentSender)
                        committed = true
                    }
                }
            } catch (failure: Exception) {
                // Finishing/rotating the UI after handoff must not cancel Android's consent dialog.
                if (!committed && sessionId >= 0) {
                    try { installer.abandonSession(sessionId) } catch (_: RuntimeException) { /* Already abandoned. */ }
                    if (store.installSession == sessionId) clearSession(context)
                }
                throw failure
            }
        }
    }
}

/** Android 10+ blocks the replaced app from reopening itself, so offer a tap instead. */
class UpdateInstalledReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val release = UpdateStore(context).release ?: return
        if (!UpdatePolicy.newer(release.tag, BuildConfig.VERSION_NAME, true)) UpdateNotifications.installed(context)
    }
}

/** Only a deliberate Settings/notification tap creates a session. Android always asks for consent. */
class UpdateInstallActivity : ComponentActivity() {
    private var working by mutableStateOf(false)
    private var allowed by mutableStateOf(false)
    private var askedToAllow = false
    private var message by mutableIntStateOf(R.string.update_install_confirmation)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AppLanguage { CallScribeTheme(darkTheme = AppSettings(this).darkTheme) { com.callscribe.app.ui.theme.AppMotionPolicy {
                Scaffold { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(stringResource(R.string.updates_title), style = MaterialTheme.typography.headlineSmall)
                        Text(stringResource(message), style = MaterialTheme.typography.bodyLarge)
                        if (!allowed) Text(stringResource(R.string.update_unknown_sources), style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = {
                            if (allowed) prepare() else runCatching { askedToAllow = true; startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:$packageName"))) }.onFailure { message = R.string.update_install_failed }
                        }, enabled = !working, modifier = Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget)) {
                            Text(stringResource(if (working) R.string.update_preparing else if (allowed) R.string.update_install else R.string.update_allow_install))
                        }
                        TextButton(onClick = { finish() }, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) { Text(stringResource(R.string.close)) }
                    }
                }
            } } }
        }
        handle(intent, fresh = savedInstanceState == null)
    }

    override fun onResume() {
        super.onResume()
        allowed = packageManager.canRequestPackageInstalls()
        if (allowed && askedToAllow) { askedToAllow = false; prepare() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent, fresh = true)
    }

    @Suppress("DEPRECATION")
    private fun handle(value: Intent, fresh: Boolean) {
        val store = UpdateStore(this)
        if (!value.hasExtra(PackageInstaller.EXTRA_STATUS)) {
            if (fresh && packageManager.canRequestPackageInstalls()) prepare()
            return
        }
        if (value.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != store.installSession || store.installSession < 0) { finish(); return }
        when (value.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                if (UpdateActivityGuard.busy(this)) { deferred(); return }
                val confirmation = if (Build.VERSION.SDK_INT >= 33) value.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else value.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirmation == null) { message = R.string.update_install_failed; return }
                UpdateNotifications.cancel(this)
                runCatching { startActivity(confirmation) }.onFailure { message = R.string.update_install_failed }
                finish()
            }
            PackageInstaller.STATUS_SUCCESS -> {
                UpdateInstaller.clearSession(this)
                store.verifiedSha = ""
                store.offered = false
                store.apk.delete()
                store.status = UpdateStatus.CURRENT
                // Bring the new version back where Android allows it (see UpdateInstalledReceiver).
                startActivity(Intent(this, com.callscribe.app.MainActivity::class.java))
                finish()
            }
            else -> {
                UpdateInstaller.clearSession(this)
                store.status = if (store.ready) UpdateStatus.READY else UpdateStatus.REJECTED
                message = R.string.update_install_failed
                working = false
            }
        }
    }

    private fun deferred() {
        UpdateInstaller.deferForCall(this)
        UpdateStore(this).status = UpdateStatus.DEFERRED
        UpdateScheduler.enqueue(this, UpdateScheduler.READY)
        Toast.makeText(this, R.string.update_deferred, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun prepare() {
        if (working) return
        if (UpdateActivityGuard.busy(this)) { deferred(); return }
        working = true
        lifecycleScope.launch {
            try { UpdateInstaller.begin(this@UpdateInstallActivity) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: UpdateDeferred) { deferred() }
            catch (_: Exception) {
                UpdateStore(this@UpdateInstallActivity).apply {
                    status = UpdateStatus.REJECTED
                    verifiedSha = ""
                    apk.delete()
                }
                message = R.string.update_install_failed
            } finally { working = UpdateStore(this@UpdateInstallActivity).installSession >= 0 }
        }
    }
}
