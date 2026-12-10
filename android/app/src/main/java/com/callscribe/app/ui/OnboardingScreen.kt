package com.callscribe.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings

@Composable
fun LanguagePicker() {
    val change = LocalLanguageChange.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.ui_language), style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = { change("en") }, modifier = Modifier.fillMaxWidth()) { Text("English") }
        OutlinedButton(onClick = { change("hi") }, modifier = Modifier.fillMaxWidth()) { Text("हिन्दी") }
    }
}

@Composable
fun OnboardingScreen(settings: AppSettings, onDone: () -> Unit, onTest: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var step by rememberSaveable { mutableIntStateOf(settings.setupStep) }
    var guide by rememberSaveable { mutableStateOf(false) }
    var permissionRefresh by remember { mutableIntStateOf(0) }
    val permissions = buildList {
        add(Manifest.permission.RECORD_AUDIO); add(Manifest.permission.READ_PHONE_STATE); add(Manifest.permission.READ_CALL_LOG)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissionRefresh++ }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) permissionRefresh++ }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    fun move(value: Int) { step = value.coerceIn(0, 4); settings.setupStep = step }
    BackHandler(enabled = step > 0 && !guide) { move(step - 1) }
    if (guide) {
        ShizukuSetupScreen(onBack = { guide = false }, onTest = { guide = false; onTest() })
        return
    }
    val titles = listOf(R.string.ui_language, R.string.permissions, R.string.background_recording, R.string.desktop_connection, R.string.shizuku_setup)
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.setup_step, step + 1, titles.size))
            LinearProgressIndicator(progress = { (step + 1f) / titles.size }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(titles[step]), style = MaterialTheme.typography.titleLarge)
            when (step) {
                0 -> { Text(stringResource(R.string.setup_intro)); LanguagePicker() }
                1 -> {
                    Text(stringResource(R.string.permissions_help))
                    permissions.forEach { permission ->
                        val label = when (permission) {
                            Manifest.permission.RECORD_AUDIO -> R.string.permission_microphone
                            Manifest.permission.READ_PHONE_STATE -> R.string.permission_phone
                            Manifest.permission.READ_CALL_LOG -> R.string.permission_caller
                            else -> R.string.permission_notifications
                        }
                        val granted = remember(permission, permissionRefresh, context) { ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED }
                        Text(stringResource(R.string.permission_status, stringResource(label), stringResource(if (granted) R.string.ready else R.string.not_granted)))
                    }
                    Button(onClick = { launcher.launch(permissions.toTypedArray()) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.allow_permissions)) }
                    OutlinedButton(onClick = { openSetupSettings(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.enable_detection)) }
                    OutlinedButton(onClick = {
                        openSetupSettings(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}")))
                    }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_app_info)) }
                    Text(stringResource(R.string.accessibility_restricted_help))
                    Text(stringResource(R.string.permission_denied_help))
                }
                2 -> BatteryGuidance()
                3 -> DesktopPairingCard(settings)
                4 -> {
                    Text(stringResource(R.string.shizuku_optional))
                    OutlinedButton(onClick = { guide = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shizuku_guide)) }
                    Text(stringResource(R.string.recording_limitations))
                }
            }
            if (step > 0) TextButton(onClick = { move(step - 1) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.back)) }
            Button(onClick = { if (step == 4) onDone() else move(step + 1) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (step == 4) R.string.finish_setup else R.string.continue_setup))
            }
            TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.setup_later)) }
            TextButton(onClick = { copyDiagnostics(context) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.copy_diagnostics)) }
        }
    }
}
