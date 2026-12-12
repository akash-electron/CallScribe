package com.callscribe.app.ui

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.R
import com.callscribe.app.core.PermissionDestination
import com.callscribe.app.core.permissionDestination
import com.callscribe.app.data.AppSettings
import com.callscribe.app.importing.BuiltInRecorderImport
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.core.CallApp
import com.callscribe.app.ui.theme.LocalSetupStatusColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal data class BuiltInImportAction(val enabling: Boolean, val failed: Boolean, val request: () -> Unit)

/** Shared by setup and Home's one-tap Fix, including permission recovery in App info. */
@Composable
internal fun rememberBuiltInImportAction(settings: AppSettings): BuiltInImportAction {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    var enabling by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun enable() {
        if (enabling) return
        scope.launch {
            enabling = true
            try { BuiltInRecorderImport.enable(context); failed = false }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
            finally { enabling = false }
        }
    }
    val permission = BuiltInRecorderImport.permission()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        settings.markPermissionRequested(permission)
        if (granted) enable() else BuiltInRecorderImport.refresh()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        BuiltInRecorderImport.refresh()
        if (BuiltInRecorderImport.hasPermission(context) && settings.builtInImportEnabledAt == 0L &&
            settings.permissionRequested(permission)) enable()
    }
    return BuiltInImportAction(enabling, failed) {
        if (BuiltInRecorderImport.hasPermission(context)) enable()
        else {
            val blocked = permissionDestination(false, settings.permissionRequested(permission),
                activity?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, permission) } == true) == PermissionDestination.APP_INFO
            if (blocked) openSetupSettings(activity ?: context, appInfoIntent(context))
            else try { launcher.launch(permission) }
            catch (_: RuntimeException) { openSetupSettings(activity ?: context, appInfoIntent(context)) }
        }
    }
}

@Composable
fun BuiltInRecorderCard(settings: AppSettings, inChecklist: Boolean = false, inSettings: Boolean = false) {
    val context = LocalContext.current
    val state by BuiltInRecorderImport.state.collectAsStateWithLifecycle()
    var apps by remember { mutableStateOf(settings.selectedApps) }
    DisposableEffect(settings) {
        val observer = settings.observeRules { apps = settings.selectedApps }
        onDispose { observer.close() }
    }
    val action = rememberBuiltInImportAction(settings)
    val content: @Composable ColumnScope.() -> Unit = {
        if (!inSettings) Text(stringResource(R.string.builtin_title), style = MaterialTheme.typography.titleMedium)
        StatusLabel(stringResource(if (state.recorderDetected) R.string.polish_phone_recorded else R.string.polish_phone_not_imported),
            state.recorderDetected)
        SettingsToggle(stringResource(R.string.polish_import_automatically),
            if (action.enabling) stringResource(R.string.builtin_enabling) else null,
            state.enabled && state.permission && CallApp.PHONE in apps, enabled = !action.enabling) { enabled ->
            if (enabled) {
                settings.selectedApps = settings.selectedApps + CallApp.PHONE
                action.request()
            } else settings.selectedApps = settings.selectedApps - CallApp.PHONE
        }
        Text(stringResource(R.string.polish_import_help), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        SettingsRow(stringResource(R.string.builtin_import_older, state.olderCount), icon = AppIcons.Calls,
            enabled = state.enabled && state.permission && state.olderCount > 0 && !state.running,
            onClick = { BuiltInRecorderImport.importOlder(context) })
        SettingsAction(stringResource(R.string.polish_open_phone_recorder), AppIcons.Settings) { openPhoneRecorderSettings(context) }
        if (action.failed || state.failed) {
            Text(stringResource(R.string.builtin_import_failed), color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            SettingsRow(stringResource(R.string.retry), icon = AppIcons.Retry, enabled = !action.enabling && !state.running, onClick = action.request)
        }
    }
    if (inSettings) androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.rowGap), content = content)
    else if (inChecklist) {
        Surface(color = if (state.recorderDetected) LocalSetupStatusColors.current.neededContainer
            else MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(AppSpacing.medium),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.small), content = content)
        }
    } else AppCard(content = content)
}

/** OEMs own call-recording settings; open their call settings, then the dialer's app page. */
internal fun openPhoneRecorderSettings(context: android.content.Context) {
    val dialer = context.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage
    openSetupSettings(context, *listOfNotNull(
        android.content.Intent(android.telecom.TelecomManager.ACTION_SHOW_CALL_SETTINGS).apply { dialer?.let(::setPackage) },
        dialer?.let { android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$it")) },
        android.content.Intent(android.provider.Settings.ACTION_SETTINGS)
    ).toTypedArray())
}
