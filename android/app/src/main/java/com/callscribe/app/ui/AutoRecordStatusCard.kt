package com.callscribe.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.R
import com.callscribe.app.accessibility.CallAccessibilityService
import com.callscribe.app.accessibility.DetectionDiagnostics
import com.callscribe.app.core.AutoRecordOffReason
import com.callscribe.app.core.AutoRecordPath
import com.callscribe.app.core.AutoRecordStatus
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.RuleMode
import com.callscribe.app.data.AppSettings
import com.callscribe.app.importing.BuiltInRecorderImport
import com.callscribe.app.ui.theme.AppRadii
import com.callscribe.app.ui.theme.AppSpacing

@Composable
fun AutoRecordStatusCard(settings: AppSettings, onFixSetup: () -> Unit, onFixAdvanced: () -> Unit, onFixSettings: () -> Unit) {
    val context = LocalContext.current
    val importAction = rememberBuiltInImportAction(settings)
    val imported by BuiltInRecorderImport.state.collectAsStateWithLifecycle()
    val health by DetectionDiagnostics.health.collectAsStateWithLifecycle()
    val connected by CallAccessibilityService.connected.collectAsStateWithLifecycle()
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(settings) {
        val observer = settings.observeRules { revision++ }
        onDispose { observer.close() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    val status = remember(imported, health, connected, revision) {
        AutoRecordStatus.evaluate(
            phoneSelected = CallApp.PHONE in settings.selectedApps,
            importEnabled = imported.enabled, audioPermission = BuiltInRecorderImport.hasPermission(context),
            phoneRecorderDetected = imported.recorderDetected, importHealthy = !imported.failed,
            whatsAppSelected = settings.selectedApps.any { it == CallApp.WHATSAPP || it == CallApp.WHATSAPP_BUSINESS },
            accessibilityEnabled = callDetectionEnabled(context), accessibilityHealthy = connected && health.active(),
            microphone = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
            automaticRules = settings.rules.mode != RuleMode.ASK && settings.rules.recordUnknown &&
                (settings.rules.mode != RuleMode.ALLOWLIST || settings.rules.entries.isNotEmpty())
        )
    }
    AutoRecordStatusContent(status) {
        if (status.reason == AutoRecordOffReason.AUDIO_PERMISSION) importAction.request()
        else if (status.reason == AutoRecordOffReason.NO_APPS || status.reason == AutoRecordOffReason.CALL_RULES) onFixSettings()
        else if (status.reason == AutoRecordOffReason.ACCESSIBILITY) onFixAdvanced()
        else onFixSetup()
    }
    if (importAction.failed) Text(stringResource(R.string.builtin_import_failed), color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun AutoRecordStatusContent(status: AutoRecordStatus, onFix: () -> Unit = {}) {
    val warning = !status.on || status.reason == AutoRecordOffReason.AUDIO_PERMISSION
    Surface(shape = RoundedCornerShape(AppRadii.group), modifier = Modifier.fillMaxWidth(),
        color = if (warning) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(AppSpacing.medium), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
            Text(stringResource(if (status.on) R.string.auto_record_on else R.string.auto_record_off),
                style = MaterialTheme.typography.titleMedium,
                color = if (warning) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (status.on) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpacing.small), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                    status.paths.forEach { path ->
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(AppRadii.pill)) {
                            Text(stringResource(when (path) {
                                AutoRecordPath.PHONE_BUILT_IN -> R.string.auto_record_phone_chip
                                AutoRecordPath.WHATSAPP_ACCESSIBILITY -> R.string.auto_record_whatsapp_chip
                            }), Modifier.padding(horizontal = AppSpacing.rowGap, vertical = AppSpacing.small),
                                color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
            if (warning) {
                Text(stringResource(when (status.reason) {
                    AutoRecordOffReason.NO_APPS -> R.string.auto_record_no_apps
                    AutoRecordOffReason.IMPORT_DISABLED -> R.string.auto_record_import_disabled
                    AutoRecordOffReason.AUDIO_PERMISSION -> R.string.auto_record_audio_permission
                    AutoRecordOffReason.IMPORT_FAILED -> R.string.builtin_import_failed
                    AutoRecordOffReason.PHONE_RECORDER -> R.string.builtin_phone_instructions
                    AutoRecordOffReason.MICROPHONE -> R.string.detection_microphone_missing
                    AutoRecordOffReason.ACCESSIBILITY -> R.string.auto_record_accessibility
                    AutoRecordOffReason.CALL_RULES -> R.string.auto_record_call_rules
                }), color = MaterialTheme.colorScheme.onErrorContainer)
                TextButton(onClick = onFix, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) {
                    Text(stringResource(R.string.auto_record_fix), color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }
    }
}
