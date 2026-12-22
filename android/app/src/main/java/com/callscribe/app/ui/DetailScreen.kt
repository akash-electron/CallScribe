package com.callscribe.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import com.callscribe.app.ui.theme.MotionButton as Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import com.callscribe.app.ui.theme.MotionFilterChip as FilterChip
import androidx.compose.material3.Icon
import com.callscribe.app.ui.theme.MotionIconButton as IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.callscribe.app.ui.theme.MotionTextButton as TextButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.R
import com.callscribe.app.core.AudioSources
import com.callscribe.app.core.AudioDeviceLabels
import com.callscribe.app.core.CallNotesPresentation
import com.callscribe.app.core.TranscriptSpeaker
import com.callscribe.app.core.TranscriptTurn
import com.callscribe.app.core.formatCallDuration
import com.callscribe.app.data.Recording
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.SummaryEngine
import com.callscribe.app.data.SummaryState
import com.callscribe.app.summary.SummaryWorker
import com.callscribe.app.summary.ModelStore
import com.callscribe.app.summary.ModelDownloadWorker
import androidx.work.WorkManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.callscribe.app.data.RecordingStatus
import com.callscribe.app.data.EnhancementStatus
import com.callscribe.app.enhance.EnhanceWorker
import com.callscribe.app.recording.AudioSourceSupport
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppSpacing
import java.text.NumberFormat

@Composable
fun DetailScreen(recording: Recording?, onBack: () -> Unit, onShare: (Recording) -> Unit,
                 onSend: (Recording) -> Unit, onCheck: (String, Boolean) -> Unit, active: Boolean = false,
                 onSummarySettings: () -> Unit = {}, onDelete: (Recording) -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember { AppSettings(context) }
    val engine = settings.summaryEngine
    val model = settings.speechModel
    val work by remember(model) { WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(ModelDownloadWorker.name(model)) }
        .collectAsState(initial = emptyList())
    val installed = remember(model, work) { ModelStore(context, model).installed }
    val help = when {
        engine == SummaryEngine.DESKTOP -> R.string.pair_before_send.takeIf { runCatching { settings.pairing() }.isFailure }
        !installed && recording?.transcript.isNullOrBlank() -> R.string.sum_missing
        engine == SummaryEngine.CLOUD && !settings.cloud.ready -> R.string.sum_setup
        else -> null
    }
    val player = remember(recording?.id) { RecordingPlayer(context) }
    var original by rememberSaveable(recording?.id) { mutableStateOf(false) }
    val playback by player.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.release() }
    DisposableEffect(player) { onDispose { player.close() } }
    DetailPage(recording, playback, active, onBack, onShare, onSend, onCheck,
        canResummarize = engine == SummaryEngine.CLOUD && recording?.summaryEngine != engine && help == null,
        summaryHelp = help, onSummarySettings = onSummarySettings,
        onSummarize = { item -> scope.launch(Dispatchers.IO) { SummaryWorker.enqueue(context, item) } },
        onPlay = { recording?.let { player.toggle(it, original) } }, onSeek = player::seek, onSpeed = player::speed,
        original = original, onOriginal = { if (original != it) { player.release(); original = it } },
        onRetryEnhance = { recording?.let { EnhanceWorker.enqueue(context, it) } },
        onDelete = { player.release(); onDelete(it) })
}

@Composable
internal fun DetailPage(recording: Recording?, playback: PlaybackState, active: Boolean = false,
                        onBack: () -> Unit = {}, onShare: (Recording) -> Unit = {}, onSend: (Recording) -> Unit = {},
                        onCheck: (String, Boolean) -> Unit = { _, _ -> }, onPlay: () -> Unit = {},
                        onSeek: (Long) -> Unit = {}, onSpeed: (Float) -> Unit = {},
                        original: Boolean = false, onOriginal: (Boolean) -> Unit = {}, onRetryEnhance: () -> Unit = {},
                        summaryHelp: Int? = null, onSummarySettings: () -> Unit = {}, canResummarize: Boolean = false,
                        onSummarize: (Recording) -> Unit = {}, onDelete: (Recording) -> Unit = {}) {
    val notes = remember(recording?.summary, recording?.transcript) { CallNotesPresentation.parse(recording?.summary, recording?.transcript) }
    var confirmDelete by rememberSaveable(recording?.id) { mutableStateOf(false) }
    if (confirmDelete && recording != null && !active) MotionAlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.call_delete_title)) }, text = { Text(stringResource(R.string.call_delete_help)) },
        confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete(recording) }, Modifier.heightIn(min = AppSpacing.touchTarget)) {
            Text(stringResource(R.string.call_delete))
        } }, dismissButton = { TextButton(onClick = { confirmDelete = false }, Modifier.heightIn(min = AppSpacing.touchTarget)) { Text(stringResource(R.string.call_cancel)) } })
    Scaffold(topBar = { AppBar(stringResource(R.string.recording_details), onBack) }) { padding ->
        AppList(padding) {
            if (recording == null) {
                item { MessageState(AppIcons.Error, stringResource(R.string.call_unavailable), stringResource(R.string.back), onBack, error = true) }
                return@AppList
            }
            item {
                AppCard {
                    Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium), verticalAlignment = Alignment.CenterVertically) {
                        CallAppBadge(recording.callApp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                            Text(callerLabel(recording.displayCaller), style = MaterialTheme.typography.titleLarge)
                            recording.secondaryCallerNumber?.let { number ->
                                Text(number, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(recordingAppLabel(recording.callApp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text(localCallDate(recording.createdAt), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                        Text(formatCallDuration(recording.durationMs), style = MaterialTheme.typography.bodyMedium)
                        RecordingStatusChip(recording)
                    }
                    Text(stringResource(R.string.capture_source, callTypeLabel(recording.callType), stringResource(AudioSourceSupport.label(recording.source))),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.recorded_via, if (recording.importedFileName != null) stringResource(R.string.builtin_title)
                        else captureLabel(recording.captureNote.orEmpty())), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.call_audio_device, if (recording.routeTimeline.isEmpty()) stringResource(R.string.route_unknown)
                        else AudioDeviceLabels.timeline(recording.routeTimeline, LocalAppLanguage.current)), style = MaterialTheme.typography.bodyMedium)
                    recording.captureNote?.let { Text(captureLabel(it), style = MaterialTheme.typography.bodySmall) }
                    if (recording.earbudsNote != null) Text(stringResource(R.string.earbuds_note), style = MaterialTheme.typography.bodyMedium)
                    if (recording.fallbackReason != null) Text(stringResource(R.string.capture_fallback), style = MaterialTheme.typography.bodySmall)
                    if (!recording.audioDeleted && !active) TextButton(onClick = { onShare(recording) },
                        enabled = recording.enhancementStatus !in setOf(EnhancementStatus.PENDING, EnhancementStatus.FAILED),
                        modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) {
                        Icon(AppIcons.Upload, null)
                        Spacer(Modifier.size(AppSpacing.small))
                        Text(stringResource(R.string.share_audio))
                    }
                    if (!active && (!recording.audioDeleted || !recording.transcript.isNullOrBlank())) {
                        val state = recording.summaryState
                        TextButton(onClick = { if (summaryHelp == null) onSummarize(recording) else onSummarySettings() },
                            enabled = state == SummaryState.NONE || state == SummaryState.FAILED ||
                                state == SummaryState.DONE && canResummarize) {
                            Text(when (state) {
                                SummaryState.NONE -> stringResource(R.string.sum_start)
                                SummaryState.QUEUED -> stringResource(R.string.sum_queued)
                                SummaryState.TRANSCRIBING -> stringResource(R.string.sum_progress, recording.summaryProgress)
                                SummaryState.SUMMARIZING -> stringResource(R.string.sum_running)
                                SummaryState.DONE -> stringResource(if (canResummarize) R.string.sum_start else R.string.sum_done)
                                SummaryState.FAILED -> stringResource(R.string.sum_retry)
                            })
                        }
                    }
                    if (!active) TextButton(onClick = { confirmDelete = true }, Modifier.heightIn(min = AppSpacing.touchTarget)) {
                        Text(stringResource(R.string.call_delete))
                    }
                }
            }
            if (!active && summaryHelp != null && recording.summaryState in setOf(SummaryState.NONE, SummaryState.FAILED)) item {
                AppCard {
                    Text(stringResource(summaryHelp))
                    TextButton(onClick = onSummarySettings) { Text(stringResource(R.string.sum_settings)) }
                }
            }
            if (!active && recording.summaryState == SummaryState.DONE && recording.summary.isNullOrBlank() &&
                !recording.transcript.isNullOrBlank()) item {
                AppCard {
                    Text(stringResource(if (recording.summaryEngine == SummaryEngine.DESKTOP) R.string.speech_desktop_ready else R.string.speech_ready))
                    TextButton(onClick = onSummarySettings) { Text(stringResource(R.string.sum_settings)) }
                }
            }
            item {
                when {
                    active -> AppCard { Text(stringResource(R.string.finish_before_playback)) }
                    recording.audioDeleted -> AppCard { SectionTitle(stringResource(R.string.audio), AppIcons.GraphicEq); Text(stringResource(R.string.audio_retained_notes)) }
                    else -> AudioPlayerCard(playback.copy(durationMs = playback.durationMs.takeIf { it > 0 } ?: recording.durationMs), onPlay, onSeek, onSpeed,
                        hasEnhancement = com.callscribe.app.core.CallSections.section(recording) == com.callscribe.app.core.CallSection.WHATSAPP ||
                            recording.enhancementStatus != EnhancementStatus.NONE || recording.enhancedFilePath != null,
                        enhancementStatus = recording.enhancementStatus, original = original, onOriginal = onOriginal, onRetryEnhance = onRetryEnhance)
                }
            }
            if (recording.status == RecordingStatus.FAILED || recording.error != null) item {
                MessageState(AppIcons.Error, stringResource(if (recording.noteId != null) R.string.upload_error else R.string.call_failed_help),
                    stringResource(if (recording.audioDeleted || active) R.string.back else R.string.retry_send),
                    { if (recording.audioDeleted || active) onBack() else onSend(recording) }, error = true)
            }
            if (!active && !recording.audioDeleted && recording.status != RecordingStatus.SUMMARIZED && recording.status != RecordingStatus.FAILED) item {
                TextButton(onClick = { onSend(recording) }, enabled = recording.status != RecordingStatus.UPLOADING &&
                    recording.summaryState !in setOf(SummaryState.QUEUED, SummaryState.TRANSCRIBING, SummaryState.SUMMARIZING),
                    modifier = Modifier.fillMaxWidth().heightIn(min = AppSpacing.action)) {
                    Icon(AppIcons.Desktop, null)
                    Spacer(Modifier.size(AppSpacing.small))
                    Text(stringResource(if (recording.status == RecordingStatus.UPLOADING) R.string.waiting_desktop else R.string.send_summary))
                }
            }
            if (notes.sections.isEmpty() && notes.turns.isEmpty()) item {
                MessageState(AppIcons.Notes, stringResource(if (recording.status == RecordingStatus.UPLOADING) R.string.notes_processing else R.string.notes_empty),
                    stringResource(R.string.back), onBack)
            }
            if (notes.sections.isNotEmpty()) item { SectionTitle(recording.title?.takeIf { it.isNotBlank() } ?: stringResource(R.string.summary), AppIcons.Notes) }
            itemsIndexed(notes.sections) { sectionIndex, section ->
                AppCard {
                    SectionTitle(summaryHeading(section.title))
                    if (section.text.isNotBlank()) SelectionContainer { Text(section.text, style = MaterialTheme.typography.bodyLarge) }
                    section.actions.forEachIndexed { actionIndex, action ->
                        val key = "$sectionIndex:$actionIndex:${action.text}"
                        val checked = recording.actionChecks[key] ?: action.checked
                        Row(Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget).toggleable(
                            value = checked, role = Role.Checkbox, onValueChange = { onCheck(key, it) }),
                            verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                            Checkbox(checked, onCheckedChange = null)
                            Text(action.text, Modifier.weight(1f).padding(vertical = AppSpacing.small), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
            if (notes.turns.isNotEmpty()) item { SectionTitle(stringResource(R.string.transcript), AppIcons.Chat) }
            itemsIndexed(notes.turns) { _, turn -> TranscriptBubble(turn) }
        }
    }
}

@Composable
internal fun AudioPlayerCard(state: PlaybackState, onPlay: () -> Unit, onSeek: (Long) -> Unit, onSpeed: (Float) -> Unit,
                             hasEnhancement: Boolean = false, enhancementStatus: EnhancementStatus = EnhancementStatus.NONE,
                             original: Boolean = false, onOriginal: (Boolean) -> Unit = {}, onRetryEnhance: () -> Unit = {}) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    var expanded by remember { mutableStateOf(false) }
    val seekLabel = stringResource(R.string.seek_audio)
    val speedText = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(state.speed)
    val playable = !hasEnhancement || original || enhancementStatus == EnhancementStatus.READY
    AppCard {
        SectionTitle(stringResource(R.string.audio), AppIcons.GraphicEq)
        if (hasEnhancement) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                FilterChip(selected = !original, onClick = { onOriginal(false) }, label = { Text(stringResource(R.string.audio_enhanced)) },
                    leadingIcon = if (!original) ({ Icon(AppIcons.CheckCircle, null, Modifier.size(AppSpacing.icon)) }) else null,
                    modifier = Modifier.heightIn(min = AppSpacing.touchTarget))
                FilterChip(selected = original, onClick = { onOriginal(true) }, label = { Text(stringResource(R.string.audio_original)) },
                    leadingIcon = if (original) ({ Icon(AppIcons.CheckCircle, null, Modifier.size(AppSpacing.icon)) }) else null,
                    modifier = Modifier.heightIn(min = AppSpacing.touchTarget))
            }
            if (enhancementStatus == EnhancementStatus.PENDING) Text(stringResource(R.string.enhance_pending),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (enhancementStatus == EnhancementStatus.FAILED) {
                Text(stringResource(R.string.enhance_failed), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onRetryEnhance, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) { Text(stringResource(R.string.retry)) }
            }
        }
        Slider(value = dragging ?: state.positionMs.toFloat().coerceIn(0f, state.durationMs.toFloat().coerceAtLeast(1f)),
            onValueChange = { dragging = it }, onValueChangeFinished = { dragging?.let { onSeek(it.toLong()) }; dragging = null },
            valueRange = 0f..state.durationMs.toFloat().coerceAtLeast(1f), enabled = !state.loading && state.durationMs > 0,
            modifier = Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget).semantics { contentDescription = seekLabel })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatCallDuration(dragging?.toLong() ?: state.positionMs), style = MaterialTheme.typography.bodySmall)
            Text(formatCallDuration(state.durationMs), style = MaterialTheme.typography.bodySmall)
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
            IconButton(onClick = { onSeek(state.positionMs - 10_000) }, enabled = !state.loading, modifier = Modifier.size(AppSpacing.touchTarget)) {
                Icon(AppIcons.Replay10, stringResource(R.string.rewind_audio))
            }
            Button(onClick = onPlay, enabled = !state.loading && playable, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) {
                if (state.loading) CircularProgressIndicator(Modifier.size(AppSpacing.icon)) else {
                    Icon(if (state.playing) AppIcons.Pause else AppIcons.Play, null)
                    Spacer(Modifier.size(AppSpacing.small))
                    Text(stringResource(if (state.playing) R.string.pause_audio else R.string.play_audio))
                }
            }
            IconButton(onClick = { onSeek(state.positionMs + 10_000) }, enabled = !state.loading, modifier = Modifier.size(AppSpacing.touchTarget)) {
                Icon(AppIcons.Forward10, stringResource(R.string.forward_audio))
            }
            Column {
                val speedLabel = stringResource(R.string.playback_speed)
                TextButton(onClick = { expanded = true }, modifier = Modifier.heightIn(min = AppSpacing.touchTarget).semantics {
                    contentDescription = speedLabel; stateDescription = speedText
                }) { Text(stringResource(R.string.playback_speed_value, speedText)) }
                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                    listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { speed ->
                        val label = NumberFormat.getNumberInstance().format(speed)
                        DropdownMenuItem(text = { Text(stringResource(R.string.playback_speed_value, label)) },
                            onClick = { onSpeed(speed); expanded = false })
                    }
                }
            }
        }
        if (state.loading) Text(stringResource(R.string.audio_preparing), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (state.failed) {
            Text(stringResource(R.string.playback_error), color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            TextButton(onClick = onPlay, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) { Text(stringResource(R.string.retry)) }
        }
    }
}

@Composable
private fun TranscriptBubble(turn: TranscriptTurn) {
    val you = turn.speaker == TranscriptSpeaker.YOU
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (you) Alignment.End else Alignment.Start) {
        Surface(shape = MaterialTheme.shapes.medium, color = if (you) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (you) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(0.92f)) {
            Column(Modifier.padding(AppSpacing.medium), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium)) {
                    Text(stringResource(when (turn.speaker) {
                        TranscriptSpeaker.YOU -> R.string.speaker_you
                        TranscriptSpeaker.THEM -> R.string.speaker_them
                        TranscriptSpeaker.UNSPECIFIED -> R.string.speaker_unspecified
                    }), style = MaterialTheme.typography.labelLarge)
                    turn.timestamp?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
                }
                SelectionContainer { Text(turn.text, style = MaterialTheme.typography.bodyLarge) }
            }
        }
    }
}

@Composable
private fun captureLabel(note: String): String = stringResource(when {
    note.startsWith("Shizuku shell capture · stereo") -> R.string.capture_stereo
    note.startsWith("Shizuku shell capture") -> R.string.capture_combined
    else -> R.string.capture_normal
})

@Composable
private fun summaryHeading(title: String?): String = when (title?.lowercase()) {
    null, "summary" -> stringResource(R.string.summary)
    "short summary" -> stringResource(R.string.summary_short)
    "what i was asked to do" -> stringResource(R.string.summary_requests)
    "action items with owner and deadline", "action items" -> stringResource(R.string.summary_actions)
    "decisions" -> stringResource(R.string.summary_decisions)
    "important names, numbers, dates, amounts" -> stringResource(R.string.summary_details)
    "open questions and follow-ups" -> stringResource(R.string.summary_questions)
    else -> title
}
