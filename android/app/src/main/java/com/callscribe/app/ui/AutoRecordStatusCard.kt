package com.callscribe.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.material3.Icon
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.R
import com.callscribe.app.accessibility.DetectionStatus
import com.callscribe.app.core.AutoRecordOffReason
import com.callscribe.app.core.AutoRecordPath
import com.callscribe.app.core.AutoRecordStatus
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.RuleMode
import com.callscribe.app.data.AppSettings
import com.callscribe.app.importing.BuiltInRecorderImport
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.LocalBrandColors

@Composable
fun AutoRecordStatusCard(settings: AppSettings, onFixSetup: () -> Unit, onFixAdvanced: () -> Unit, onFixSettings: () -> Unit,
                         onPhone: () -> Unit = onFixSettings) {
    val context = LocalContext.current
    val importAction = rememberBuiltInImportAction(settings)
    val imported by BuiltInRecorderImport.state.collectAsStateWithLifecycle()
    val detection = rememberDetectionStatus()
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(settings) {
        val observer = settings.observeSettings { revision++ }
        onDispose { observer.close() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    val status = remember(imported, detection, revision) {
        AutoRecordStatus.evaluate(
            phoneSelected = CallApp.PHONE in settings.selectedApps,
            importEnabled = imported.enabled, audioPermission = BuiltInRecorderImport.hasPermission(context),
            phoneRecorderDetected = imported.recorderDetected, importHealthy = !imported.failed,
            whatsAppSelected = settings.selectedApps.any { it == CallApp.WHATSAPP || it == CallApp.WHATSAPP_BUSINESS },
            accessibilityEnabled = detection.enabled, accessibilityHealthy = detection.active,
            microphone = detection != DetectionStatus.MICROPHONE_MISSING,
            automaticRules = settings.rules.mode != RuleMode.ASK && settings.rules.recordUnknown &&
                (settings.rules.mode != RuleMode.ALLOWLIST || settings.rules.selectedContacts.isNotEmpty())
        )
    }
    // A deliberate payment pause is explained by its own Home card; never prompt an immediate reconnect.
    AutoRecordStatusContent(status, paymentPaused = settings.whatsAppPaymentPaused, detectionMayBePaused = detection == DetectionStatus.MAY_BE_PAUSED,
        onPhone = onPhone, onWhatsApp = onFixAdvanced, onFix = {
        if (status.reason == AutoRecordOffReason.AUDIO_PERMISSION) importAction.request()
        else if (status.reason == AutoRecordOffReason.NO_APPS || status.reason == AutoRecordOffReason.CALL_RULES) onFixSettings()
        else if (status.reason == AutoRecordOffReason.ACCESSIBILITY) onFixAdvanced()
        else onFixSetup()
    })
    if (importAction.failed) Text(stringResource(R.string.builtin_import_failed), color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun AutoRecordStatusContent(status: AutoRecordStatus, detectionMayBePaused: Boolean = false, paymentPaused: Boolean = false,
    onPhone: () -> Unit = {}, onWhatsApp: () -> Unit = {}, onFix: () -> Unit = {}) {
    val phone = AutoRecordPath.PHONE_BUILT_IN in status.paths
    val whatsapp = AutoRecordPath.WHATSAPP_ACCESSIBILITY in status.paths && !paymentPaused
    Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.rowGap)) {
        Text(stringResource(R.string.polish_auto_summary,
            stringResource(if (phone) R.string.polish_phone_on else R.string.polish_phone_off),
            stringResource(if (whatsapp) R.string.polish_whatsapp_on else R.string.polish_whatsapp_off)),
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        GroupCard {
            HomeStatusRow(stringResource(R.string.calls_phone), stringResource(if (phone) R.string.builtin_enabled else R.string.polish_phone_not_imported), phone, onPhone)
            GroupDivider()
            HomeStatusRow(stringResource(R.string.whatsapp_recording), stringResource(when {
                paymentPaused -> R.string.payment_paused_title
                detectionMayBePaused -> R.string.detection_warning
                whatsapp -> R.string.detection_active
                else -> R.string.detection_off
            }), whatsapp, onWhatsApp)
            if (!status.on && !paymentPaused) {
                GroupDivider()
                Column(Modifier.padding(horizontal = AppSpacing.medium)) {
                SettingsRow(stringResource(R.string.auto_record_fix), stringResource(when (status.reason) {
                    AutoRecordOffReason.NO_APPS -> R.string.auto_record_no_apps
                    AutoRecordOffReason.IMPORT_DISABLED -> R.string.auto_record_import_disabled
                    AutoRecordOffReason.AUDIO_PERMISSION -> R.string.auto_record_audio_permission
                    AutoRecordOffReason.IMPORT_FAILED -> R.string.builtin_import_failed
                    AutoRecordOffReason.PHONE_RECORDER -> R.string.builtin_phone_instructions
                    AutoRecordOffReason.MICROPHONE -> R.string.detection_microphone_missing
                    AutoRecordOffReason.ACCESSIBILITY -> R.string.auto_record_accessibility
                    AutoRecordOffReason.CALL_RULES -> R.string.auto_record_call_rules
                }), enabled = true, onClick = onFix)
                }
            }
        }
    }
}

@Composable
internal fun StatusLabel(label: String, on: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpacing.small),
        modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Box(Modifier.size(AppSpacing.small).background(if (on) LocalBrandColors.current.success else MaterialTheme.colorScheme.onSurfaceVariant, CircleShape))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HomeStatusRow(title: String, status: String, on: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = AppSpacing.action).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = AppSpacing.medium, vertical = AppSpacing.small),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpacing.rowGap)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AppSpacing.tiny)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            StatusLabel(status, on)
        }
        Icon(AppIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
