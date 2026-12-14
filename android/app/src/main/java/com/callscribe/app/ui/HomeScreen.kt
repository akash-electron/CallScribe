package com.callscribe.app.ui

import android.os.SystemClock
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.Checkbox
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import com.callscribe.app.ui.theme.MotionIconButton as IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import com.callscribe.app.ui.theme.MotionFilterChip as FilterChip
import com.callscribe.app.ui.theme.MotionTextButton as TextButton
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.BluetoothAudio
import androidx.compose.material.icons.outlined.SpeakerPhone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import com.callscribe.app.R
import com.callscribe.app.core.ActiveCall
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioDeviceLabels
import com.callscribe.app.core.CallSection
import com.callscribe.app.core.CallSections
import com.callscribe.app.core.formatCallDuration
import com.callscribe.app.core.recordingLevelHeight
import com.callscribe.app.data.Recording
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppMotion
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.AppRadii
import com.callscribe.app.ui.theme.LocalBrandColors
import com.callscribe.app.ui.theme.listItemFadeIn
import com.callscribe.app.ui.theme.appAnimateContentSize
import com.callscribe.app.ui.theme.LocalMotionEnabled
import com.callscribe.app.ui.theme.tapScale
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    recordings: List<Recording>, isRecording: Boolean, activeCall: ActiveCall?,
    loading: Boolean = false, failed: Boolean = false,
    onRecord: () -> Unit, onStop: () -> Unit, onOpen: (String) -> Unit,
    onSettings: () -> Unit, onTestAudio: () -> Unit, onRetry: () -> Unit,
    onDiscard: () -> Unit = {}, onHome: () -> Unit = {}, onCalls: () -> Unit = {}, callsOnly: Boolean = false,
    detectedApps: Set<CallApp> = emptySet(), levels: List<Float> = emptyList(), waitingForWifi: Set<String> = emptySet(),
    onDeleteCalls: (List<Recording>) -> Unit = {}, autoRecordStatus: @Composable () -> Unit = {}
) {
    var section by rememberSaveable { mutableStateOf(CallSection.PHONE) }
    var phoneQuery by rememberSaveable { mutableStateOf("") }
    var voipQuery by rememberSaveable { mutableStateOf("") }
    var appFilter by rememberSaveable { mutableStateOf<CallApp?>(null) }
    val motion = LocalMotionEnabled.current
    val query = if (section == CallSection.PHONE) phoneQuery else voipQuery
    var elapsed by remember(activeCall) { mutableLongStateOf(activeCall?.elapsedAt(SystemClock.elapsedRealtime()) ?: 0) }
    LaunchedEffect(isRecording, activeCall) {
        while (isRecording && activeCall != null) {
            elapsed = activeCall.elapsedAt(SystemClock.elapsedRealtime())
            delay(1_000)
        }
    }
    val finishedCalls = recordings.filterNot { it.id == activeCall?.id }
    fun filtered(target: CallSection) = CallSections.filter(finishedCalls, target,
        if (target == CallSection.PHONE) phoneQuery else voipQuery)
        .filter { target != CallSection.WHATSAPP || appFilter == null || it.callApp == appFilter?.name }
    var selection by remember(section, query, appFilter, callsOnly) { mutableStateOf(CallSelection()) }
    var confirm by remember(selection) { mutableStateOf(false) }
    val selected = if (selection.ids.isEmpty()) emptyList() else selection.targets(filtered(section), activeCall?.id)
    val selecting = selected.isNotEmpty()
    BackHandler(selecting) { selection = CallSelection() }
    if (selecting && confirm) MotionAlertDialog(onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.bulk_title, selected.size)) },
        text = { Text(stringResource(R.string.bulk_body)) },
        confirmButton = { TextButton(onClick = { onDeleteCalls(selected); selection = CallSelection() }) { Text(stringResource(R.string.call_delete)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.call_cancel)) } })
    Scaffold(topBar = {
        if (!selecting) AppBar() else AppBar(stringResource(R.string.bulk_count, selected.size), { selection = CallSelection() }) {
            TextButton(onClick = { selection = CallSelection.all(filtered(section), activeCall?.id) }) { Text(stringResource(R.string.bulk_all)) }
            TextButton(onClick = { confirm = true }) { Text(stringResource(R.string.call_delete)) }
        }
    }, bottomBar = {
        AppBottomBar(if (callsOnly) AppTab.CALLS else AppTab.HOME) { tab ->
            when (tab) { AppTab.HOME -> onHome(); AppTab.CALLS -> onCalls(); AppTab.SETTINGS -> onSettings() }
        }
    }) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
        val compactHeight = callsOnly && maxHeight < 480.dp
        Column(Modifier.fillMaxSize().then(if (compactHeight) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
            if (callsOnly && !selecting) Column(Modifier.widthIn(max = AppSpacing.contentWidth).fillMaxWidth().align(Alignment.CenterHorizontally)
                .padding(horizontal = AppSpacing.page).padding(top = AppSpacing.small, bottom = AppSpacing.medium)) {
                Text(stringResource(R.string.calls), style = MaterialTheme.typography.headlineSmall)
                PrimaryTabRow(selectedTabIndex = section.ordinal,
                    modifier = Modifier.padding(top = AppSpacing.small, bottom = AppSpacing.medium),
                    containerColor = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.primary,
                    indicator = { TabRowDefaults.PrimaryIndicator(
                        Modifier.tabIndicatorOffset(section.ordinal, matchContentSize = true), width = androidx.compose.ui.unit.Dp.Unspecified) }) {
                    CallSection.entries.forEach { target -> Tab(selected = section == target, onClick = { section = target },
                        modifier = Modifier.heightIn(min = AppSpacing.touchTarget),
                        selectedContentColor = MaterialTheme.colorScheme.primary,
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        text = { Text(stringResource(if (target == CallSection.PHONE) R.string.calls_phone else R.string.calls_whatsapp)) }) }
                }
                ExpandSearch {
                    TextField(query, { if (section == CallSection.PHONE) phoneQuery = it else voipQuery = it },
                        Modifier.fillMaxWidth().heightIn(min = AppSpacing.action), singleLine = true,
                        placeholder = { Text(stringResource(if (LocalDensity.current.fontScale > 1.3f) R.string.polish_search_calls else R.string.calls_search), maxLines = 1) },
                        shape = RoundedCornerShape(AppRadii.large),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent),
                        leadingIcon = { Icon(Icons.Outlined.Search, stringResource(R.string.calls_search)) },
                        trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = {
                            if (section == CallSection.PHONE) phoneQuery = "" else voipQuery = ""
                        }) { Icon(AppIcons.Close, stringResource(R.string.polish_clear_search)) } }) else null)
                }
                if (section == CallSection.WHATSAPP && CallSections.filter(finishedCalls, section, "").isNotEmpty()) {
                    LazyRow(Modifier.fillMaxWidth().padding(top = AppSpacing.medium), horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                        item { FilterChip(appFilter == null, { appFilter = null }, { Text(stringResource(R.string.polish_filter_all)) }, Modifier.heightIn(min = AppSpacing.touchTarget)) }
                        items(CallApp.entries.filter { it != CallApp.PHONE }) { app ->
                            FilterChip(appFilter == app, { appFilter = app }, { Text(callAppLabel(app)) }, Modifier.heightIn(min = AppSpacing.touchTarget))
                        }
                    }
                    Text(stringResource(R.string.calls_voip_help), Modifier.padding(top = AppSpacing.small), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Crossfade(section, if (compactHeight) Modifier.height(360.dp) else Modifier.weight(1f),
                animationSpec = tween(if (motion) AppMotion.standard else 0, easing = AppMotion.emphasized), label = "call section") { shownSection ->
            val sectionCalls = CallSections.filter(finishedCalls, shownSection, "")
            val visibleCalls = if (callsOnly) filtered(shownSection)
                else finishedCalls.sortedByDescending { it.createdAt }.take(10)
            if (callsOnly && !loading && !failed && visibleCalls.isEmpty()) {
                CallsEmptyState(shownSection, filtered = sectionCalls.isNotEmpty())
            } else {
            AppList(PaddingValues(), spacing = 0.dp) {
            if (!callsOnly) item { Column(Modifier.padding(bottom = AppSpacing.medium), verticalArrangement = Arrangement.spacedBy(AppSpacing.medium)) { autoRecordStatus() } }
            if (!callsOnly) item { RecordingStatusCard(isRecording, activeCall, elapsed, onRecord, onStop, onDiscard, detectedApps, levels) }
            if (!callsOnly && finishedCalls.isNotEmpty()) item { QuickCallStats(finishedCalls) }
            if (!callsOnly) item {
                Column(Modifier.padding(top = AppSpacing.large, bottom = AppSpacing.small)) {
                    SectionTitle(stringResource(R.string.recent_calls))
                }
            }
            when {
                loading -> item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.loading_calls), Modifier.padding(start = AppSpacing.medium))
                } }
                failed -> item { MessageState(AppIcons.Error, stringResource(R.string.calls_load_error), stringResource(R.string.retry), onRetry, error = true) }
                visibleCalls.isEmpty() -> item { MessageState(AppIcons.Call, stringResource(R.string.empty_help)) }
                else -> {
                    CallSections.groups(visibleCalls).forEach { (date, calls) ->
                    item(key = "date-$date") {
                        val today = java.time.LocalDate.now()
                        Text(when (date) {
                            today -> stringResource(R.string.calls_today)
                            today.minusDays(1) -> stringResource(R.string.yesterday)
                            else -> date.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
                                .withLocale(java.util.Locale.forLanguageTag(LocalAppLanguage.current)))
                        }, Modifier.padding(top = AppSpacing.medium, bottom = AppSpacing.small), style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(calls, key = { it.id }) { recording ->
                        val index = calls.indexOf(recording)
                        // Each row stays lazy while adjacent rows read visually as one group.
                        val shape = RoundedCornerShape(
                            topStart = if (index == 0) AppRadii.group else 0.dp,
                            topEnd = if (index == 0) AppRadii.group else 0.dp,
                            bottomStart = if (index == calls.lastIndex) AppRadii.group else 0.dp,
                            bottomEnd = if (index == calls.lastIndex) AppRadii.group else 0.dp)
                        val toggle = { selection = selection.toggle(recording.id, activeCall?.id) }
                        RecordingRow(recording, { if (selecting) toggle() else onOpen(it) }, recording.id in waitingForWifi,
                            shape, index == 0, index, if (selecting) recording.id in selection.ids else null,
                            if (callsOnly) toggle else null)
                    }
                    }
                }
            }
        } } }
        }
        }
    }
}

@Composable
private fun CallsEmptyState(section: CallSection, filtered: Boolean) {
    Box(Modifier.fillMaxSize().padding(horizontal = AppSpacing.page), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = AppSpacing.contentWidth).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(vertical = AppSpacing.large), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AppSpacing.medium)) {
            Box(Modifier.size(88.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(if (section == CallSection.PHONE) AppIcons.Call else AppIcons.Chat, null,
                    Modifier.size(AppSpacing.illustration), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Text(stringResource(if (filtered) R.string.calls_empty_search_title else R.string.calls_empty_title),
                Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Text(stringResource(when {
                filtered -> R.string.calls_empty_search_help
                section == CallSection.PHONE -> R.string.calls_empty_phone_help
                else -> R.string.calls_empty_whatsapp_help
            }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun QuickCallStats(recordings: List<Recording>) {
    val stats = listOf(R.string.calls_stat_total to recordings.size.toString(),
        R.string.calls_stat_duration to formatCallDuration(recordings.sumOf { it.durationMs }),
        R.string.calls_stat_notes to recordings.count { !it.summary.isNullOrBlank() }.toString())
    FlowRow(Modifier.padding(top = AppSpacing.medium), horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium),
        verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
        stats.forEach { (label, value) -> Column(Modifier.padding(end = AppSpacing.medium)) {
            Text(value, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } }
    }
}

@Composable
internal fun RecordingStatusCard(isRecording: Boolean, call: ActiveCall?, elapsedMs: Long, onRecord: () -> Unit, onStop: () -> Unit,
                                 onDiscard: () -> Unit = {}, detectedApps: Set<CallApp> = emptySet(), levels: List<Float> = emptyList()) {
    val brand = LocalBrandColors.current
    Surface(shape = RoundedCornerShape(AppRadii.recording), color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(hairlineWidth(), brand.recordingBorder), modifier = Modifier.fillMaxWidth().listItemFadeIn().appAnimateContentSize()) {
        Column(Modifier.background(Brush.linearGradient(listOf(brand.recordingStart, MaterialTheme.colorScheme.surfaceContainerLow)))
            .padding(AppSpacing.medium)) {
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
                     TextButton(onDiscard, Modifier.weight(1f).heightIn(min = AppSpacing.touchTarget)) {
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
                            shape: RoundedCornerShape = RoundedCornerShape(AppRadii.group), first: Boolean = true, index: Int = 0,
                            checked: Boolean? = null, onLongClick: (() -> Unit)? = null) {
    val largeText = LocalDensity.current.fontScale > 1.3f
    val caller: @Composable () -> Unit = {
        Text(callerLabel(recording.displayCaller), style = MaterialTheme.typography.titleMedium)
        recording.secondaryCallerNumber?.let { number ->
            Text(number, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(stringResource(R.string.call_metadata, recordingAppLabel(recording.callApp), relativeCallDate(recording.createdAt)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        AudioDeviceRow(recording)
    }
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(hairlineWidth(), MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().listItemFadeIn(index).tapScale().clip(shape).combinedClickable(
            role = Role.Button, onLongClick = onLongClick, onClick = { onOpen(recording.id) })) {
        if (largeText) Column(Modifier.padding(AppSpacing.medium), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
            if (checked != null) Checkbox(checked, null) else CallAppBadge(recording.callApp)
            caller()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                Text(formatCallDuration(recording.durationMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                RecordingStatusChip(recording, waiting)
            }
        } else Row(Modifier.heightIn(min = AppSpacing.touchTarget).padding(horizontal = AppSpacing.rowInset, vertical = AppSpacing.rowGap), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppSpacing.rowGap)) {
            if (checked != null) Checkbox(checked, null) else CallAppBadge(recording.callApp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AppSpacing.tiny)) {
                caller()
            }
            Column(Modifier.widthIn(max = 112.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(AppSpacing.tiny)) {
                Text(formatCallDuration(recording.durationMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                RecordingStatusChip(recording, waiting)
            }
        }
    }
}

@Composable
internal fun AudioDeviceRow(recording: Recording) {
    val device = recording.routeTimeline.lastOrNull()
    val label = if (device == null) stringResource(R.string.route_unknown) else
        AudioDeviceLabels.label(device.route, device.deviceName, device.usb, LocalAppLanguage.current)
    Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.tiny), verticalAlignment = Alignment.CenterVertically) {
        Icon(when (device?.route) {
            AudioRoute.BLUETOOTH -> Icons.Outlined.BluetoothAudio
            AudioRoute.WIRED_HEADSET -> Icons.Outlined.Headphones
            AudioRoute.SPEAKER -> Icons.Outlined.SpeakerPhone
            else -> AppIcons.Call
        }, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
