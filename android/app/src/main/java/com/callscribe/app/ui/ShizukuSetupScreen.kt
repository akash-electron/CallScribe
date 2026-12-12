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
import com.callscribe.app.ui.theme.MotionButton as Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.callscribe.app.ui.theme.MotionOutlinedButton as OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import com.callscribe.app.ui.theme.MotionTextButton as TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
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
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.modalEnter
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
@OptIn(ExperimentalMaterial3Api::class)
fun ShizukuSettingsCard(settings: AppSettings, onSetup: () -> Unit) {
    val actionFailed = stringResource(R.string.shizuku_action_failed)
    val modeLabel = stringResource(R.string.shizuku_mode)
    val controller = rememberShizukuController()
    val status by controller.status.collectAsStateWithLifecycle()
    var enabled by remember { mutableStateOf(settings.shizukuEnabled) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var details by rememberSaveable { mutableStateOf(false) }
    Column {
        SettingsToggle(stringResource(R.string.shizuku_mode), shizukuLabel(status), enabled) { enabled = it; settings.shizukuEnabled = it }
        SettingsAction(stringResource(R.string.shizuku_setup), AppIcons.GraphicEq) { details = true }
    }
    if (details) ModalBottomSheet(onDismissRequest = { details = false }, modifier = Modifier.modalEnter(), containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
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
            TextButton(onClick = { details = false; onSetup() }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shizuku_guide)) }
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
    ShizukuSetupPage(status, message, onBack, onTest,
        onInstall = { message = controller.install()?.let { actionFailed } },
        onOpen = { message = controller.openApp()?.let { actionFailed } },
        onPermission = { message = controller.requestPermission()?.let { actionFailed } },
        onDeveloper = { if (!openSetupSettings(context, Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))) message = settingsHelp })
}

@Composable
internal fun ShizukuSetupPage(status: ShizukuStatus, message: String? = null, onBack: () -> Unit = {}, onTest: () -> Unit = {},
                              onInstall: () -> Unit = {}, onOpen: () -> Unit = {}, onPermission: () -> Unit = {}, onDeveloper: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    Scaffold(topBar = {
        AppBar(stringResource(R.string.shizuku_setup), onBack)
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Text(stringResource(R.string.shizuku_record_silent), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.shizuku_description), Modifier.padding(top = 8.dp))
                Text(shizukuLabel(status), Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, fontWeight = FontWeight.SemiBold)
            }
            item {
                SetupStep(stringResource(R.string.shizuku_step1), stringResource(R.string.shizuku_step1_help)) {
                    OutlinedButton(onClick = onInstall, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shizuku_install)) }
                }
            }
            item { SetupStep(stringResource(R.string.shizuku_step2), stringResource(R.string.shizuku_step2_help)) }
            if (Build.VERSION.SDK_INT >= 30) {
                item {
                    SetupStep(stringResource(R.string.shizuku_step3), stringResource(R.string.shizuku_step3_help)) {
                        OutlinedButton(onClick = onDeveloper, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_developer)) }
                    }
                }
                item { SetupStep(stringResource(R.string.shizuku_step4), stringResource(R.string.shizuku_step4_help)) }
                item { SetupStep(stringResource(R.string.shizuku_step5), stringResource(R.string.shizuku_step5_help)) {
                    OutlinedButton(onClick = onOpen, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shizuku_open)) }
                } }
            } else {
                item { SetupStep(stringResource(R.string.shizuku_old3), stringResource(R.string.shizuku_old3_help)) }
                item { SetupStep(stringResource(R.string.shizuku_old4), stringResource(R.string.shizuku_old4_help)) {
                    Text(stringResource(R.string.shizuku_adb_command), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.shizuku_old_limit), style = MaterialTheme.typography.bodySmall)
                } }
            }
            item {
                SetupStep(stringResource(R.string.shizuku_step6), stringResource(R.string.shizuku_step6_help)) {
                    Button(onClick = onPermission, enabled = status == ShizukuStatus.PERMISSION_NEEDED, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.shizuku_request)) }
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
internal fun shizukuLabel(status: ShizukuStatus): String = stringResource(when (status) {
    ShizukuStatus.NOT_INSTALLED -> R.string.shizuku_status_missing
    ShizukuStatus.NOT_RUNNING -> R.string.shizuku_status_stopped
    ShizukuStatus.PERMISSION_NEEDED -> R.string.shizuku_status_permission
    ShizukuStatus.READY -> R.string.shizuku_status_ready
})

@Composable
private fun SetupStep(title: String, description: String, actions: @Composable () -> Unit = {}) {
    GroupCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(description)
            actions()
        }
    }
}
