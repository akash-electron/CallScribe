package com.callscribe.app.ui

import android.content.ClipData
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import com.callscribe.app.ui.theme.MotionOutlinedButton as OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.R
import com.callscribe.app.accessibility.DetectionDiagnostics
import com.callscribe.app.accessibility.DetectionStatus
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable fun DetectionHealthRow() {
    val context = LocalContext.current
    val navigation = LocalActivity.current ?: context
    val status = rememberDetectionStatus()
    if (!status.enabled) {
        SettingsSection(stringResource(R.string.settings_accessibility_status)) {
            Text(stringResource(R.string.normal_mode), style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Text(stringResource(R.string.normal_mode_help), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val reason = when (status) {
        DetectionStatus.MICROPHONE_MISSING -> R.string.detection_microphone_missing
        DetectionStatus.DISCONNECTED -> R.string.detection_not_bound
        DetectionStatus.MAY_BE_PAUSED -> R.string.detection_heartbeat_missing
        else -> R.string.detection_healthy
    }
    SettingsSection(stringResource(R.string.settings_accessibility_status)) {
        Text(stringResource(when (status) {
            DetectionStatus.MAY_BE_PAUSED -> R.string.detection_warning
            DetectionStatus.ACTIVE -> R.string.detection_active
            else -> R.string.detection_off
        }),
            style = MaterialTheme.typography.titleSmall)
        Text(stringResource(reason), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = { openCallDetectionSettings(navigation) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.turn_off_whatsapp_recording))
        }
    }
}

@Composable fun DetectionLogScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val exportLabel = stringResource(R.string.export_detection_log)
    val entries by DetectionDiagnostics.entries.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { DetectionDiagnostics.initialize(context) }
    SettingsScaffold(stringResource(R.string.diagnostics_title), onBack) {
            item { DetectionHealthRow() }
            item { SectionTitle(stringResource(R.string.detection_log)) }
            item { Text(stringResource(R.string.detection_log_help), style = MaterialTheme.typography.bodyMedium) }
            item { PrimaryButton(stringResource(R.string.export_detection_log), onClick = {
                runCatching {
                    val directory = File(context.cacheDir, "detection-diagnostics").apply { mkdirs() }
                    val file = File(directory, "detection-log.txt").apply { writeText(DetectionDiagnostics.report()) }
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_STREAM, uri).apply { clipData = ClipData.newRawUri("Detection log", uri) }
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), exportLabel))
                }.onFailure { Toast.makeText(context, R.string.diagnostics_failed, Toast.LENGTH_LONG).show() }
            }, modifier = Modifier.fillMaxWidth()) }
            item { OutlinedButton(onClick = { openSetupSettings(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.call_notification_access)) } }
            items(entries.reversed()) { entry ->
                Column {
                    Text("${entry.event.name} ${entry.app?.label.orEmpty()}", style = MaterialTheme.typography.bodyMedium)
                    Text(DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(entry.time)),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    GroupDivider()
                }
            }
    }
}
