package com.callscribe.app.ui

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import com.callscribe.app.R
import com.callscribe.app.core.ActiveCall
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.formatCallDuration
import com.callscribe.app.core.recordingLevelHeight
import com.callscribe.app.data.Recording
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppMotion
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.AppRadii
import com.callscribe.app.ui.theme.LocalBrandColors
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    recordings: List<Recording>, isRecording: Boolean, activeCall: ActiveCall?,
    loading: Boolean = false, failed: Boolean = false,
    onRecord: () -> Unit, onStop: () -> Unit, onOpen: (String) -> Unit,
    onSettings: () -> Unit, onTestAudio: () -> Unit, onRetry: () -> Unit,
    onDiscard: () -> Unit = {}, onHome: () -> Unit = {}, onCalls: () -> Unit = {}, callsOnly: Boolean = false,
    detectedApps: Set<CallApp> = emptySet(), levels: List<Float> = emptyList(), waitingForWifi: Set<String> = emptySet(),
    autoRecordStatus: @Composable () -> Unit = {}
) {
    var elapsed by remember(activeCall) { mutableLongStateOf(activeCall?.elapsedAt(SystemClock.elapsedRealtime()) ?: 0) }
    LaunchedEffect(isRecording, activeCall) {
        while (isRecording && activeCall != null) {
            elapsed = activeCall.elapsedAt(SystemClock.elapsedRealtime())
            delay(1_000)
        }
    }
    val finishedCalls = recordings.filterNot { isRecording && it.id == activeCall?.id }
    Scaffold(topBar = { AppBar(actions = {
        IconButton(onClick = onSettings, modifier = Modifier.size(AppSpacing.touchTarget)) {
            Icon(AppIcons.Settings, stringResource(R.string.settings))
        }
    }) }, bottomBar = {
        AppBottomBar(if (callsOnly) AppTab.CALLS else AppTab.HOME) { tab ->
            when (tab) { AppTab.HOME -> onHome(); AppTab.CALLS -> onCalls(); AppTab.SETTINGS -> onSettings() }
        }
    }) { padding ->
        AppList(padding, spacing = 0.dp) {
            if (!callsOnly) item { Column(Modifier.padding(bottom = AppSpacing.medium)) { autoRecordStatus() } }
            if (!callsOnly) item { RecordingStatusCard(isRecording, activeCall, elapsed, onRecord, onStop, onDiscard, detectedApps, levels) }
            item {
                Column(Modifier.padding(top = if (callsOnly) AppSpacing.small else AppSpacing.large, bottom = AppSpacing.small)) {
                    if (callsOnly) Text(stringResource(R.string.calls), style = MaterialTheme.typography.headlineSmall)
                    else SectionTitle(stringResource(R.string.recent_calls))
                }
            }
            when {
                loading -> item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.loading_calls), Modifier.padding(start = AppSpacing.medium))
                } }
                failed -> item { MessageState(AppIcons.Error, stringResource(R.string.calls_load_error), stringResource(R.string.retry), onRetry, error = true) }
                finishedCalls.isEmpty() -> item { MessageState(AppIcons.Call, stringResource(R.string.empty_help),
                    if (isRecording) null else stringResource(R.string.record_start), onRecord) }
                else -> {
                    val calls = if (callsOnly) finishedCalls else finishedCalls.take(10)
                    items(calls, key = { it.id }) { recording ->
                        val index = calls.indexOf(recording)
                        // Each row stays lazy while adjacent rows read visually as one group.
                        val shape = RoundedCornerShape(
                            topStart = if (index == 0) AppRadii.group else 0.dp,
                            topEnd = if (index == 0) AppRadii.group else 0.dp,
                            bottomStart = if (index == calls.lastIndex) AppRadii.group else 0.dp,
                            bottomEnd = if (index == calls.lastIndex) AppRadii.group else 0.dp)
                        RecordingRow(recording, onOpen, recording.id in waitingForWifi, shape, index == 0)
                    }
                }
            }
        }
    }
}

@Composable
internal fun RecordingStatusCard(isRecording: Boolean, call: ActiveCall?, elapsedMs: Long, onRecord: () -> Unit, onStop: () -> Unit,
                                 onDiscard: () -> Unit = {}, detectedApps: Set<CallApp> = emptySet(), levels: List<Float> = emptyList()) {
    val brand = LocalBrandColors.current
    Surface(shape = RoundedCornerShape(AppRadii.recording), color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(hairlineWidth(), brand.recordingBorder), modifier = Modifier.fillMaxWidth().animateContentSize(tween(AppMotion.standard))) {
        Column(Modifier.background(Brush.linearGradient(listOf(brand.recordingStart, MaterialTheme.colorScheme.surfaceContainerLow)))
            .padding(18.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.small), verticalAlignment = Alignment.CenterVertically) {
                if (isRecording) Box(Modifier.size(17.dp).background(brand.recordingDot.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(9.dp).background(brand.recordingDot, CircleShape))
                } else Icon(AppIcons.CheckCircle, null, Modifier.size(AppSpacing.iconSmall), tint = brand.success)
                Text(if (isRecording) stringResource(R.string.recording_app, recordingAppLabel(call?.callApp)) else stringResource(R.string.ready_record),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (isRecording) {
                Text(call?.callerLabel?.let { callerLabel(it) } ?: stringResource(R.string.manual_recording),
                    Modifier.padding(top = AppSpacing.small), style = MaterialTheme.typography.titleLarge)
                call?.callerNumber?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(formatCallDuration(elapsedMs), style = MaterialTheme.typography.displayMedium.copy(
                    fontSize = 40.sp, lineHeight = 48.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum", letterSpacing = (-1).sp))
                call?.route?.let { LiveAudioRouteChip(it) }
                RecordingLevels(levels, Modifier.padding(top = AppSpacing.rowGap, bottom = AppSpacing.medium))
                Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.rowGap)) {
                    PrimaryButton(stringResource(R.string.stop), onStop, Modifier.weight(1f), icon = AppIcons.Stop, compact = true)
                    Button(onDiscard, Modifier.weight(1f).heightIn(min = AppSpacing.touchTarget), shape = RoundedCornerShape(AppSpacing.rowInset),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, contentColor = MaterialTheme.colorScheme.onSurface)) {
                        Text(stringResource(R.string.dont_save), style = MaterialTheme.typography.titleSmall)
                    }
                }
            } else {
                Text(stringResource(R.string.recording_ready_help), Modifier.padding(top = AppSpacing.rowGap),
                    style = MaterialTheme.typography.titleLarge)
                val appNames = detectedApps.map { callAppLabel(it) }
                Text(if (detectedApps.isEmpty()) stringResource(R.string.no_detected_apps)
                    else stringResource(R.string.detected_apps, appNames.joinToString()),
                    Modifier.padding(top = AppSpacing.small, bottom = AppSpacing.large), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                PrimaryButton(stringResource(R.string.record_start), onRecord, Modifier.fillMaxWidth(), icon = AppIcons.Mic)
            }
        }
    }
}

@Composable
internal fun LiveAudioRouteChip(route: AudioRoute) {
    Surface(shape = RoundedCornerShape(AppRadii.pill), color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.padding(top = AppSpacing.small).semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(stringResource(R.string.live_audio_route, audioRouteLabel(route)),
            Modifier.padding(horizontal = AppSpacing.rowInset, vertical = AppSpacing.small), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun audioRouteLabel(route: AudioRoute): String = stringResource(when (route) {
    AudioRoute.EARPIECE -> R.string.route_earpiece
    AudioRoute.SPEAKER -> R.string.route_speaker
    AudioRoute.BLUETOOTH, AudioRoute.WIRED_HEADSET -> R.string.route_earbuds
    AudioRoute.UNKNOWN -> R.string.route_unknown
})

@Composable
internal fun RecordingLevels(levels: List<Float>, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.setup_test_level)
    val color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
    val values = List((20 - levels.size).coerceAtLeast(0)) { 0f } + levels.takeLast(20)
    val heights = values.map { level ->
        animateFloatAsState(recordingLevelHeight(level), tween(AppMotion.quick), label = "live microphone bar")
    }
    Canvas(modifier.fillMaxWidth().height(26.dp).semantics { contentDescription = label }) {
        val bar = 4.dp.toPx()
        val gap = 3.dp.toPx()
        heights.forEachIndexed { index, height ->
            val h = size.height * height.value
            drawRoundRect(color, Offset(index * (bar + gap), size.height - h), Size(bar, h), CornerRadius(bar / 2))
        }
    }
}

@Composable
internal fun RecordingRow(recording: Recording, onOpen: (String) -> Unit = {}, waiting: Boolean = false,
                           shape: RoundedCornerShape = RoundedCornerShape(AppRadii.group), first: Boolean = true) {
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(hairlineWidth(), MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clip(shape).clickable(role = Role.Button, onClick = { onOpen(recording.id) })) {
        Row(Modifier.heightIn(min = AppSpacing.touchTarget).padding(horizontal = AppSpacing.rowInset, vertical = AppSpacing.rowGap), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.rowGap)) {
            CallAppBadge(recording.callApp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AppSpacing.tiny)) {
                Text(callerLabel(recording.displayCaller), style = MaterialTheme.typography.titleMedium)
                recording.secondaryCallerNumber?.let { number ->
                    Text(number, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(stringResource(R.string.call_metadata, recordingAppLabel(recording.callApp), relativeCallDate(recording.createdAt)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.weight(0.8f), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(AppSpacing.tiny)) {
                Text(formatCallDuration(recording.durationMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                RecordingStatusChip(recording, waiting)
            }
        }
    }
}
