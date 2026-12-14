package com.callscribe.app.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.callscribe.app.R
import com.callscribe.app.core.AutoSummaryMode
import com.callscribe.app.core.ContactRule
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.RuleContacts
import com.callscribe.app.data.SummaryEngine
import com.callscribe.app.summary.CloudConfig
import com.callscribe.app.summary.CloudSummarizer
import com.callscribe.app.summary.MODELS_AVAILABLE
import com.callscribe.app.summary.Preset
import com.callscribe.app.ui.theme.MotionOutlinedButton as OutlinedButton
import com.callscribe.app.ui.theme.MotionTextButton as TextButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun SummaryEngine.label() = when (this) {
    SummaryEngine.OFFLINE -> R.string.sum_offline
    SummaryEngine.CLOUD -> R.string.sum_cloud
    SummaryEngine.DESKTOP -> R.string.sum_desktop
}

@Composable
fun SummarySettingsScreen(settings: AppSettings, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var engine by remember { mutableStateOf(settings.summaryEngine) }
    var charging by remember { mutableStateOf(settings.summaryCharging) }
    var wifi by remember { mutableStateOf(settings.summaryWifi) }
    var rules by remember { mutableStateOf(settings.autoSummary) }
    var manual by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    fun add(entry: ContactRule) {
        if (rules.selected.any { it.number == entry.number && it.name == entry.name }) {
            message = R.string.rules_duplicate
        } else {
            rules = rules.copy(selected = rules.selected + entry)
            settings.autoSummary = rules
            message = null
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) scope.launch {
            try {
                val entry = result.data?.data?.let { withContext(Dispatchers.IO) { RuleContacts.chosen(context, it) } }
                if (entry == null) message = R.string.contact_unusable else add(entry)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { message = R.string.contact_add_failed }
        }
    }
    if (manual) ManualRuleDialog({ manual = false }) { add(it); manual = false }
    val showList = rules.mode == AutoSummaryMode.ONLY || rules.mode == AutoSummaryMode.EXCEPT
    SettingsScaffold(stringResource(R.string.settings_summary_sync), onBack) {
        item { SettingsSection(stringResource(R.string.sum_engine)) {
            Column(Modifier.selectableGroup()) {
                SummaryEngine.entries.forEach { option -> SettingsRadio(stringResource(option.label()), option == engine) {
                    settings.summaryEngine = option
                    engine = option
                } }
            }
        } }
        if (engine != SummaryEngine.DESKTOP) item { SettingsSection(stringResource(R.string.sum_models)) {
            listOf(R.string.sum_speech, R.string.sum_model).forEach { label ->
                Text(stringResource(label))
                if (!MODELS_AVAILABLE) {
                    Text(stringResource(R.string.sum_coming))
                    FlowRow {
                        OutlinedButton(onClick = {}, enabled = false) { Text(stringResource(R.string.sum_download)) }
                        TextButton(onClick = {}, enabled = false) { Text(stringResource(R.string.call_delete)) }
                    }
                }
            }
        } }
        if (engine == SummaryEngine.CLOUD) item { CloudSettings(settings) }
        item { SettingsSection(stringResource(R.string.sum_auto)) {
            Column(Modifier.selectableGroup()) {
                AutoSummaryMode.entries.forEach { mode -> SettingsRadio(stringResource(when (mode) {
                    AutoSummaryMode.OFF -> R.string.sum_off
                    AutoSummaryMode.ALL -> R.string.sum_all
                    AutoSummaryMode.ONLY -> R.string.sum_only
                    AutoSummaryMode.EXCEPT -> R.string.sum_except
                }), rules.mode == mode) {
                    rules = rules.copy(mode = mode)
                    settings.autoSummary = rules
                } }
            }
            SettingsToggle(stringResource(R.string.sum_charging), null, charging) { charging = it; settings.summaryCharging = it }
            if (engine == SummaryEngine.CLOUD) SettingsToggle(stringResource(R.string.sum_wifi), null, wifi) {
                wifi = it; settings.summaryWifi = it
            }
            if (showList) {
                OutlinedButton(onClick = {
                    try { picker.launch(RuleContacts.pickerIntent()) }
                    catch (_: RuntimeException) { message = R.string.contact_picker_failed }
                }) { Text(stringResource(R.string.pick_contact)) }
                TextButton(onClick = { manual = true }) { Text(stringResource(R.string.rules_enter_number)) }
                message?.let { Text(stringResource(it)) }
            }
        } }
        if (showList) items(rules.selected, key = { it.id }) { entry -> SettingsSection {
            entry.name?.let { Text(it) }
            entry.number?.let { Text(it) }
            TextButton(onClick = {
                rules = rules.copy(selected = rules.selected - entry)
                settings.autoSummary = rules
            }) { Text(stringResource(R.string.remove)) }
        } }
        item { SettingsSection(stringResource(R.string.desktop_connection)) { DesktopPairingCard(settings) } }
    }
}

@Composable
private fun CloudSettings(settings: AppSettings) {
    var config by remember { mutableStateOf(settings.cloud) }
    var result by remember(config) { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun save(value: CloudConfig) { config = value; settings.cloud = value }
    SettingsSection(stringResource(R.string.sum_cloud)) {
        Column(Modifier.selectableGroup()) {
            Preset.entries.forEach { option -> SettingsRadio(stringResource(when (option) {
                Preset.GROQ -> R.string.sum_groq
                Preset.GO -> R.string.sum_go
                Preset.CUSTOM -> R.string.sum_custom
            }), config.preset == option) { if (option != config.preset) save(CloudConfig(option)) } }
        }
        if (config.preset == Preset.GO) Text(stringResource(R.string.sum_go_help))
        OutlinedTextField(config.base, { save(config.copy(base = it.trim(), key = "")) }, Modifier.fillMaxWidth(),
            singleLine = true, label = { Text(stringResource(R.string.sum_url)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        OutlinedTextField(config.model, { save(config.copy(model = it.trim())) }, Modifier.fillMaxWidth(),
            singleLine = true, label = { Text(stringResource(R.string.sum_name)) })
        OutlinedTextField(config.key, { save(config.copy(key = it.trim())) }, Modifier.fillMaxWidth(),
            singleLine = true, label = { Text(stringResource(R.string.sum_key)) }, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        Text(config.host?.let { stringResource(R.string.sum_consent, it) } ?: stringResource(R.string.sum_https))
        OutlinedButton(enabled = config.ready && !busy, onClick = {
            val tested = config
            busy = true
            scope.launch {
                try {
                    CloudSummarizer(tested).test()
                    if (config == tested) result = R.string.sum_ok
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { if (config == tested) result = R.string.sum_error }
                finally { busy = false }
            }
        }) { Text(stringResource(R.string.sum_test)) }
        result?.let { Text(stringResource(it)) }
    }
}
