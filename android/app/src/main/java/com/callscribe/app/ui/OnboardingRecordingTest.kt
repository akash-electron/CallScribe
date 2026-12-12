package com.callscribe.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import com.callscribe.app.ui.theme.MotionButton as Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.R
import com.callscribe.app.recording.MicTestPhase
import com.callscribe.app.recording.MicTestState
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.recording.OnboardingMicTest
import com.callscribe.app.recording.RecordingService

@Composable
fun OnboardingRecordingTest() {
    val context = LocalContext.current
    val test = remember { OnboardingMicTest(context.applicationContext) }
    val state by test.state.collectAsStateWithLifecycle()
    val callRecording by RecordingService.isRecording.collectAsStateWithLifecycle()
    var micGranted by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { test.stop() }
    DisposableEffect(test) { onDispose { test.close() } }
    OnboardingRecordingTestContent(state, micGranted, callRecording, onStart = test::start)
}

@Composable
internal fun OnboardingRecordingTestContent(state: MicTestState = MicTestState(), micGranted: Boolean = true,
                                           callRecording: Boolean = false, onStart: () -> Unit = {}) {
    val level by animateFloatAsState(state.level, label = "microphone level")
    val levelLabel = stringResource(R.string.setup_test_level)
    Column(Modifier.widthIn(max = 600.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Text(stringResource(R.string.setup_test_title), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.setup_test_intro))
        GroupCard {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(if (state.phase == MicTestPhase.PLAYING) AppIcons.GraphicEq else AppIcons.Mic,
                    null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
                Text(when (state.phase) {
                    MicTestPhase.IDLE -> stringResource(R.string.setup_test_ready)
                    MicTestPhase.STARTING -> stringResource(R.string.setup_test_starting)
                    MicTestPhase.RECORDING -> stringResource(R.string.setup_test_recording, state.secondsLeft)
                    MicTestPhase.PLAYING -> stringResource(R.string.setup_test_playing)
                    MicTestPhase.FINISHED -> stringResource(R.string.setup_test_finished)
                    MicTestPhase.FAILED -> stringResource(R.string.setup_test_failed)
                    MicTestPhase.INTERRUPTED -> stringResource(R.string.setup_test_interrupted)
                }, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Text(levelLabel, style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { level }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = levelLabel })
                Button(onClick = onStart, enabled = micGranted && !state.busy && !callRecording,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(if (state.phase == MicTestPhase.IDLE) R.string.setup_test_record else R.string.setup_test_again))
                }
                if (!micGranted) Text(stringResource(R.string.setup_test_mic_missing), color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (callRecording) Text(stringResource(R.string.setup_test_busy), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(stringResource(R.string.setup_test_limits), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
