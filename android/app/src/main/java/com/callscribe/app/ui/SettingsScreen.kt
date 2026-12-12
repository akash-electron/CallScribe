package com.callscribe.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import com.callscribe.app.ui.theme.MotionTextButton as TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.content.ContextCompat
import com.callscribe.app.R
import com.callscribe.app.core.CallApp
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.ThemeMode
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.tapScale

internal data class SettingsUiState(
    val apps: Set<CallApp> = CallApp.defaults,
    val retention: String = "0", val callerPermission: Boolean = false,
    val message: Int? = null, val messageError: Boolean = false, val themeMode: ThemeMode = ThemeMode.SYSTEM
)

@Composable
fun SettingsScreen(settings: AppSettings, onBack: () -> Unit,
                   onSetup: () -> Unit, onWhatsAppRecording: () -> Unit, onTab: (AppTab) -> Unit = {}, onDetectionLog: () -> Unit = {},
                     onRules: () -> Unit = {}, onAbout: () -> Unit = {}) {
    val context = LocalContext.current
    fun allowed(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    var state by remember(settings) { mutableStateOf(SettingsUiState(settings.selectedApps,
        retention = settings.retentionDays.toString(), callerPermission = allowed(Manifest.permission.READ_CALL_LOG), themeMode = settings.themeMode)) }
    fun update(next: SettingsUiState) {
        if (next.apps != state.apps) settings.selectedApps = next.apps
        if (next.retention != state.retention) next.retention.toIntOrNull()?.let { settings.retentionDays = it }
        if (next.themeMode != state.themeMode) settings.themeMode = next.themeMode
        state = next
    }
    fun message(value: Int, error: Boolean = false) { state = state.copy(message = value, messageError = error) }
    val phonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        update(state.copy(callerPermission = granted))
        if (granted) com.callscribe.app.data.CallerResolution.enqueue(context)
        message(if (granted) R.string.caller_matching_enabled else R.string.caller_matching_off)
    }
    fun requestPhone() { phonePermission.launch(Manifest.permission.READ_CALL_LOG) }
    SettingsPage(
        state = state, onChange = ::update, onBack = onBack, onSetup = onSetup,
        onAppChange = { app, checked ->
            update(state.copy(apps = if (checked) state.apps + app else state.apps - app))
        },
        onPhonePermission = ::requestPhone,
        pairing = { DesktopPairingCard(settings) },
        background = { BatteryGuidance() }, builtInRecorder = { BuiltInRecorderCard(settings) },
        updates = { UpdateSettingsCard(settings) },
        news = { NewsSettings(settings) },
        onTab = onTab, onDetectionLog = onDetectionLog, onWhatsAppRecording = onWhatsAppRecording, onRules = onRules, onAbout = onAbout
    )
}

@Composable
internal fun SettingsPage(
    state: SettingsUiState, onChange: (SettingsUiState) -> Unit = {}, onBack: () -> Unit = {},
    onSetup: () -> Unit = {}, onAppChange: (CallApp, Boolean) -> Unit = { _, _ -> }, onPhonePermission: () -> Unit = {},
    pairing: @Composable () -> Unit = {}, background: @Composable () -> Unit = {}, builtInRecorder: @Composable () -> Unit = {},
    updates: @Composable () -> Unit = {}, news: @Composable () -> Unit = {},
    onTab: (AppTab) -> Unit = {}, onDetectionLog: () -> Unit = {}, onWhatsAppRecording: () -> Unit = {},
    onRules: () -> Unit = {}, onAbout: () -> Unit = {}
) {
    var showBackground by rememberSaveable { mutableStateOf(false) }
    Scaffold(topBar = { AppBar(actions = { SetupOverflowMenu() }) }, bottomBar = { AppBottomBar(AppTab.SETTINGS, onTab) }) { padding ->
        AppList(padding) {
             item { Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineSmall) }
             item {
                 AppCard {
                     SectionTitle(stringResource(R.string.appearance))
                     Column(Modifier.selectableGroup()) {
                         ThemeMode.entries.forEach { mode ->
                             SettingsRadio(stringResource(when (mode) {
                                 ThemeMode.SYSTEM -> R.string.theme_system
                                 ThemeMode.LIGHT -> R.string.theme_light
                                 ThemeMode.DARK -> R.string.theme_dark
                             }), state.themeMode == mode) { onChange(state.copy(themeMode = mode)) }
                         }
                     }
                 }
             }
             item { AppCard { SettingsAction(stringResource(R.string.recording_rules), AppIcons.Contacts, onRules) } }
             item { AppCard { SettingsAction(stringResource(R.string.settings_about), AppIcons.Info, onAbout) } }
            item { builtInRecorder() }
            item { updates() }
            item { news() }
            item { AppCard { SettingsAction(stringResource(R.string.diagnostics_title), AppIcons.Info, onDetectionLog) } }
            item { AppCard {
                SettingsAction(stringResource(R.string.whatsapp_recording_advanced), AppIcons.Accessibility, onWhatsAppRecording)
                Text(stringResource(R.string.whatsapp_recording_optional), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
            item {
                SettingsGroup(stringResource(R.string.recording), AppIcons.Mic) {
                    SettingsAction(stringResource(R.string.open_setup), AppIcons.CheckCircle, onSetup)
                    TextButton(onClick = { showBackground = !showBackground }, modifier = Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget)) {
                        Text(stringResource(if (showBackground) R.string.hide_background_help else R.string.background_recording))
                    }
                    if (showBackground) background()
                    Text(stringResource(R.string.call_auto_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                SettingsGroup(stringResource(R.string.settings_apps), AppIcons.Call) {
                    Text(stringResource(R.string.auto_apps), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    CallApp.entries.forEach { app ->
                        Row(Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget).toggleable(value = app in state.apps, role = Role.Checkbox,
                            onValueChange = { onAppChange(app, it) }), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                            IconTile(callAppIcon(app.name))
                            Text(callAppLabel(app), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Checkbox(app in state.apps, onCheckedChange = null)
                        }
                    }
                    if (CallApp.PHONE in state.apps && !state.callerPermission) {
                        Text(stringResource(R.string.caller_permission_help), style = MaterialTheme.typography.bodySmall)
                        SettingsAction(stringResource(R.string.caller_matching), AppIcons.Contacts, onPhonePermission)
                    }
                    state.message?.let { Text(stringResource(it), color = if (state.messageError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                }
            }
            item { SettingsGroup(stringResource(R.string.settings_summary_sync), AppIcons.Desktop) { pairing() } }
            item {
                SettingsGroup(stringResource(R.string.settings_privacy), AppIcons.Shield) {
                    Text(stringResource(R.string.privacy_storage_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(state.retention, { value ->
                        if (value.isEmpty() || value.toIntOrNull() in 0..3650) onChange(state.copy(retention = value))
                    }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.retention_days)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), supportingText = { Text(stringResource(R.string.retention_help)) })
                }
            }
            item {
                SettingsGroup(stringResource(R.string.ui_language), AppIcons.Info) {
                    LanguagePicker()
                }
            }
        }
    }
}

@Composable
internal fun SettingsAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget).tapScale().clickable(role = Role.Button, onClick = onClick).padding(vertical = AppSpacing.small),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpacing.rowGap)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Icon(AppIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        GroupDivider()
    }
}

@Composable
private fun SettingsGroup(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val state = stringResource(if (expanded) R.string.expanded else R.string.collapsed)
    GroupCard {
        Row(Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget).tapScale().clickable(role = Role.Button, onClick = { expanded = !expanded })
            .semantics { stateDescription = state }.padding(horizontal = AppSpacing.rowInset, vertical = AppSpacing.rowGap),
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.rowGap), verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon)
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Icon(AppIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (expanded) {
            GroupDivider()
            Column(Modifier.padding(AppSpacing.medium), verticalArrangement = Arrangement.spacedBy(AppSpacing.medium)) { content() }
        }
    }
}

@Composable
internal fun SettingsToggle(title: String, description: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget).toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
internal fun SettingsRadio(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget).tapScale().selectable(selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
        RadioButton(selected, onClick = null)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    }
}
