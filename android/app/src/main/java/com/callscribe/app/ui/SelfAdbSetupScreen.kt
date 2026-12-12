package com.callscribe.app.ui

import com.callscribe.app.ui.theme.MotionOutlinedButton as OutlinedButton

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import com.callscribe.app.data.AppSettings
import com.callscribe.app.selfadb.SelfAdbController
import com.callscribe.app.selfadb.SelfAdbState

@Composable fun selfAdbLabel(state: SelfAdbState): String = stringResource(when (state) {
    SelfAdbState.CONNECTED -> R.string.adb_connected
    SelfAdbState.NEEDS_WIFI -> R.string.adb_needs_wifi
    SelfAdbState.NEEDS_PAIR -> R.string.adb_needs_pair
    SelfAdbState.RETRY_PAIR -> R.string.adb_needs_repair
    SelfAdbState.SEARCHING -> R.string.adb_searching
    SelfAdbState.PAIRING -> R.string.adb_pairing
    SelfAdbState.CONNECTING -> R.string.adb_connecting
    SelfAdbState.UNSUPPORTED -> R.string.adb_unsupported
    SelfAdbState.OFF -> R.string.adb_off
})

@Composable fun SelfAdbSetupScreen(onBack: () -> Unit, onTest: () -> Unit) {
    val context = LocalContext.current
    val navigation = LocalActivity.current ?: context
    val status by SelfAdbController.status.collectAsStateWithLifecycle()
    val settings = remember { AppSettings(context) }
    var enabled by remember { mutableStateOf(settings.selfAdbEnabled) }
    var notificationDenied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationDenied = !granted
        if (granted) SelfAdbController.beginPairing(context)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { SelfAdbController.initialize(context); SelfAdbController.refresh() }
    SettingsScaffold(stringResource(R.string.better_call_audio), onBack) {
            item { SettingsSection {
                Text(stringResource(R.string.adb_recommended), style = MaterialTheme.typography.titleMedium)
                SettingsToggle(stringResource(R.string.better_call_audio), stringResource(R.string.adb_description), enabled) {
                    enabled = it; settings.selfAdbEnabled = it; SelfAdbController.refresh()
                }
                Text(selfAdbLabel(status.state), style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Text(stringResource(R.string.adb_fallback), style = MaterialTheme.typography.bodyMedium)
            } }
            item { SettingsSection { Text(stringResource(R.string.adb_step1), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.adb_step1_help)) } }
            item { SettingsSection {
                Text(stringResource(R.string.adb_step2), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.adb_step2_help))
                PrimaryButton(stringResource(R.string.adb_start_pairing), onClick = {
                    enabled = true; settings.selfAdbEnabled = true
                    if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else SelfAdbController.beginPairing(context)
                }, modifier = Modifier.fillMaxWidth(), enabled = Build.VERSION.SDK_INT >= 30)
                if (notificationDenied) Text(stringResource(R.string.adb_notification_needed), color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = { openSetupSettings(navigation, Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), Intent(Settings.ACTION_SETTINGS)) },
                    modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_developer)) }
            } }
            item { SettingsSection {
                Text(stringResource(R.string.adb_step3), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.adb_step3_help))
            } }
            item { SettingsSection {
                Text(stringResource(R.string.adb_reconnect_help))
                OutlinedButton(onClick = { SelfAdbController.refresh(); SelfAdbController.reconnect() }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.adb_reconnect))
                }
                OutlinedButton(onClick = onTest, modifier = Modifier.fillMaxWidth(), enabled = status.state == SelfAdbState.CONNECTED) {
                    Text(stringResource(R.string.test_audio))
                }
            } }
    }
}
