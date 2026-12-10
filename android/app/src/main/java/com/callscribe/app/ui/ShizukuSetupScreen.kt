package com.callscribe.app.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.core.ShizukuStatus
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import com.callscribe.app.shizuku.ShizukuController

@Composable
fun rememberShizukuController(): ShizukuController {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val controller = remember(context) { ShizukuController(context.applicationContext) }
    DisposableEffect(controller, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) controller.refresh() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer); controller.close() }
    }
    return controller
}

@Composable
fun ShizukuSettingsCard(settings: AppSettings, onSetup: () -> Unit) {
    val actionFailed = stringResource(R.string.shizuku_action_failed)
    val modeLabel = stringResource(R.string.shizuku_mode)
    val controller = rememberShizukuController()
    val status by controller.status.collectAsStateWithLifecycle()
    var enabled by remember { mutableStateOf(settings.shizukuEnabled) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.shizuku_mode), fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.shizuku_off_default), style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = enabled, onCheckedChange = { enabled = it; settings.shizukuEnabled = it },
                    modifier = Modifier.semantics { contentDescription = modeLabel })
            }
            Text(shizukuLabel(status), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.shizuku_fallback_help), style = MaterialTheme.typography.bodySmall)
            Button(onClick = { message = controller.requestPermission()?.let { actionFailed } }, enabled = status == ShizukuStatus.PERMISSION_NEEDED,
                modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shizuku_request)) }
            OutlinedButton(onClick = { message = controller.openApp()?.let { actionFailed } }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shizuku_open)) }
            TextButton(onClick = onSetup, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shizuku_guide)) }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShizukuSetupScreen(onBack: () -> Unit, onTest: () -> Unit) {
    val context = LocalContext.current
    val actionFailed = stringResource(R.string.shizuku_action_failed)
    val settingsHelp = stringResource(R.string.open_settings_manually)
    val controller = rememberShizukuController()
    val status by controller.status.collectAsStateWithLifecycle()
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.shizuku_setup)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
        })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Text(stringResource(R.string.shizuku_record_silent), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.shizuku_description), Modifier.padding(top = 8.dp))
                Text(shizukuLabel(status), Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, fontWeight = FontWeight.SemiBold)
            }
            item {
                SetupStep(stringResource(R.string.shizuku_step1), stringResource(R.string.shizuku_step1_help)) {
                    OutlinedButton(onClick = { message = controller.install()?.let { actionFailed } }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shizuku_install)) }
                }
            }
            item { SetupStep(stringResource(R.string.shizuku_step2), stringResource(R.string.shizuku_step2_help)) }
            if (Build.VERSION.SDK_INT >= 30) {
                item {
                    SetupStep(stringResource(R.string.shizuku_step3), stringResource(R.string.shizuku_step3_help)) {
                        OutlinedButton(onClick = {
                            try { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                            catch (_: RuntimeException) { message = settingsHelp }
                        }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_developer)) }
                    }
                }
                item { SetupStep(stringResource(R.string.shizuku_step4), stringResource(R.string.shizuku_step4_help)) }
                item { SetupStep(stringResource(R.string.shizuku_step5), stringResource(R.string.shizuku_step5_help)) {
                    OutlinedButton(onClick = { message = controller.openApp()?.let { actionFailed } }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shizuku_open)) }
                } }
            } else {
                item { SetupStep(stringResource(R.string.shizuku_old3), stringResource(R.string.shizuku_old3_help)) }
                item { SetupStep(stringResource(R.string.shizuku_old4), stringResource(R.string.shizuku_old4_help)) {
                    Text("adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh", style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.shizuku_old_limit), style = MaterialTheme.typography.bodySmall)
                } }
            }
            item {
                SetupStep(stringResource(R.string.shizuku_step6), stringResource(R.string.shizuku_step6_help)) {
                    Button(onClick = { message = controller.requestPermission()?.let { actionFailed } }, enabled = status == ShizukuStatus.PERMISSION_NEEDED, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shizuku_request)) }
                    if (status == ShizukuStatus.READY) Text(stringResource(R.string.shizuku_permission_ready), color = MaterialTheme.colorScheme.primary)
                    message?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                }
            }
            item {
                SetupStep(stringResource(R.string.shizuku_step7), stringResource(R.string.shizuku_step7_help)) {
                    Button(onClick = onTest, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.test_audio)) }
                }
            }
            item { Text(stringResource(R.string.shizuku_restart), fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun shizukuLabel(status: ShizukuStatus): String = stringResource(when (status) {
    ShizukuStatus.NOT_INSTALLED -> R.string.shizuku_status_missing
    ShizukuStatus.NOT_RUNNING -> R.string.shizuku_status_stopped
    ShizukuStatus.PERMISSION_NEEDED -> R.string.shizuku_status_permission
    ShizukuStatus.READY -> R.string.shizuku_status_ready
})

@Composable
private fun SetupStep(title: String, description: String, actions: @Composable () -> Unit = {}) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(description)
            actions()
        }
    }
}
