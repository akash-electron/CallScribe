package com.callscribe.app.ui

import com.callscribe.app.ui.theme.MotionOutlinedButton as OutlinedButton
import com.callscribe.app.ui.theme.MotionTextButton as TextButton

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.callscribe.app.R
import com.callscribe.app.core.ContactRule
import com.callscribe.app.core.PhoneNumbers
import com.callscribe.app.core.RecordingRules
import com.callscribe.app.core.RuleMode
import com.callscribe.app.core.SummaryOverride
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.RuleContacts
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.listItemFadeIn
import com.callscribe.app.ui.theme.tapScale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private enum class RuleList { NEVER, ALWAYS }

@Composable
fun RecordingRulesScreen(settings: AppSettings, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rules by remember(settings) { mutableStateOf(settings.rules) }
    var pendingPicker by rememberSaveable { mutableStateOf<RuleList?>(null) }
    var manual by rememberSaveable { mutableStateOf<RuleList?>(null) }
    var browse by rememberSaveable { mutableStateOf<RuleList?>(null) }
    var canBrowse by remember { mutableStateOf(RuleContacts.canBrowse(context)) }
    var message by rememberSaveable { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    DisposableEffect(settings) {
        val observer = settings.observeRules { rules = settings.rules }
        onDispose { observer.close() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canBrowse = RuleContacts.canBrowse(context) }
    fun update(value: RecordingRules) { settings.rules = value; rules = settings.rules }
    fun add(list: RuleList, entry: ContactRule) {
        val current = settings.rules
        val entries = if (list == RuleList.NEVER) current.excludedContacts else current.selectedContacts
        if (entries.any { it.name == entry.name && it.number == entry.number }) {
            message = R.string.rules_duplicate
            return
        }
        update(if (list == RuleList.NEVER) current.copy(neverRecord = entries + entry) else current.copy(alwaysRecord = entries + entry))
        message = R.string.rule_added
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val list = pendingPicker
        pendingPicker = null
        if (result.resultCode == Activity.RESULT_OK && list != null) {
            val uri = result.data?.data
            if (uri == null) message = R.string.contact_add_failed else scope.launch {
                busy = true
                try {
                    val entry = withContext(Dispatchers.IO) { RuleContacts.chosen(context, uri) }
                    if (entry == null) message = R.string.contact_unusable else add(list, entry)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { message = R.string.contact_add_failed }
                finally { busy = false }
            }
        }
    }
    manual?.let { list -> ManualRuleDialog(onDismiss = { manual = null }, onAdd = { add(list, it); manual = null }) }
    browse?.let { list -> RuleContactsDialog(onDismiss = { browse = null }, onChoose = { add(list, it); browse = null }) }
    SettingsScaffold(stringResource(R.string.recording_rules), onBack) {
            item { RecordingAppsSettings(settings) }
            item { Text(stringResource(R.string.rules_help), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
            item { SettingsSection {
                SectionTitle(stringResource(R.string.rules_mode))
                Column(Modifier.selectableGroup()) {
                    SettingsRadio(stringResource(R.string.rules_all), rules.mode == RuleMode.EVERYONE) {
                        update(rules.copy(mode = RuleMode.EVERYONE, recordUnknown = true)); message = null
                    }
                    SettingsRadio(stringResource(R.string.rules_selected), rules.mode == RuleMode.ALLOWLIST) {
                        update(rules.copy(mode = RuleMode.ALLOWLIST)); message = null
                    }
                }
                if (rules.mode == RuleMode.ASK) Text(stringResource(R.string.rules_legacy_consent), style = MaterialTheme.typography.bodySmall)
            } }
            message?.let { value -> item { Text(stringResource(value), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium) } }
            RuleList.entries.forEach { list ->
                val entries = if (list == RuleList.NEVER) rules.excludedContacts else rules.selectedContacts
                item { SettingsSection {
                    val listName = stringResource(if (list == RuleList.NEVER) R.string.rules_never else R.string.rules_always)
                    val pickLabel = stringResource(R.string.pick_contact) + " · " + listName
                    val manualLabel = stringResource(R.string.rules_enter_number) + " · " + listName
                    val browseLabel = stringResource(R.string.rules_browse_contacts) + " · " + listName
                    SectionTitle(listName,
                        if (list == RuleList.NEVER) AppIcons.Shield else AppIcons.CheckCircle)
                    Text(stringResource(if (list == RuleList.NEVER) R.string.rules_never_help else R.string.rules_always_help),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (entries.isEmpty()) Text(stringResource(R.string.rules_empty), style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                        OutlinedButton(onClick = {
                            pendingPicker = list
                            try { picker.launch(RuleContacts.pickerIntent()) }
                            catch (_: RuntimeException) { pendingPicker = null; message = R.string.contact_picker_failed }
                        }, enabled = !busy && pendingPicker == null, modifier = Modifier.heightIn(min = AppSpacing.touchTarget).semantics { contentDescription = pickLabel }) {
                            Text(stringResource(R.string.pick_contact))
                        }
                        TextButton(onClick = { manual = list }, Modifier.heightIn(min = AppSpacing.touchTarget).semantics { contentDescription = manualLabel }) { Text(stringResource(R.string.rules_enter_number)) }
                    }
                    if (canBrowse) TextButton(onClick = { browse = list }, Modifier.heightIn(min = AppSpacing.touchTarget).semantics { contentDescription = browseLabel }) {
                        Text(stringResource(R.string.rules_browse_contacts))
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                } }
                items(entries, key = { "${list.name}-${it.id}" }) { entry -> SettingsSection {
                    Column {
                        Text(entry.name ?: stringResource(R.string.contact_number_only), style = MaterialTheme.typography.titleMedium)
                        Text(entry.number ?: stringResource(R.string.contact_name_match), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.sum_override), style = MaterialTheme.typography.labelLarge)
                        Column(Modifier.selectableGroup()) {
                            SummaryOverride.entries.forEach { choice ->
                                SettingsRadio(stringResource(when (choice) {
                                    SummaryOverride.DEFAULT -> R.string.sum_default
                                    SummaryOverride.ALWAYS -> R.string.sum_always
                                    SummaryOverride.NEVER -> R.string.sum_never
                                }), choice == entry.autoSummary) {
                                    val changed = entries.map { if (it.id == entry.id) it.copy(autoSummary = choice) else it }
                                    update(if (list == RuleList.NEVER) rules.copy(neverRecord = changed) else rules.copy(alwaysRecord = changed))
                                }
                            }
                        }
                        val removeLabel = stringResource(R.string.rules_remove, entry.name ?: entry.number.orEmpty())
                        TextButton(onClick = {
                            update(if (list == RuleList.NEVER) rules.copy(neverRecord = entries - entry) else rules.copy(alwaysRecord = entries - entry))
                        }, Modifier.heightIn(min = AppSpacing.touchTarget).semantics { contentDescription = removeLabel }) { Text(stringResource(R.string.remove)) }
                    }
                } }
            }
            item { Text(stringResource(R.string.rules_local), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
            item { Spacer(Modifier.height(AppSpacing.medium)) }
    }
}

@Composable
internal fun ManualRuleDialog(onDismiss: () -> Unit, onAdd: (ContactRule) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var number by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }
    MotionAlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.rules_add_contact)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
            OutlinedTextField(name, { name = it; error = null }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.contact_name)) })
            OutlinedTextField(number, { number = it; error = null }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.contact_number)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                isError = error != null, supportingText = { Text(stringResource(error ?: R.string.rules_number_help)) })
        }
    }, confirmButton = {
        TextButton(onClick = {
            val normalized = PhoneNumbers.normalize(number)
            error = when {
                name.isBlank() && number.isBlank() -> R.string.rule_empty
                number.isNotBlank() && normalized == null -> R.string.rule_invalid_number
                else -> null
            }
            if (error == null) onAdd(ContactRule(UUID.randomUUID().toString(), name.trim().takeIf(String::isNotEmpty), normalized))
        }, Modifier.heightIn(min = AppSpacing.touchTarget)) { Text(stringResource(R.string.add_rule)) }
    }, dismissButton = { TextButton(onDismiss, Modifier.heightIn(min = AppSpacing.touchTarget)) { Text(stringResource(R.string.call_cancel)) } })
}

@Composable
private fun RuleContactsDialog(onDismiss: () -> Unit, onChoose: (ContactRule) -> Unit) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var contacts by remember { mutableStateOf(emptyList<ContactRule>()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
        loading = true; failed = false
        try {
            delay(200)
            contacts = withContext(Dispatchers.IO) { RuleContacts.search(context, query) }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { contacts = emptyList(); failed = true }
        finally { loading = false }
    }
    MotionDialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(AppSpacing.medium).heightIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                Text(stringResource(R.string.rules_browse_contacts), style = MaterialTheme.typography.titleLarge)
                ExpandSearch { OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.calls_search)) }) }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (failed) Text(stringResource(R.string.contact_add_failed), color = MaterialTheme.colorScheme.error)
                else if (!loading && contacts.isEmpty()) Text(stringResource(R.string.rules_no_contacts))
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(contacts, key = { it.id }) { contact ->
                        Column(Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget).listItemFadeIn(contacts.indexOf(contact)).tapScale().clickable(role = Role.Button) { onChoose(contact) }
                            .padding(vertical = AppSpacing.small)) {
                            Text(contact.name ?: stringResource(R.string.contact_number_only), style = MaterialTheme.typography.bodyLarge)
                            contact.number?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                TextButton(onDismiss, Modifier.align(Alignment.End).heightIn(min = AppSpacing.touchTarget)) { Text(stringResource(R.string.call_cancel)) }
            }
        }
    }
}
