package com.callscribe.app.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.accessibility.CallAccessibilityService
import com.callscribe.app.core.AudioSources
import com.callscribe.app.core.AudioTestDecision
import com.callscribe.app.core.AudioTestOutcome
import com.callscribe.app.core.AudioTestRecommendation
import com.callscribe.app.core.CallType
import com.callscribe.app.core.ShizukuSources
import com.callscribe.app.core.ShizukuStatus
import com.callscribe.app.data.AppSettings
import com.callscribe.app.recording.AudioSourceSupport
import com.callscribe.app.recording.AudioTestSample
import com.callscribe.app.recording.AudioTestSession
import com.callscribe.app.recording.RecordingService
import com.callscribe.app.R
import kotlinx.coroutines.delay

internal data class AudioTestUiState(
    val sources: List<Int> = listOf(AudioSources.VOICE_RECOGNITION), val callType: CallType = CallType.PHONE,
    val samples: Map<Int, AudioTestSample> = emptyMap(), val connected: Boolean = false,
    val selectedSource: Int = AudioSources.VOICE_RECOGNITION, val speakerOffConfirmed: Boolean = false,
    val micGranted: Boolean = true, val recording: Boolean = false,
    val shizukuStatus: ShizukuStatus = ShizukuStatus.NOT_INSTALLED,
    val recommendation: AudioTestRecommendation = AudioTestRecommendation.KeepTesting,
    val pendingSource: Int? = null, val playingSource: Int? = null, val playbackErrors: Map<Int, String> = emptyMap(),
    val builtInConnected: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TestAudioScreen(settings: AppSettings, onBack: () -> Unit, onShizukuSetup: () -> Unit, onBetterAudioSetup: () -> Unit = {}) {
    val context = LocalContext.current
    val playError = stringResource(R.string.test_play_error)
    val startError = stringResource(R.string.test_start_error)
    val activity = LocalActivity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val normalSources = remember(context) { AudioSourceSupport.available(context) }
    val sources = normalSources + ShizukuSources.all
    val shizuku = rememberShizukuController()
    val shizukuStatus by shizuku.status.collectAsStateWithLifecycle()
    val builtInStatus by com.callscribe.app.selfadb.SelfAdbController.status.collectAsStateWithLifecycle()
    val effectiveShellStatus = if (settings.selfAdbEnabled && builtInStatus.state == com.callscribe.app.selfadb.SelfAdbState.CONNECTED) ShizukuStatus.READY else shizukuStatus
    var callType by rememberSaveable { mutableStateOf(settings.testCallType) }
    val samples by AudioTestSession.samples.collectAsStateWithLifecycle()
    val connected by CallAccessibilityService.connected.collectAsStateWithLifecycle()
    var selectedSource by rememberSaveable { mutableIntStateOf(settings.preferredSource(callType)) }
    var speakerOffConfirmed by rememberSaveable { mutableStateOf(false) }
    var micGranted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    var pendingSource by remember { mutableStateOf<Int?>(null) }
    var pendingPreviousFile by remember { mutableStateOf<String?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playingSource by remember { mutableStateOf<Int?>(null) }
    var playbackErrors by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { micGranted = it }
    val recording = pendingSource != null || samples.values.any { it.result.outcome == AudioTestOutcome.RECORDING }
    val availableSources = normalSources + ShizukuSources.all.filter { effectiveShellStatus == ShizukuStatus.READY && ShizukuSources.supported(it, android.os.Build.VERSION.SDK_INT) }
    val reviewedSources = (availableSources + samples.values.filter { it.result.outcome == AudioTestOutcome.OTHER_SIDE_AUDIBLE }.map { it.result.source }).distinct()
    val recommendation = AudioTestDecision.recommend(reviewedSources, samples.values.map { it.result }, selectedSource)

    fun stopPlayback() {
        player?.release()
        playingSource?.let(AudioTestSession::discardClip)
        player = null
        playingSource = null
    }

    fun play(source: Int) {
        if (playingSource == source) {
            stopPlayback()
            return
        }
        stopPlayback()
        val sample = samples[source] ?: return
        if (sample.filePath.isBlank()) return
        playbackErrors = playbackErrors - source
        val nextPlayer = MediaPlayer()
        player = nextPlayer
        playingSource = source
        try {
            nextPlayer.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            nextPlayer.setDataSource(sample.filePath)
            nextPlayer.setOnPreparedListener { prepared ->
                if (player === prepared) {
                    runCatching { prepared.start() }.onFailure {
                        playbackErrors = playbackErrors + (source to playError)
                        stopPlayback()
                    }
                }
            }
            nextPlayer.setOnCompletionListener { completed ->
                if (player === completed) {
                    AudioTestSession.listened(source)
                    stopPlayback()
                }
            }
            nextPlayer.setOnErrorListener { failed, _, _ ->
                if (player === failed) {
                    playbackErrors = playbackErrors + (source to playError)
                    stopPlayback()
                }
                true
            }
            nextPlayer.prepareAsync()
        } catch (_: Exception) {
            playbackErrors = playbackErrors + (source to playError)
            stopPlayback()
        }
    }

    BackHandler(onBack = onBack)
    DisposableEffect(context, settings) {
        // Calibration must never trigger any of the speaker layers, including while WhatsApp is visible.
        settings.autoSpeaker = false
        AudioTestSession.begin()
        AudioTestSession.selectCallType(callType)
        context.startService(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_PREPARE_AUDIO_TESTS))
        onDispose {
            stopPlayback()
            if (activity?.isChangingConfigurations != true) {
                AudioTestSession.end()
                if (AudioTestSession.samples.value.values.any { it.result.outcome == AudioTestOutcome.RECORDING }) {
                    context.startService(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_STOP_AUDIO_TEST))
                }
            }
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) stopPlayback()
            if (event == Lifecycle.Event.ON_RESUME) {
                micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(samples, pendingSource) {
        if (pendingSource?.let { samples[it]?.filePath?.let { path -> path != pendingPreviousFile } } == true) pendingSource = null
    }
    LaunchedEffect(pendingSource) {
        val source = pendingSource ?: return@LaunchedEffect
        delay(12_000)
        if (pendingSource == source) {
            pendingSource = null
            playbackErrors = playbackErrors + (source to startError)
        }
    }

    TestAudioPage(AudioTestUiState(sources, callType, samples, connected, selectedSource, speakerOffConfirmed, micGranted,
        recording, effectiveShellStatus, recommendation, pendingSource, playingSource, playbackErrors,
        builtInConnected = builtInStatus.state == com.callscribe.app.selfadb.SelfAdbState.CONNECTED), onBack, onShizukuSetup,
        onBetterAudioSetup = onBetterAudioSetup,
        onCallType = { type ->
            stopPlayback(); AudioTestSession.selectCallType(type); callType = type; settings.testCallType = type
            selectedSource = settings.preferredSource(type); playbackErrors = emptyMap()
        }, onDetection = { openCallDetectionSettings(activity ?: context) },
        onMicrophone = { micPermission.launch(Manifest.permission.RECORD_AUDIO) },
        onSpeakerOff = { speakerOffConfirmed = !speakerOffConfirmed },
        onEnableSpeaker = { settings.autoSpeaker = true; onBack() },
        onRecord = { source ->
            stopPlayback(); playbackErrors = playbackErrors - source
            pendingPreviousFile = samples[source]?.filePath; pendingSource = source
            try {
                ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java)
                    .setAction(RecordingService.ACTION_START_AUDIO_TEST).putExtra(RecordingService.EXTRA_SOURCE, source)
                    .putExtra(RecordingService.EXTRA_CALL_TYPE, callType.name)
                    .putExtra(RecordingService.EXTRA_SPEAKER_OFF_CONFIRMED, speakerOffConfirmed))
            } catch (_: RuntimeException) {
                pendingSource = null; playbackErrors = playbackErrors + (source to startError)
            }
        }, onPlay = ::play,
        onMark = { source, audible ->
            AudioTestSession.markOtherSide(source, audible)
            val updated = AudioTestDecision.recommend(reviewedSources, AudioTestSession.samples.value.values.map { it.result }, if (audible) source else selectedSource)
            if (updated is AudioTestRecommendation.SpeakerNotNeeded) { settings.saveSpeakerFreeSource(updated.source, callType); selectedSource = updated.source }
        }, onSelect = { source -> selectedSource = source; settings.saveSpeakerFreeSource(source, callType) })
}

@Composable
internal fun TestAudioPage(state: AudioTestUiState, onBack: () -> Unit = {}, onShizukuSetup: () -> Unit = {},
                           onCallType: (CallType) -> Unit = {}, onDetection: () -> Unit = {}, onMicrophone: () -> Unit = {},
                           onSpeakerOff: () -> Unit = {}, onEnableSpeaker: () -> Unit = {}, onRecord: (Int) -> Unit = {},
                            onPlay: (Int) -> Unit = {}, onMark: (Int, Boolean) -> Unit = { _, _ -> }, onSelect: (Int) -> Unit = {},
                            onBetterAudioSetup: () -> Unit = {}) = with(state) {
    Scaffold(topBar = {
        AppBar(stringResource(R.string.test_audio), onBack)
    }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text(stringResource(R.string.test_compare), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.test_compare_help), Modifier.padding(top = 8.dp))
                Text(stringResource(R.string.test_private_help), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
            item {
                GroupCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.test_call_type), fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.test_call_type_help), style = MaterialTheme.typography.bodySmall)
                        CallType.entries.forEach { type ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                selected = type == callType, enabled = !recording, role = Role.RadioButton,
                                onClick = { onCallType(type) }
                            ), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = type == callType, onClick = null, enabled = !recording)
                                Text(callTypeLabel(type), Modifier.padding(start = 8.dp))
                            }
                        }
                         Text(if (builtInConnected) stringResource(R.string.adb_connected) else shizukuLabel(shizukuStatus), style = MaterialTheme.typography.bodyMedium)
                         TextButton(onClick = onBetterAudioSetup, enabled = !recording) { Text(stringResource(R.string.better_call_audio)) }
                        TextButton(onClick = onShizukuSetup, enabled = !recording) { Text(stringResource(R.string.test_shizuku_setup)) }
                    }
                }
            }
            item {
                GroupCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(if (connected) R.string.test_detection_connected else R.string.test_detection_missing), fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.test_detection_help), style = MaterialTheme.typography.bodySmall)
                        if (!connected) {
                            OutlinedButton(onClick = onDetection) { Text(stringResource(R.string.enable_detection)) }
                        }
                        if (!micGranted) {
                            Text(stringResource(R.string.test_mic_required), color = MaterialTheme.colorScheme.error)
                            OutlinedButton(onClick = onMicrophone) { Text(stringResource(R.string.test_allow_mic)) }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                selected = speakerOffConfirmed, enabled = !recording, role = Role.Checkbox,
                                onClick = onSpeakerOff
                            ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = speakerOffConfirmed, onCheckedChange = null, enabled = !recording)
                            Text(stringResource(R.string.test_speaker_off), Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
            item {
                when (recommendation) {
                    is AudioTestRecommendation.SpeakerNotNeeded -> {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.test_speaker_not_needed), fontWeight = FontWeight.Bold)
                                Text(stringResource(R.string.test_source_saved, callTypeLabel(callType), stringResource(AudioSourceSupport.label(recommendation.source))))
                            }
                        }
                    }
                    AudioTestRecommendation.KeepTesting -> Text(stringResource(R.string.test_keep_testing), style = MaterialTheme.typography.bodyMedium)
                    AudioTestRecommendation.OfferAutoSpeaker -> {
                        GroupCard {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.test_no_source), fontWeight = FontWeight.Bold)
                                Text(stringResource(R.string.test_speaker_offer))
                                Button(enabled = !recording, onClick = onEnableSpeaker) { Text(stringResource(R.string.test_enable_speaker)) }
                                Text(stringResource(R.string.test_speaker_choice), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
            items(sources, key = { it }) { source ->
                AudioSourceCard(
                    source = source,
                    sample = samples[source],
                    selected = source == selectedSource,
                    recording = recording,
                    isRecordingSource = pendingSource == source || samples[source]?.result?.outcome == AudioTestOutcome.RECORDING,
                    playing = playingSource == source,
                    canRecord = micGranted && speakerOffConfirmed && !recording &&
                        if (ShizukuSources.isShizuku(source)) shizukuStatus == ShizukuStatus.READY && ShizukuSources.supported(source, android.os.Build.VERSION.SDK_INT) else connected,
                    unavailableReason = if (ShizukuSources.isShizuku(source)) {
                         if (!ShizukuSources.supported(source, android.os.Build.VERSION.SDK_INT)) stringResource(R.string.test_requires_android13)
                         else if (shizukuStatus != ShizukuStatus.READY) stringResource(R.string.test_shizuku_missing, shizukuLabel(shizukuStatus))
                        else null
                    } else null,
                    playbackError = playbackErrors[source],
                    onRecord = { onRecord(source) }, onPlay = { onPlay(source) },
                    onMark = { onMark(source, it) }, onSelect = { onSelect(source) }
                )
            }
            item {
                Text(
                    stringResource(if (AudioSources.UNPROCESSED in sources) R.string.test_unprocessed_supported else R.string.test_unprocessed_unsupported),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
internal fun AudioSourceCard(
    source: Int,
    sample: AudioTestSample?,
    selected: Boolean,
    recording: Boolean,
    isRecordingSource: Boolean,
    playing: Boolean,
    canRecord: Boolean,
    unavailableReason: String?,
    playbackError: String?,
    onRecord: () -> Unit,
    onPlay: () -> Unit,
    onMark: (Boolean) -> Unit,
    onSelect: () -> Unit
) {
    val outcome = sample?.result?.outcome
    val playable = sample != null && outcome !in setOf(AudioTestOutcome.RECORDING, AudioTestOutcome.FAILED, AudioTestOutcome.INTERRUPTED)
    GroupCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val sourceName = stringResource(AudioSourceSupport.label(source))
            Text(sourceName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (ShizukuSources.isShizuku(source)) Text(stringResource(when (source) {
                ShizukuSources.VOICE_CALL -> R.string.source_voice_call_help
                ShizukuSources.UPLINK_DOWNLINK -> R.string.source_voice_downlink_help
                else -> R.string.source_remote_submix_help
            }), style = MaterialTheme.typography.bodySmall)
            unavailableReason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (selected) Text(stringResource(R.string.test_saved_source), style = MaterialTheme.typography.labelMedium)
            Text(stringResource(when (outcome) {
                AudioTestOutcome.RECORDING -> R.string.test_recording
                AudioTestOutcome.NEEDS_REVIEW -> if (sample?.playedToEnd == true) R.string.test_mark_review else R.string.test_play_first
                AudioTestOutcome.OTHER_SIDE_AUDIBLE -> R.string.test_both_audible
                AudioTestOutcome.OTHER_SIDE_MISSING -> R.string.test_other_missing
                AudioTestOutcome.FAILED -> R.string.test_failed
                AudioTestOutcome.INTERRUPTED -> R.string.test_interrupted
                null -> R.string.test_not_tested
            }), style = MaterialTheme.typography.bodyMedium)
            if (sample != null && outcome != AudioTestOutcome.RECORDING && ShizukuSources.isShizuku(source)) {
                Text(stringResource(R.string.test_peaks, sample.peak, sample.themPeak), style = MaterialTheme.typography.bodySmall)
                if (!sample.remoteMeterAvailable) Text(stringResource(R.string.test_no_remote_meter), style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val recordLabel = stringResource(R.string.test_record_description, sourceName)
                val playbackLabel = stringResource(if (playing) R.string.test_stop_description else R.string.test_play_description, sourceName)
                OutlinedButton(onClick = onRecord, enabled = canRecord, modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = recordLabel }) {
                    Text(stringResource(if (isRecordingSource) R.string.test_recording_short else R.string.test_record_4s))
                }
                OutlinedButton(onClick = onPlay, enabled = playable && !recording && sample?.filePath?.isNotBlank() == true, modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = playbackLabel }) {
                    Text(stringResource(if (playing) R.string.test_stop_playback else R.string.play_audio))
                }
            }
            playbackError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (playable && sample?.filePath?.isBlank() == true) Text(stringResource(R.string.test_audio_deleted), style = MaterialTheme.typography.bodySmall)
            if (playable) {
                val canMark = sample?.playedToEnd == true && !recording
                listOf(true to R.string.test_audible, false to R.string.test_missing).forEach { (audible, label) ->
                    val checked = outcome == if (audible) AudioTestOutcome.OTHER_SIDE_AUDIBLE else AudioTestOutcome.OTHER_SIDE_MISSING
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = checked, enabled = canMark, role = Role.RadioButton, onClick = { onMark(audible) }),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = checked, onClick = null, enabled = canMark)
                        Text(stringResource(label), Modifier.padding(start = 8.dp), color = if (canMark) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (!selected && outcome == AudioTestOutcome.OTHER_SIDE_AUDIBLE) TextButton(onClick = onSelect, enabled = !recording) { Text(stringResource(R.string.test_use_source)) }
            }
        }
    }
}
