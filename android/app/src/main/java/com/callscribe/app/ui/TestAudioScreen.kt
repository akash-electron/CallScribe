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
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TestAudioScreen(settings: AppSettings, onBack: () -> Unit, onShizukuSetup: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val normalSources = remember(context) { AudioSourceSupport.available(context) }
    val sources = normalSources + ShizukuSources.all
    val shizuku = rememberShizukuController()
    val shizukuStatus by shizuku.status.collectAsStateWithLifecycle()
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
    val availableSources = normalSources + ShizukuSources.all.filter { shizukuStatus == ShizukuStatus.READY && ShizukuSources.supported(it, android.os.Build.VERSION.SDK_INT) }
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
                        playbackErrors = playbackErrors + (source to "Could not play this test. Record this source again.")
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
                    playbackErrors = playbackErrors + (source to "Could not play this test. Record this source again.")
                    stopPlayback()
                }
                true
            }
            nextPlayer.prepareAsync()
        } catch (_: Exception) {
            playbackErrors = playbackErrors + (source to "Could not play this test. Record this source again.")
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
            playbackErrors = playbackErrors + (source to "Recording did not start. Check microphone and Shizuku permissions, then try again.")
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Test audio sources") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
        })
    }) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text("Compare during a call", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Auto-speaker is off for these tests. Tell the other person you are recording, keep Speaker off in the call app, and both speak during each 4-second test. Play each result here before marking it.", Modifier.padding(top = 8.dp))
                Text("An existing recording stops when you open this screen. Test clips stay on this phone.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Choose the call type", fontWeight = FontWeight.SemiBold)
                        Text("The best source is saved separately for each call type. Manual recording uses the type selected here.", style = MaterialTheme.typography.bodySmall)
                        CallType.entries.forEach { type ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                selected = type == callType, enabled = !recording, role = Role.RadioButton,
                                onClick = {
                                    stopPlayback()
                                    AudioTestSession.selectCallType(type)
                                    callType = type
                                    settings.testCallType = type
                                    selectedSource = settings.preferredSource(type)
                                    playbackErrors = emptyMap()
                                }
                            ), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = type == callType, onClick = null, enabled = !recording)
                                Text(type.label, Modifier.padding(start = 8.dp))
                            }
                        }
                        Text(shizukuStatus.label, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = onShizukuSetup, enabled = !recording) { Text("Shizuku setup and permission") }
                    }
                }
            }
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (connected) "Call detection connected" else "Connect call detection first", fontWeight = FontWeight.SemiBold)
                        Text("Keep CallScribe enabled in Accessibility during recording. Some phones need this to capture the other side.", style = MaterialTheme.typography.bodySmall)
                        if (!connected) {
                            OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Enable call detection") }
                        }
                        if (!micGranted) {
                            Text("Microphone permission is required to record a test.", color = MaterialTheme.colorScheme.error)
                            OutlinedButton(onClick = { micPermission.launch(Manifest.permission.RECORD_AUDIO) }) { Text("Allow microphone") }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                selected = speakerOffConfirmed, enabled = !recording, role = Role.Checkbox,
                                onClick = { speakerOffConfirmed = !speakerOffConfirmed }
                            ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = speakerOffConfirmed, onCheckedChange = null, enabled = !recording)
                            Text("Speaker is off during these tests", Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
            item {
                when (recommendation) {
                    is AudioTestRecommendation.SpeakerNotNeeded -> {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Speaker not needed on this phone", fontWeight = FontWeight.Bold)
                                Text("Saved for ${callType.label.lowercase()}: ${AudioSources.name(recommendation.source)}. Auto-speaker stays off.")
                            }
                        }
                    }
                    AudioTestRecommendation.KeepTesting -> Text("Mark “Other side audible” only when you can hear both of you. Compare the sources below; a working source is saved automatically.", style = MaterialTheme.typography.bodyMedium)
                    AudioTestRecommendation.OfferAutoSpeaker -> {
                        Card {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("No source captured the other side", fontWeight = FontWeight.Bold)
                                Text("You can try auto-speaker. Others nearby can hear the call")
                                Button(enabled = !recording, onClick = { settings.autoSpeaker = true; onBack() }) { Text("Enable auto-speaker") }
                                Text("It stays off unless you choose to enable it.", style = MaterialTheme.typography.bodySmall)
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
                        if (!ShizukuSources.supported(source, android.os.Build.VERSION.SDK_INT)) "Requires Android 13 or later."
                        else if (shizukuStatus != ShizukuStatus.READY) "${shizukuStatus.label}. Complete Shizuku setup to test."
                        else null
                    } else null,
                    playbackError = playbackErrors[source],
                    onRecord = {
                        stopPlayback()
                        playbackErrors = playbackErrors - source
                        pendingPreviousFile = samples[source]?.filePath
                        pendingSource = source
                        try {
                            ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java)
                                .setAction(RecordingService.ACTION_START_AUDIO_TEST)
                                .putExtra(RecordingService.EXTRA_SOURCE, source)
                                .putExtra(RecordingService.EXTRA_CALL_TYPE, callType.name)
                                .putExtra(RecordingService.EXTRA_SPEAKER_OFF_CONFIRMED, speakerOffConfirmed))
                        } catch (_: RuntimeException) {
                            pendingSource = null
                            playbackErrors = playbackErrors + (source to "Could not start recording. Check microphone permission and try again.")
                        }
                    },
                    onPlay = { play(source) },
                    onMark = { audible ->
                        AudioTestSession.markOtherSide(source, audible)
                        val updated = AudioTestDecision.recommend(reviewedSources, AudioTestSession.samples.value.values.map { it.result }, if (audible) source else selectedSource)
                        if (updated is AudioTestRecommendation.SpeakerNotNeeded) {
                            settings.saveSpeakerFreeSource(updated.source, callType)
                            selectedSource = updated.source
                        }
                    },
                    onSelect = {
                        selectedSource = source
                        settings.saveSpeakerFreeSource(source, callType)
                    }
                )
            }
            item {
                Text(
                    if (AudioSources.UNPROCESSED in sources) "Unprocessed audio is supported and included in these tests."
                    else "Unprocessed audio is not reported as supported by this phone, so it is not offered.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun AudioSourceCard(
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
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
        containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant
    )) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(AudioSources.name(source), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (ShizukuSources.isShizuku(source)) Text(ShizukuSources.description(source), style = MaterialTheme.typography.bodySmall)
            unavailableReason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (selected) Text("Saved source", style = MaterialTheme.typography.labelMedium)
            Text(when (outcome) {
                AudioTestOutcome.RECORDING -> "Recording for 4 seconds… both speak now."
                AudioTestOutcome.NEEDS_REVIEW -> if (sample?.playedToEnd == true) "Mark what you heard below." else "Play the whole test, then mark what you heard."
                AudioTestOutcome.OTHER_SIDE_AUDIBLE -> "Both sides audible with speaker off"
                AudioTestOutcome.OTHER_SIDE_MISSING -> "Other side missing with speaker off"
                AudioTestOutcome.FAILED -> sample?.error ?: "Test failed. Try this source again."
                AudioTestOutcome.INTERRUPTED -> "Test interrupted. Record this source again."
                null -> "Not tested yet"
            }, style = MaterialTheme.typography.bodyMedium)
            if (sample != null && outcome != AudioTestOutcome.RECORDING && ShizukuSources.isShizuku(source)) {
                Text("Peak: ${sample.peak} / 32768 · Them: ${sample.themPeak} / 32768", style = MaterialTheme.typography.bodySmall)
                if (!sample.remoteMeterAvailable) Text("This phone did not expose a separate downlink meter. Automatic recording will fall back after 5 seconds; compare the other shell sources.", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRecord, enabled = canRecord, modifier = Modifier.weight(1f).semantics { contentDescription = "Record ${AudioSources.name(source)} test" }) {
                    Text(if (isRecordingSource) "Recording…" else "Record 4s")
                }
                OutlinedButton(onClick = onPlay, enabled = playable && !recording && sample?.filePath?.isNotBlank() == true, modifier = Modifier.weight(1f).semantics { contentDescription = if (playing) "Stop ${AudioSources.name(source)} playback" else "Play ${AudioSources.name(source)} test" }) {
                    Text(if (playing) "Stop playback" else "Play")
                }
            }
            playbackError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (playable && sample?.filePath?.isBlank() == true) Text("Test audio deleted. Record again to replay; your review is kept.", style = MaterialTheme.typography.bodySmall)
            if (playable) {
                val canMark = sample?.playedToEnd == true && !recording
                listOf(true to "Other side audible", false to "Other side missing").forEach { (audible, label) ->
                    val checked = outcome == if (audible) AudioTestOutcome.OTHER_SIDE_AUDIBLE else AudioTestOutcome.OTHER_SIDE_MISSING
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = checked, enabled = canMark, role = Role.RadioButton, onClick = { onMark(audible) }),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = checked, onClick = null, enabled = canMark)
                        Text(label, Modifier.padding(start = 8.dp), color = if (canMark) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (!selected && outcome == AudioTestOutcome.OTHER_SIDE_AUDIBLE) TextButton(onClick = onSelect, enabled = !recording) { Text("Use this source") }
            }
        }
    }
}
