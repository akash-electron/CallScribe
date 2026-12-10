package com.callscribe.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhoneInTalk
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.callscribe.app.data.AppSettings
import com.callscribe.app.core.AudioSources
import com.callscribe.app.core.CallType
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStatus
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.recording.RecordingService
import com.callscribe.app.ui.TestAudioScreen
import com.callscribe.app.ui.ShizukuSettingsCard
import com.callscribe.app.ui.ShizukuSetupScreen
import com.callscribe.app.ui.theme.CallScribeTheme
import com.callscribe.app.upload.NotePollWorker
import com.callscribe.app.upload.UploadWorker
import java.text.DateFormat
import java.util.Date
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CallScribeTheme { CallScribeApp() } }
    }
}

private enum class Screen { HOME, DETAIL, SETTINGS, TEST_AUDIO, SHIZUKU_SETUP }

@Composable
private fun CallScribeApp() {
    val context = LocalContext.current
    val settings = remember { AppSettings(context) }
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    val store = remember { RecordingStore(context) }
    val recordings = remember(refresh) { store.all() }
    var onboarding by remember { mutableStateOf(!settings.onboardingComplete) }
    val isRecording by RecordingService.isRecording.collectAsStateWithLifecycle()
    LaunchedEffect(screen, isRecording) { refresh++ }
    BackHandler(enabled = screen != Screen.HOME) { screen = if (screen == Screen.DETAIL || screen == Screen.SETTINGS) Screen.HOME else Screen.SETTINGS }

    if (onboarding) {
        OnboardingScreen(
            onDone = { settings.onboardingComplete = true; onboarding = false },
            onRefresh = { refresh++ }
        )
        return
    }

    when (screen) {
        Screen.HOME -> HomeScreen(
            recordings = recordings,
            onRecord = {
                val intent = Intent(context, RecordingService::class.java)
                    .setAction(RecordingService.ACTION_START)
                    .putExtra(RecordingService.EXTRA_SOURCE, settings.audioSource)
                    .putExtra(RecordingService.EXTRA_AUTO_SPEAKER, settings.autoSpeaker)
                    .putExtra(RecordingService.EXTRA_CALL_TYPE, settings.testCallType.name)
                ContextCompat.startForegroundService(context, intent)
                refresh++
            },
            onStop = {
                context.startService(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_STOP))
                refresh++
            },
            onOpen = { id -> selectedId = id; screen = Screen.DETAIL },
            onSettings = { screen = Screen.SETTINGS },
            onTestAudio = { screen = Screen.TEST_AUDIO },
            isRecording = isRecording
        )
        Screen.DETAIL -> DetailScreen(
            recording = recordings.firstOrNull { it.id == selectedId },
            onBack = { screen = Screen.HOME },
            onShare = { recording -> shareRecording(context, recording) },
            onSend = { recording ->
                if (settings.desktopAddress.isBlank()) {
                    Toast.makeText(context, "Add the desktop address in Settings first", Toast.LENGTH_SHORT).show()
                    screen = Screen.SETTINGS
                } else {
                    enqueueSummary(context, recording, settings)
                    refresh++
                }
            }
        )
        Screen.SETTINGS -> SettingsScreen(
            settings = settings,
            onBack = { screen = Screen.HOME },
            onOpenAudioTest = { screen = Screen.TEST_AUDIO },
            onShizukuSetup = { screen = Screen.SHIZUKU_SETUP },
            onDone = { refresh++ }
        )
        Screen.TEST_AUDIO -> TestAudioScreen(
            settings = settings,
            onShizukuSetup = { screen = Screen.SHIZUKU_SETUP },
            onBack = { screen = Screen.SETTINGS }
        )
        Screen.SHIZUKU_SETUP -> ShizukuSetupScreen(onBack = { screen = Screen.SETTINGS }, onTest = { screen = Screen.TEST_AUDIO })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(
    recordings: List<Recording>,
    onRecord: () -> Unit,
    onStop: () -> Unit,
    onOpen: (String) -> Unit,
    onSettings: () -> Unit,
    onTestAudio: () -> Unit,
    isRecording: Boolean
) {
    Scaffold(
        topBar = {
                TopAppBar(
                title = { Text("CallScribe", fontWeight = FontWeight.Bold) },
                actions = { IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                StatusCard(isRecording, onRecord, onStop)
            }
            item {
                OutlinedButton(onClick = onTestAudio, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
                    Icon(Icons.Outlined.GraphicEq, null)
                    Spacer(Modifier.size(10.dp))
                    Text("Test audio sources")
                }
            }
            item {
                Text("Your recordings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            if (recordings.isEmpty()) {
                item { EmptyState() }
            } else {
                items(recordings, key = { it.id }) { recording -> RecordingRow(recording, onOpen) }
            }
        }
    }
}

@Composable
private fun StatusCard(isRecording: Boolean, onRecord: () -> Unit, onStop: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = MaterialTheme.shapes.medium, color = if (isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) {
                    Icon(if (isRecording) Icons.Outlined.Stop else Icons.Outlined.Mic, null, Modifier.padding(10.dp), tint = Color.White)
                }
                Spacer(Modifier.size(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (isRecording) "Recording now" else "Ready to record", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(if (isRecording) "Tap stop when the call is over" else "Auto-detect WhatsApp and phone calls", style = MaterialTheme.typography.bodyMedium)
                }
            }
            Button(onClick = if (isRecording) onStop else onRecord, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
                Icon(if (isRecording) Icons.Outlined.Stop else Icons.Outlined.RecordVoiceOver, null)
                Spacer(Modifier.size(8.dp))
                Text(if (isRecording) "Stop recording" else "Start recording")
            }
            if (!isRecording) Text("Test audio sources to check whether this phone captures both sides with speaker off.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EmptyState() {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.PhoneInTalk, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            Text("No recordings yet", fontWeight = FontWeight.SemiBold)
            Text("Your saved calls will appear here.", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun RecordingRow(recording: Recording, onOpen: (String) -> Unit) {
    Card(onClick = { onOpen(recording.id) }, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
                Icon(Icons.Outlined.RecordVoiceOver, null, Modifier.padding(9.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(recording.createdAt)), fontWeight = FontWeight.SemiBold)
                Text(formatDuration(recording.durationMs), style = MaterialTheme.typography.bodySmall)
            }
            StatusPill(recording.status)
            Icon(Icons.Outlined.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StatusPill(status: RecordingStatus) {
    val label = status.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }
    Text(label, style = MaterialTheme.typography.labelSmall, color = when (status) {
        RecordingStatus.SUMMARIZED -> MaterialTheme.colorScheme.primary
        RecordingStatus.FAILED -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailScreen(
    recording: Recording?,
    onBack: () -> Unit,
    onShare: (Recording) -> Unit,
    onSend: (Recording) -> Unit
) {
    Scaffold(topBar = {
        TopAppBar(title = { Text("Recording details") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back") } })
    }) { padding ->
        if (recording == null) return@Scaffold
        Column(Modifier.fillMaxSize().padding(padding).padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(DateFormat.getDateTimeInstance(DateFormat.FULL, DateFormat.SHORT).format(Date(recording.createdAt)), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("${formatDuration(recording.durationMs)} · ${recording.status.name.lowercase().replace('_', ' ')}", style = MaterialTheme.typography.bodyMedium)
                }
                IconButton(onClick = { onShare(recording) }) { Icon(Icons.Outlined.Share, "Share audio") }
            }
            HorizontalDivider()
            Text("${recording.callType.label} · ${AudioSources.name(recording.source)}", style = MaterialTheme.typography.bodyMedium)
            recording.captureNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            recording.fallbackReason?.let { Text("Audio fallback: $it", style = MaterialTheme.typography.bodyMedium) }
            recording.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (recording.status != RecordingStatus.SUMMARIZED) {
                Button(
                    onClick = { onSend(recording) },
                    enabled = recording.status != RecordingStatus.UPLOADING,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.PlayArrow, null)
                    Spacer(Modifier.size(8.dp))
                    Text(if (recording.status == RecordingStatus.UPLOADING) "Waiting for desktop…" else "Send for summary")
                }
            }
            if (recording.summary != null) {
                Text("Summary", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(recording.summary)
            }
            if (recording.transcript != null) {
                Text("Transcript", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(recording.transcript!!)
            }
            if (recording.summary == null && recording.transcript == null) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Text("Enter the desktop address in Settings, then send this recording for a summary.", Modifier.padding(16.dp))
                }
            }
        }
    }
}

@Composable
private fun OnboardingScreen(onDone: () -> Unit, onRefresh: () -> Unit) {
    val context = LocalContext.current
    var micGranted by remember { mutableStateOf(hasPermission(context, Manifest.permission.RECORD_AUDIO)) }
    var phoneGranted by remember { mutableStateOf(hasPermission(context, Manifest.permission.READ_PHONE_STATE)) }
    var notificationGranted by remember { mutableStateOf(Build.VERSION.SDK_INT < 33 || hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        micGranted = result[Manifest.permission.RECORD_AUDIO] == true || hasPermission(context, Manifest.permission.RECORD_AUDIO)
        phoneGranted = result[Manifest.permission.READ_PHONE_STATE] == true || hasPermission(context, Manifest.permission.READ_PHONE_STATE)
        notificationGranted = Build.VERSION.SDK_INT < 33 || result[Manifest.permission.POST_NOTIFICATIONS] == true || hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)
    }
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Spacer(Modifier.height(24.dp))
            Icon(Icons.Outlined.RecordVoiceOver, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
            Text("Set up CallScribe", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("A private call recorder for your phone. These permissions let it detect calls and save audio locally.")
            PermissionRow("Microphone", "Required to record audio", micGranted)
            PermissionRow("Phone state", "Detect normal phone calls", phoneGranted)
            PermissionRow("Notifications", "Show recording status", notificationGranted)
            Button(onClick = { launcher.launch(buildList {
                add(Manifest.permission.RECORD_AUDIO)
                add(Manifest.permission.READ_PHONE_STATE)
                if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            }.toTypedArray()) }, modifier = Modifier.fillMaxWidth()) { Text("Allow permissions") }
            OutlinedButton(onClick = { openAccessibilitySettings(context) }, modifier = Modifier.fillMaxWidth()) { Text("Enable call detection") }
            OutlinedButton(onClick = { requestBatteryExemption(context) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.BatteryChargingFull, null); Spacer(Modifier.size(8.dp)); Text("Allow background recording")
            }
            Text("You can change these later in Android Settings. For Xiaomi, Oppo, Vivo, Realme, OnePlus and Samsung, also allow CallScribe in Auto-start / Background activity.", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Continue to app") }
        }
    }
}

@Composable
private fun PermissionRow(title: String, subtitle: String, granted: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(if (granted) Icons.Outlined.CheckCircle else Icons.Outlined.Info, null, tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); Text(subtitle, style = MaterialTheme.typography.bodySmall) }
        Text(if (granted) "Ready" else "Needed", style = MaterialTheme.typography.labelMedium, color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(settings: AppSettings, onBack: () -> Unit, onOpenAudioTest: () -> Unit, onShizukuSetup: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    var address by remember { mutableStateOf(settings.desktopAddress) }
    var token by remember { mutableStateOf(settings.token) }
    var speaker by remember { mutableStateOf(settings.autoSpeaker) }
    var message by remember { mutableStateOf<String?>(null) }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back") } })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Desktop connection", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("CallScribe uploads over Wi-Fi and waits for the desktop summary.", style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Desktop address") }, placeholder = { Text("192.168.1.5:8765") }, singleLine = true, supportingText = { Text("Use the address shown by CallScribe Desktop") })
            OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), label = { Text("Token (optional)") }, singleLine = true)
            Button(onClick = {
                settings.desktopAddress = address
                settings.token = token
                message = "Settings saved"
                onDone()
            }, modifier = Modifier.fillMaxWidth()) { Text("Save connection") }
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            HorizontalDivider()
            Text("Recording", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            ShizukuSettingsCard(settings, onShizukuSetup)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Auto-enable speaker mode"); Text("Off by default. Others nearby can hear the call", style = MaterialTheme.typography.bodySmall) }
                Switch(checked = speaker, onCheckedChange = { speaker = it; settings.autoSpeaker = it }, modifier = Modifier.semantics { contentDescription = "Auto-enable speaker mode" })
            }
            OutlinedButton(onClick = onOpenAudioTest, Modifier.fillMaxWidth()) { Icon(Icons.Outlined.GraphicEq, null); Spacer(Modifier.size(8.dp)); Text("Test and choose audio source") }
            OutlinedButton(onClick = { openAccessibilitySettings(context) }, Modifier.fillMaxWidth()) { Text("Open Accessibility settings") }
            OutlinedButton(onClick = { requestBatteryExemption(context) }, Modifier.fillMaxWidth()) { Icon(Icons.Outlined.BatteryChargingFull, null); Spacer(Modifier.size(8.dp)); Text("Battery optimisation") }
            Text("If automatic detection is unreliable on your brand, use Start recording before a call. Audio is saved as AAC .m4a in app storage.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1_000
    return "%02d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

private fun hasPermission(context: Context, permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun openAccessibilitySettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun requestBatteryExemption(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        val packageUri = Uri.parse("package:${context.packageName}")
        context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun shareRecording(context: Context, recording: Recording) {
    val file = java.io.File(recording.filePath)
    if (!file.exists()) return
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "audio/mp4"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }, "Share recording").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun enqueueSummary(context: Context, recording: Recording, settings: AppSettings) {
    val uploadData = Data.Builder()
        .putString(UploadWorker.KEY_RECORDING_ID, recording.id)
        .putString(UploadWorker.KEY_BASE_URL, settings.desktopAddress)
        .putString(UploadWorker.KEY_TOKEN, settings.token)
        .build()
    val upload = OneTimeWorkRequestBuilder<UploadWorker>()
        .setConstraints(UploadWorker.constraints())
        .setInputData(uploadData)
        .addTag("callscribe-upload-${recording.id}")
        .build()
    val pollData = Data.Builder()
        .putString(NotePollWorker.KEY_RECORDING_ID, recording.id)
        .putString(NotePollWorker.KEY_BASE_URL, settings.desktopAddress)
        .putString(NotePollWorker.KEY_TOKEN, settings.token)
        .build()
    val poll = OneTimeWorkRequestBuilder<NotePollWorker>()
        .setInputData(pollData)
        .addTag("callscribe-note-${recording.id}")
        .build()
    WorkManager.getInstance(context).beginWith(upload).then(poll).enqueue()
}
