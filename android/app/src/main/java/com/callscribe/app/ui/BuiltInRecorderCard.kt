package com.callscribe.app.ui

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun BuiltInRecorderCard(settings: AppSettings) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val state by BuiltInRecorderImport.state.collectAsStateWithLifecycle()
    var enabling by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    fun enable() {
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
    AppCard {
        Text(stringResource(R.string.builtin_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.builtin_recommended), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary)
        Text(stringResource(if (state.recorderDetected) R.string.builtin_phone_recorded else R.string.builtin_phone_instructions))
        Text(stringResource(R.string.builtin_import_help), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!state.enabled || !state.permission) {
            PrimaryButton(stringResource(if (enabling) R.string.builtin_enabling else R.string.builtin_enable), onClick = {
                if (BuiltInRecorderImport.hasPermission(context)) enable()
                else {
                    val blocked = permissionDestination(false, settings.permissionRequested(permission),
                        activity?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, permission) } == true) == PermissionDestination.APP_INFO
                    if (blocked) openSetupSettings(activity ?: context, appInfoIntent(context))
                    else try { launcher.launch(permission) }
                    catch (_: RuntimeException) { openSetupSettings(activity ?: context, appInfoIntent(context)) }
                }
            }, modifier = Modifier.fillMaxWidth(), enabled = !enabling)
        } else {
            Text(stringResource(R.string.builtin_enabled), color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            OutlinedButton(onClick = { BuiltInRecorderImport.importOlder(context) },
                modifier = Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget),
                enabled = state.olderCount > 0 && !state.running) {
                Text(stringResource(R.string.builtin_import_older, state.olderCount))
            }
        }
        if (failed || state.failed) {
            Text(stringResource(R.string.builtin_import_failed), color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            OutlinedButton(onClick = { if (!state.enabled) enable() else BuiltInRecorderImport.refresh() },
                modifier = Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget), enabled = !enabling && !state.running) {
                Text(stringResource(R.string.retry))
            }
        }
    }
}
