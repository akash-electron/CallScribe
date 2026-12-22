package com.callscribe.app.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import com.callscribe.app.ui.theme.MotionButton as Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.callscribe.app.ui.theme.MotionOutlinedButton as OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.callscribe.app.BuildConfig
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.updates.UpdateInstallActivity
import com.callscribe.app.updates.UpdatePolicy
import com.callscribe.app.updates.UpdateScheduler
import com.callscribe.app.updates.UpdateStatus
import com.callscribe.app.updates.UpdateStore

@Composable
fun UpdateSettingsCard(settings: AppSettings) {
    val context = LocalContext.current
    val store = remember(context) { UpdateStore(context) }
    var revision by remember { mutableIntStateOf(0) }
    var automatic by remember(settings) { mutableStateOf(settings.autoUpdateCheck) }
    DisposableEffect(store) {
        val observation = store.observe { revision++ }
        onDispose { observation.close() }
    }
    val status = remember(store, revision) { store.status }
    val release = remember(store, revision) { store.release }
    val ready = remember(store, revision) { store.ready }
    val offered = remember(store, revision) { store.offered }
    // One tap downloads and then opens the installer; leaving this screen keeps the ready notification.
    var installWhenReady by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(status, ready) {
        if (!installWhenReady) return@LaunchedEffect
        if (status == UpdateStatus.READY && ready) {
            installWhenReady = false
            context.startActivity(Intent(context, UpdateInstallActivity::class.java))
        } else if (status in setOf(UpdateStatus.REJECTED, UpdateStatus.CHECK_FAILED, UpdateStatus.DEFERRED)) installWhenReady = false
    }
    val working = status in setOf(UpdateStatus.QUEUED, UpdateStatus.CHECKING, UpdateStatus.DOWNLOADING, UpdateStatus.INSTALLING)
    SettingsSection(stringResource(R.string.updates_title)) {
        Text(stringResource(R.string.update_current, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.update_latest, release?.tag ?: stringResource(R.string.update_not_checked)),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SettingsToggle(stringResource(R.string.update_automatic), stringResource(R.string.update_automatic_help), automatic) {
            automatic = it
            settings.autoUpdateCheck = it
            UpdateScheduler.schedule(context)
        }
        if (UpdatePolicy.isTestBuild(BuildConfig.VERSION_NAME)) Text(stringResource(R.string.update_test_build),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val notes = release?.notes?.lineSequence()?.filter(String::isNotBlank)?.take(3)?.map { line ->
            line.trim().replace(Regex("^#{1,6}\\s+"), "").replace("**", "").replace("`", "")
        }?.joinToString("\n")?.take(700).orEmpty()
        if (notes.isNotBlank()) Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
            Text(stringResource(R.string.update_release_notes), style = MaterialTheme.typography.titleSmall)
            Text(notes, style = MaterialTheme.typography.bodyMedium)
        }
        if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
        val message = when (status) {
            UpdateStatus.IDLE -> R.string.update_idle
            UpdateStatus.QUEUED -> R.string.update_queued
            UpdateStatus.CHECKING -> R.string.update_checking
            UpdateStatus.CURRENT -> if (release == null) R.string.update_no_release else R.string.update_current_status
            UpdateStatus.AVAILABLE -> R.string.update_available
            UpdateStatus.DOWNLOADING -> R.string.update_downloading
            UpdateStatus.READY -> R.string.update_ready_notification
            UpdateStatus.DEFERRED -> R.string.update_deferred
            UpdateStatus.INSTALLING -> R.string.update_preparing
            UpdateStatus.CHECK_FAILED -> R.string.update_check_failed
            UpdateStatus.REJECTED -> R.string.update_rejected
        }
        Text(stringResource(message), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodySmall,
            color = if (status in setOf(UpdateStatus.CHECK_FAILED, UpdateStatus.REJECTED)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = {
            store.status = UpdateStatus.QUEUED
            UpdateScheduler.enqueue(context, UpdateScheduler.CHECK)
        }, enabled = !working, modifier = Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget)) {
            Text(stringResource(R.string.update_check_now))
        }
        if (offered) Button(onClick = {
            if (ready) context.startActivity(Intent(context, UpdateInstallActivity::class.java))
            else {
                installWhenReady = true
                store.status = UpdateStatus.QUEUED
                UpdateScheduler.enqueue(context, UpdateScheduler.DOWNLOAD)
            }
        }, enabled = !working, modifier = Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget)) {
            Text(stringResource(if (ready) R.string.update_install else R.string.update_download))
        }
    }
}
