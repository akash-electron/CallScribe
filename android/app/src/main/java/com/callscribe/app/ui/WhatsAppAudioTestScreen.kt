package com.callscribe.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import com.callscribe.app.ui.theme.MotionOutlinedButton as OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.R
import com.callscribe.app.accessibility.CallAccessibilityService
import com.callscribe.app.accessibility.CallConsentCoordinator
import com.callscribe.app.data.AppSettings
import com.callscribe.app.recording.AudioSourceSupport
import com.callscribe.app.recording.MatrixOutcome
import com.callscribe.app.recording.MatrixSample
import com.callscribe.app.recording.RecordingService
import com.callscribe.app.recording.WhatsAppAudioTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WhatsAppAudioTestScreen(settings: AppSettings, onBack: () -> Unit) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val activity = LocalActivity.current
    val state by WhatsAppAudioTest.state.collectAsStateWithLifecycle()
    val connected by CallAccessibilityService.connected.collectAsStateWithLifecycle()
    val recording by RecordingService.isRecording.collectAsStateWithLifecycle()
    var permissions by remember { mutableStateOf(false) }
    var consent by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(settings.whatsAppAudioSetup) }
    var playing by remember { mutableStateOf<Int?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var listened by rememberSaveable(state.run?.timestamp) { mutableStateOf(emptyList<Int>()) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val playError = stringResource(R.string.test_play_error)
    val saveError = stringResource(R.string.action_save_failed)
    val startError = stringResource(R.string.matrix_start_failed)

    fun refreshPermissions() {
        permissions = (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            (Build.VERSION.SDK_INT >= 29 || ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED))
    }
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refreshPermissions() }

    fun stopPlayback() { player?.release(); player = null; playing = null }
    fun play(sample: MatrixSample) {
        if (playing == sample.index) { stopPlayback(); return }
        stopPlayback()
        val uri = sample.uri ?: return
        error = null
        val next = MediaPlayer()
        player = next
        playing = sample.index
        try {
            next.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            next.setDataSource(context, Uri.parse(uri))
            next.setOnPreparedListener { prepared ->
                if (player === prepared) runCatching { prepared.start() }.onFailure { error = playError; stopPlayback() }
            }
            next.setOnCompletionListener { completed ->
                if (player === completed) { listened = (listened + sample.index).distinct(); stopPlayback() }
            }
            next.setOnErrorListener { failed, _, _ ->
                if (player === failed) { error = playError; stopPlayback() }; true
            }
            next.prepareAsync()
        } catch (_: Exception) { error = playError; stopPlayback() }
    }

    BackHandler(onBack = onBack)
    DisposableEffect(Unit) { refreshPermissions(); onDispose { stopPlayback() } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshPermissions() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { stopPlayback() }
    LaunchedEffect(state.busy, recording) { if (state.busy || recording) stopPlayback() }

    Scaffold(topBar = { AppBar(stringResource(R.string.matrix_title), onBack) }) { padding ->
        AppList(padding) {
            item { AppCard {
                Text(stringResource(R.string.matrix_help))
                Text(stringResource(R.string.matrix_public_help), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.matrix_status, stringResource(when {
                    state.armed -> R.string.matrix_armed
                    state.running -> R.string.matrix_running_short
                    state.callApp != null -> R.string.matrix_wait_end
                    state.run != null -> R.string.matrix_review
                    else -> R.string.matrix_idle
                })), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                if (!connected) OutlinedButton(onClick = { openCallDetectionSettings(activity ?: context) }) {
                    Text(stringResource(R.string.open_accessibility))
                }
                if (!permissions) OutlinedButton(onClick = {
                    permissionRequest.launch(buildList {
                        add(Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT <= 28) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    }.toTypedArray())
                }) { Text(stringResource(R.string.matrix_allow_permissions)) }
                if (!state.busy) {
                    Text(stringResource(R.string.matrix_gain_help))
                    listOf(1, 2, 4).forEach { gain ->
                        OutlinedButton(onClick = { WhatsAppAudioTest.options(gain, state.manualSpeaker) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(if (state.gain == gain) R.string.matrix_gain_selected else R.string.matrix_gain, gain))
                        }
                    }
                    SettingsToggle(stringResource(R.string.matrix_manual_speaker), stringResource(R.string.matrix_manual_speaker_help), state.manualSpeaker) {
                        WhatsAppAudioTest.options(state.gain, it)
                    }
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(consent, role = Role.Checkbox, onValueChange = { consent = it }),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Checkbox(consent, onCheckedChange = null)
                        Text(stringResource(R.string.matrix_consent), Modifier.weight(1f))
                    }
                    PrimaryButton(stringResource(R.string.matrix_arm), enabled = connected && permissions && consent && !recording && !saving,
                        modifier = Modifier.fillMaxWidth(), onClick = {
                            stopPlayback()
                            try {
                                check(!CallConsentCoordinator.hasOngoingCall())
                                WhatsAppAudioTest.arm()
                                error = null
                            } catch (_: RuntimeException) { error = startError }
                        })
                } else if (state.armed || state.running) OutlinedButton(onClick = { WhatsAppAudioTest.cancel(context) }) { Text(stringResource(R.string.stop)) }
                state.error?.let { Text(matrixError(it), color = MaterialTheme.colorScheme.error) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            } }
            state.run?.let { run ->
                item { AppCard {
                    Text(stringResource(R.string.matrix_results), style = MaterialTheme.typography.titleMedium)
                    Text(run.relativePath)
                    Text(stringResource(R.string.matrix_results_help))
                    run.error?.let { Text(matrixError(it), color = MaterialTheme.colorScheme.error) }
                } }
                items(run.samples, key = { it.index }) { sample ->
                    AppCard {
                        Text(stringResource(AudioSourceSupport.label(sample.setup.source)), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(if (sample.setup.hints) R.string.matrix_hints_on else R.string.matrix_hints_off))
                        Text(stringResource(R.string.matrix_gain, sample.setup.gain))
                        Text(stringResource(when (sample.outcome) {
                            MatrixOutcome.PENDING -> R.string.test_not_tested
                            MatrixOutcome.RECORDING -> R.string.test_recording
                            MatrixOutcome.RECORDED -> R.string.matrix_recorded
                            MatrixOutcome.PARTIAL -> R.string.matrix_partial
                            MatrixOutcome.FAILED -> R.string.test_failed
                        }))
                        Text(stringResource(R.string.matrix_stats, String.format(locale, "%.1f", sample.rms), sample.peak,
                            String.format(locale, "%.1f", sample.durationMs / 1000.0)), style = MaterialTheme.typography.bodySmall)
                        sample.error?.let { Text(matrixError(it), style = MaterialTheme.typography.bodySmall) }
                        val playable = sample.uri != null && sample.outcome in setOf(MatrixOutcome.RECORDED, MatrixOutcome.PARTIAL)
                        val playLabel = stringResource(if (playing == sample.index) R.string.test_stop_description else R.string.test_play_description, sample.fileName)
                        OutlinedButton(onClick = { play(sample) }, enabled = playable && !state.busy && !recording,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = playLabel }) {
                            Text(stringResource(if (playing == sample.index) R.string.test_stop_playback else R.string.play_audio))
                        }
                        if (selected == sample.setup) Text(stringResource(R.string.test_saved_source))
                        val useLabel = stringResource(R.string.matrix_use_setup_description, sample.fileName)
                        OutlinedButton(enabled = playable && sample.index in listened && !state.busy && !recording && !saving,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = useLabel }, onClick = {
                                saving = true
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { settings.whatsAppAudioSetup = sample.setup }
                                        selected = sample.setup
                                    } catch (_: Exception) { error = saveError }
                                    finally { saving = false }
                                }
                            }) { Text(stringResource(R.string.matrix_use_setup)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun matrixError(code: String): String = stringResource(when (code) {
    "START_FAILED" -> R.string.matrix_start_failed
    "CAPTURE_FAILED" -> R.string.audio_test_error
    "EXPORT_FAILED" -> R.string.matrix_export_failed
    "SPEAKER_FAILED" -> R.string.matrix_speaker_failed
    else -> R.string.matrix_partial
})
