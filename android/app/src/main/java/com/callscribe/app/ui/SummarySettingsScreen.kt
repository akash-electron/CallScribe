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
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.callscribe.app.summary.ModelStore
import com.callscribe.app.summary.ModelDownloadWorker
import com.callscribe.app.summary.SpeechModel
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
        item { SpeechSettings(settings) }
        if (engine == SummaryEngine.OFFLINE) item { SettingsSection(stringResource(R.string.sum_model)) {
            Text(stringResource(R.string.sum_coming))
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
private fun SpeechSettings(settings: AppSettings) {
    val context = LocalContext.current
    var model by remember { mutableStateOf(settings.speechModel) }
    var language by remember { mutableStateOf(settings.speechLanguage) }
    var wifi by remember { mutableStateOf(settings.modelWifi) }
    SettingsSection(stringResource(R.string.sum_speech)) {
        Column(Modifier.selectableGroup()) {
            SpeechModel.entries.forEach { option ->
                SettingsRadio(stringResource(if (option == SpeechModel.BASE) R.string.speech_base else R.string.speech_small),
                    option == model) { model = option; settings.speechModel = option }
            }
        }
        SettingsToggle(stringResource(R.string.speech_wifi), null, wifi) { wifi = it; settings.modelWifi = it }
        key(model) {
            val store = remember { ModelStore(context, model) }
            val manager = remember { WorkManager.getInstance(context) }
            val work by remember { manager.getWorkInfosForUniqueWorkFlow(ModelDownloadWorker.name(model)) }
                .collectAsState(initial = emptyList())
            val active = work.firstOrNull { !it.state.isFinished }
            val failure = work.firstOrNull { it.state == WorkInfo.State.FAILED }
            var installed by remember(work) { mutableStateOf(store.installed) }
            var deleteFailed by remember { mutableStateOf(false) }
            when {
                active != null -> {
                    val percent = active.progress.getInt("percent", (store.offset * 100 / model.bytes).toInt())
                    Text(stringResource(R.string.speech_downloading, percent))
                    if (active.state == WorkInfo.State.ENQUEUED) Text(stringResource(if (wifi) R.string.speech_wait_wifi else R.string.sum_queued))
                    TextButton(onClick = { manager.cancelWorkById(active.id) }) { Text(stringResource(R.string.call_cancel)) }
                }
                installed -> {
                    Text(stringResource(R.string.speech_installed, model.bytes / 1_000_000.0))
                    if (deleteFailed) Text(stringResource(R.string.speech_delete_failed))
                    TextButton(onClick = {
                        runCatching { store.delete() }.onSuccess { installed = false }.onFailure { deleteFailed = true }
                    }) { Text(stringResource(R.string.call_delete)) }
                }
                else -> {
                    Text(stringResource(if (failure?.outputData?.getBoolean("space", false) == true) R.string.speech_space else R.string.speech_absent))
                    OutlinedButton(onClick = { ModelDownloadWorker.enqueue(context, model) }) {
                        Text(stringResource(if (failure != null) R.string.sum_retry else R.string.sum_download))
                    }
                }
            }
        }
        Text(stringResource(R.string.speech_language))
        Column(Modifier.selectableGroup()) {
            listOf("auto" to R.string.speech_auto, "hi" to R.string.language_hindi, "en" to R.string.language_english).forEach { (code, label) ->
                SettingsRadio(stringResource(label), language == code) { language = code; settings.speechLanguage = code }
            }
        }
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
