package com.callscribe.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.callscribe.app.BuildConfig
import com.callscribe.app.R
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.ContactRule
import com.callscribe.app.core.PhoneNumbers
import com.callscribe.app.core.RecordingRules
import com.callscribe.app.core.RuleDecision
import com.callscribe.app.core.RuleMode
import com.callscribe.app.data.AppSettings
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppSpacing
import java.util.UUID

internal data class SettingsUiState(
    val speaker: Boolean = false, val apps: Set<CallApp> = CallApp.defaults,
    val rules: RecordingRules = RecordingRules(), val contactName: String = "", val contactNumber: String = "",
    val retention: String = "0", val callerPermission: Boolean = false,
    val message: Int? = null, val messageError: Boolean = false, val darkTheme: Boolean = true
)

@Composable
fun SettingsScreen(settings: AppSettings, onBack: () -> Unit, onOpenAudioTest: () -> Unit,
                   onShizukuSetup: () -> Unit, onSetup: () -> Unit, onTab: (AppTab) -> Unit = {}, onDetectionLog: () -> Unit = {}, onSelfAdbSetup: () -> Unit = {}) {
    val context = LocalContext.current
    val navigationContext = LocalActivity.current ?: context
    fun allowed(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    var state by remember(settings) { mutableStateOf(SettingsUiState(settings.autoSpeaker, settings.selectedApps, settings.rules,
        retention = settings.retentionDays.toString(), callerPermission = allowed(Manifest.permission.READ_CALL_LOG), darkTheme = settings.darkTheme)) }
    fun update(next: SettingsUiState) {
        if (next.speaker != state.speaker) settings.autoSpeaker = next.speaker
        if (next.apps != state.apps) settings.selectedApps = next.apps
        if (next.rules != state.rules) settings.rules = next.rules
        if (next.retention != state.retention) next.retention.toIntOrNull()?.let { settings.retentionDays = it }
        if (next.darkTheme != state.darkTheme) settings.darkTheme = next.darkTheme
        state = next
    }
    fun message(value: Int, error: Boolean = false) { state = state.copy(message = value, messageError = error) }
    val contacts = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0).orEmpty()
                    val number = PhoneNumbers.normalize(cursor.getString(1).orEmpty())
                    if (name.isNotBlank() || number != null) {
                        update(state.copy(rules = state.rules.copy(entries = state.rules.entries + ContactRule(UUID.randomUUID().toString(), name.takeIf(String::isNotBlank), number))))
                        message(if (number != null) R.string.contact_added else R.string.contact_name_added)
                    } else message(R.string.contact_unusable, true)
                }
            } ?: message(R.string.contact_add_failed, true)
        }.onFailure { message(R.string.contact_add_failed, true) }
    }
    fun pickContact() {
        runCatching { contacts.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)) }
            .onFailure { message(R.string.contact_picker_failed, true) }
    }
    val contactPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pickContact() else message(R.string.contacts_denied, true)
    }
    val phonePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants[Manifest.permission.READ_PHONE_STATE] == true || allowed(Manifest.permission.READ_PHONE_STATE)) {
            val caller = grants[Manifest.permission.READ_CALL_LOG] == true || allowed(Manifest.permission.READ_CALL_LOG)
            update(state.copy(apps = state.apps + CallApp.PHONE, callerPermission = caller))
            message(if (caller) R.string.caller_matching_enabled else R.string.caller_matching_off)
        } else message(R.string.phone_permission_needed, true)
    }
    fun requestPhone() { phonePermission.launch(arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG)) }
    SettingsPage(
        state = state, onChange = ::update, onBack = onBack, onTest = onOpenAudioTest, onSetup = onSetup,
        onAppChange = { app, checked ->
            if (app == CallApp.PHONE && checked && (!allowed(Manifest.permission.READ_PHONE_STATE) || !allowed(Manifest.permission.READ_CALL_LOG))) requestPhone()
            else update(state.copy(apps = if (checked) state.apps + app else state.apps - app))
        },
        onPhonePermission = ::requestPhone,
        onPickContact = { if (allowed(Manifest.permission.READ_CONTACTS)) pickContact() else contactPermission.launch(Manifest.permission.READ_CONTACTS) },
        onAddRule = {
            val normalized = PhoneNumbers.normalize(state.contactNumber)
            when {
                state.contactName.isBlank() && state.contactNumber.isBlank() -> message(R.string.rule_empty, true)
                state.contactNumber.isNotBlank() && normalized == null -> message(R.string.rule_invalid_number, true)
                else -> {
                    update(state.copy(rules = state.rules.copy(entries = state.rules.entries + ContactRule(UUID.randomUUID().toString(),
                        state.contactName.trim().takeIf(String::isNotBlank), normalized)), contactName = "", contactNumber = ""))
                    message(R.string.rule_added)
                }
            }
        },
        onDetection = { openCallDetectionSettings(navigationContext) }, onDiagnostics = { copyDiagnostics(context) },
        pairing = { DesktopPairingCard(settings) }, shizuku = { ShizukuSettingsCard(settings, onShizukuSetup) },
        background = { BatteryGuidance() }, onTab = onTab, onDetectionLog = onDetectionLog, onSelfAdbSetup = onSelfAdbSetup
    )
}

@Composable
internal fun SettingsPage(
    state: SettingsUiState, onChange: (SettingsUiState) -> Unit = {}, onBack: () -> Unit = {}, onTest: () -> Unit = {},
    onSetup: () -> Unit = {}, onAppChange: (CallApp, Boolean) -> Unit = { _, _ -> }, onPhonePermission: () -> Unit = {},
    onPickContact: () -> Unit = {}, onAddRule: () -> Unit = {}, onDetection: () -> Unit = {}, onDiagnostics: () -> Unit = {},
    pairing: @Composable () -> Unit = {}, shizuku: @Composable () -> Unit = {}, background: @Composable () -> Unit = {},
    onTab: (AppTab) -> Unit = {}, onDetectionLog: () -> Unit = {}, onSelfAdbSetup: () -> Unit = {}
) {
    val context = LocalContext.current
    var licences by rememberSaveable { mutableStateOf(false) }
    var showBackground by rememberSaveable { mutableStateOf(false) }
    val licenceText = remember(context) { listOf("NOTICE.txt", "Apache-2.0.txt", "CC0-1.0.txt").joinToString("\n\n") { name ->
        context.assets.open("licenses/$name").bufferedReader().use { it.readText() }
    } }
    if (licences) AlertDialog(onDismissRequest = { licences = false },
        title = { Text(stringResource(R.string.licences)) }, text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text(stringResource(R.string.licences_body)); Text(licenceText)
            }
        },
        confirmButton = { TextButton(onClick = { licences = false }, Modifier.heightIn(min = AppSpacing.touchTarget)) { Text(stringResource(R.string.close)) } })
    Scaffold(topBar = { AppBar(actions = { SetupOverflowMenu() }) }, bottomBar = { AppBottomBar(AppTab.SETTINGS, onTab) }) { padding ->
        AppList(padding) {
            item { Text(stringResource(R.string.settings), style = MaterialTheme.typography.headlineSmall) }
            item { AppCard { SettingsAction(stringResource(R.string.diagnostics_title), AppIcons.Info, onDetectionLog) } }
            item { AppCard {
                SettingsAction(stringResource(R.string.better_call_audio), AppIcons.GraphicEq, onSelfAdbSetup)
                Text(stringResource(R.string.adb_recommended), style = MaterialTheme.typography.bodySmall)
            } }
            item {
                SettingsGroup(stringResource(R.string.recording), AppIcons.Mic) {
                    SettingsToggle(stringResource(R.string.auto_speaker), stringResource(R.string.auto_speaker_help), state.speaker) {
                        onChange(state.copy(speaker = it))
                    }
                    shizuku()
                    SettingsAction(stringResource(R.string.test_audio), AppIcons.GraphicEq, onTest)
                    SettingsAction(stringResource(R.string.open_setup), AppIcons.CheckCircle, onSetup)
                     SettingsAction(stringResource(R.string.open_accessibility), AppIcons.Accessibility, onDetection)
                     SettingsAction(stringResource(R.string.call_notification_access), AppIcons.Notifications) {
                         openSetupSettings(context,
                             Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                     }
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
                }
            }
            item {
                SettingsGroup(stringResource(R.string.settings_contacts), AppIcons.Contacts) {
                    RuleMode.entries.forEach { mode ->
                        SettingsRadio(stringResource(when (mode) {
                            RuleMode.EVERYONE -> R.string.rule_everyone
                            RuleMode.BLOCKLIST -> R.string.rule_blocklist
                            RuleMode.ALLOWLIST -> R.string.rule_allowlist
                            RuleMode.ASK -> R.string.rule_ask
                        }), state.rules.mode == mode) { onChange(state.copy(rules = state.rules.copy(mode = mode))) }
                    }
                    SettingsToggle(stringResource(R.string.unknown_callers), null, state.rules.recordUnknown) { onChange(state.copy(rules = state.rules.copy(recordUnknown = it))) }
                    if (state.rules.mode == RuleMode.ASK) {
                        OutlinedTextField(state.rules.askSeconds.toString(), { value -> value.toIntOrNull()?.let {
                            onChange(state.copy(rules = state.rules.copy(askSeconds = it.coerceIn(1, 120))))
                        } }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.consent_timeout)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                        Text(stringResource(R.string.consent_default), style = MaterialTheme.typography.titleSmall)
                        listOf(RuleDecision.SKIP to R.string.skip_call, RuleDecision.RECORD to R.string.record_call).forEach { (decision, title) ->
                            SettingsRadio(stringResource(title), state.rules.askDefault == decision) { onChange(state.copy(rules = state.rules.copy(askDefault = decision))) }
                        }
                    }
                    if (state.rules.mode == RuleMode.ALLOWLIST || state.rules.mode == RuleMode.BLOCKLIST) {
                        state.rules.entries.forEach { entry ->
                            Column(Modifier.fillMaxWidth()) {
                                Text(entry.name ?: stringResource(R.string.contact_number_only), style = MaterialTheme.typography.titleSmall)
                                Text(entry.number ?: stringResource(R.string.contact_name_match), style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = { onChange(state.copy(rules = state.rules.copy(entries = state.rules.entries - entry))) },
                                    modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) { Text(stringResource(R.string.remove)) }
                            }
                        }
                        OutlinedTextField(state.contactName, { onChange(state.copy(contactName = it)) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.contact_name)) }, singleLine = true)
                        OutlinedTextField(state.contactNumber, { onChange(state.copy(contactNumber = it)) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.contact_number)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true)
                        SettingsAction(stringResource(R.string.add_rule), AppIcons.Check, onAddRule)
                        SettingsAction(stringResource(R.string.pick_contact), AppIcons.Contacts, onPickContact)
                        Text(stringResource(R.string.contact_rules_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                SettingsGroup(stringResource(R.string.settings_about), AppIcons.Info) {
                    SettingsToggle(stringResource(R.string.dark_theme), null, state.darkTheme) { onChange(state.copy(darkTheme = it)) }
                    LanguagePicker()
                    Text(stringResource(R.string.app_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SettingsAction(stringResource(R.string.licences), AppIcons.Notes) { licences = true }
                    SettingsAction(stringResource(R.string.copy_diagnostics), AppIcons.Info, onDiagnostics)
                }
            }
        }
    }
}

@Composable
internal fun SettingsAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget).clickable(role = Role.Button, onClick = onClick).padding(vertical = AppSpacing.small),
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
    GroupCard(Modifier.animateContentSize()) {
        Row(Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget).clickable(role = Role.Button, onClick = { expanded = !expanded })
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
private fun SettingsRadio(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget).selectable(selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
        RadioButton(selected, onClick = null)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    }
}
