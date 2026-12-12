package com.callscribe.app.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.callscribe.app.R
import com.callscribe.app.core.CallApp
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.ThemeMode
import com.callscribe.app.notifications.AppNotifications
import com.callscribe.app.ui.theme.AppIcons

@Composable
fun AppearanceScreen(settings: AppSettings, onBack: () -> Unit) {
    var mode by remember { mutableStateOf(settings.themeMode) }
    DisposableEffect(settings) {
        val observer = settings.observeTheme { mode = settings.themeMode }
        onDispose { observer.close() }
    }
    SettingsScaffold(stringResource(R.string.appearance), onBack) {
        item { SettingsSection(stringResource(R.string.settings_theme)) {
            Column(Modifier.selectableGroup()) {
                ThemeMode.entries.forEach { value -> SettingsRadio(themeLabel(value), mode == value) { settings.themeMode = value; mode = value } }
            }
        } }
    }
}

@Composable
fun LanguageScreen(onBack: () -> Unit) {
    val change = LocalLanguageChange.current
    val language = LocalAppLanguage.current
    SettingsScaffold(stringResource(R.string.ui_language), onBack) {
        item { SettingsSection(stringResource(R.string.settings_language_help)) {
            Column(Modifier.selectableGroup()) {
                listOf("en" to R.string.language_english, "hi" to R.string.language_hindi).forEach { (tag, label) ->
                    SettingsRadio(stringResource(label), language == tag) { change(tag) }
                }
            }
        } }
    }
}

@Composable
fun PhoneCallsScreen(settings: AppSettings, onBack: () -> Unit, onSetup: () -> Unit) {
    val context = LocalContext.current
    var permission by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        permission = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permission = granted
        if (granted) com.callscribe.app.data.CallerResolution.enqueue(context)
        message = if (granted) R.string.caller_matching_enabled else R.string.caller_matching_off
    }
    SettingsScaffold(stringResource(R.string.calls_phone), onBack) {
        item { BuiltInRecorderCard(settings, inSettings = true) }
        item { SettingsSection(stringResource(R.string.caller_matching)) {
            Text(stringResource(R.string.caller_permission_help), style = MaterialTheme.typography.bodyMedium)
            SettingsRow(stringResource(R.string.caller_matching), stringResource(if (permission) R.string.caller_matching_enabled else R.string.caller_matching_off), AppIcons.Contacts) {
                if (permission) openSetupSettings(context, appInfoIntent(context)) else launcher.launch(Manifest.permission.READ_CALL_LOG)
            }
            message?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        } }
        item { SettingsSection(stringResource(R.string.recording)) {
            SettingsAction(stringResource(R.string.open_setup), AppIcons.CheckCircle, onSetup)
            Text(stringResource(R.string.call_auto_help), style = MaterialTheme.typography.bodyMedium)
        } }
        item { SettingsSection(stringResource(R.string.background_recording)) { BatteryGuidance() } }
    }
}

@Composable
internal fun RecordingAppsSettings(settings: AppSettings) {
    var apps by remember { mutableStateOf(settings.selectedApps) }
    SettingsSection(stringResource(R.string.settings_apps)) {
        Text(stringResource(R.string.auto_apps), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        CallApp.entries.forEach { app -> SettingsToggle(callAppLabel(app), null, app in apps) { enabled ->
            apps = if (enabled) apps + app else apps - app
            settings.selectedApps = apps
        } }
    }
}

@Composable
fun PrivacyScreen(settings: AppSettings, onBack: () -> Unit) {
    var retention by rememberSaveable { mutableStateOf(settings.retentionDays.toString()) }
    SettingsScaffold(stringResource(R.string.settings_privacy), onBack) {
        item { SettingsSection(stringResource(R.string.about_local)) {
            Text(stringResource(R.string.privacy_storage_help), style = MaterialTheme.typography.bodyMedium)
        } }
        item { SettingsSection(stringResource(R.string.retention_days)) {
            OutlinedTextField(retention, { value ->
                if (value.isEmpty() || value.toIntOrNull() in 0..3650) {
                    retention = value
                    value.toIntOrNull()?.let { settings.retentionDays = it }
                }
            }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.retention_days)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), supportingText = { Text(stringResource(R.string.retention_help)) })
        } }
    }
}

@Composable
fun SummarySettingsScreen(settings: AppSettings, onBack: () -> Unit) {
    SettingsScaffold(stringResource(R.string.settings_summary_sync), onBack) {
        item { SettingsSection(stringResource(R.string.desktop_connection)) { DesktopPairingCard(settings) } }
    }
}

@Composable
fun NotificationsScreen(settings: AppSettings, onBack: () -> Unit) {
    val context = LocalContext.current
    val navigation = LocalActivity.current ?: context
    var revision by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { AppNotifications.channels(context); revision++ }
    val recording = remember(revision) { AppNotifications.allowed(context, AppNotifications.RECORDING) }
    var saved by remember { mutableStateOf(settings.savedNotifications) }
    var updates by remember { mutableStateOf(settings.updateNotifications) }
    var news by remember { mutableStateOf(settings.newsNotifications) }
    fun cancel(channel: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.notification.channelId == channel }.forEach { manager.cancel(it.tag, it.id) }
    }
    SettingsScaffold(stringResource(R.string.settings_notifications), onBack) {
        item { SettingsSection(stringResource(R.string.settings_notification_categories)) {
            // Android owns this required foreground-service channel. Its actual switch lives in system Settings.
            SettingsToggle(stringResource(R.string.channel_recording), stringResource(R.string.settings_recording_notification_help), recording) {
                openSetupSettings(navigation, Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, AppNotifications.RECORDING),
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }
            SettingsToggle(stringResource(R.string.channel_saved), null, saved) {
                saved = it; settings.savedNotifications = it
                if (!it) cancel(AppNotifications.SAVED)
            }
            SettingsToggle(stringResource(R.string.updates_title), null, updates) {
                updates = it; settings.updateNotifications = it
                if (!it) cancel(AppNotifications.UPDATES)
            }
            SettingsToggle(stringResource(R.string.news_title), stringResource(R.string.news_privacy), news) {
                news = it; settings.newsNotifications = it
                if (!it) cancel(AppNotifications.NEWS)
            }
        } }
        item { SettingsSection(stringResource(R.string.settings_android_notifications)) {
            Text(stringResource(R.string.settings_notification_permission_help), style = MaterialTheme.typography.bodyMedium)
            SettingsAction(stringResource(R.string.open_app_settings), AppIcons.Notifications) {
                openSetupSettings(navigation, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }
        } }
    }
}
