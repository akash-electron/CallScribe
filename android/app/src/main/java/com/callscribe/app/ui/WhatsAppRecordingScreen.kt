package com.callscribe.app.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import com.callscribe.app.ui.theme.MotionOutlinedButton as OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import com.callscribe.app.ui.theme.AppIcons

@Composable
fun WhatsAppRecordingScreen(settings: AppSettings, onBack: () -> Unit, onSelfAdbSetup: () -> Unit,
                            onShizukuSetup: () -> Unit, onTest: () -> Unit, onMatrixTest: () -> Unit = {}) {
    val context = LocalContext.current
    val navigation = LocalActivity.current ?: context
    var speaker by remember { mutableStateOf(settings.autoSpeaker) }
    var smartEnhance by remember { mutableStateOf(settings.smartEnhance) }
    BackHandler(onBack = onBack)
    Scaffold(topBar = { AppBar(stringResource(R.string.whatsapp_recording_advanced), onBack) }) { padding ->
        AppList(padding) {
            item { AppCard {
                Text(stringResource(R.string.whatsapp_recording_optional), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.whatsapp_accessibility_explanation))
                Text(stringResource(R.string.whatsapp_mic_honesty))
                Text(stringResource(R.string.earbuds_hint), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.whatsapp_developer_explanation))
                Text(stringResource(R.string.normal_mode_help), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
            item { DetectionHealthRow() }
            item { AppCard {
                SettingsAction(stringResource(R.string.open_accessibility), AppIcons.Accessibility) { openCallDetectionSettings(navigation) }
                if (Build.VERSION.SDK_INT >= 33) {
                    Text(stringResource(R.string.accessibility_restricted_help), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { openSetupSettings(navigation, appInfoIntent(context)) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.open_app_info))
                    }
                }
                SettingsAction(stringResource(R.string.call_notification_access), AppIcons.Notifications) {
                    openSetupSettings(navigation, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            } }
            item { AppCard {
                SettingsToggle(stringResource(R.string.smart_enhance), stringResource(R.string.smart_enhance_help), smartEnhance) {
                    smartEnhance = it
                    settings.smartEnhance = it
                }
                SettingsAction(stringResource(R.string.better_call_audio), AppIcons.GraphicEq, onSelfAdbSetup)
                Text(stringResource(R.string.adb_recommended), style = MaterialTheme.typography.bodySmall)
                ShizukuSettingsCard(settings, onShizukuSetup)
                SettingsToggle(stringResource(R.string.auto_speaker), stringResource(R.string.auto_speaker_help), speaker) {
                    speaker = it
                    settings.autoSpeaker = it
                }
                SettingsAction(stringResource(R.string.test_audio), AppIcons.GraphicEq, onTest)
                SettingsAction(stringResource(R.string.matrix_title), AppIcons.GraphicEq, onMatrixTest)
            } }
        }
    }
}
