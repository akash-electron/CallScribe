package com.callscribe.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.ContactsContract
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.RadioButton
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
import com.callscribe.app.data.PrivacyMaintenance
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.ContactRule
import com.callscribe.app.core.RuleMode
import com.callscribe.app.core.RuleDecision
import com.callscribe.app.core.RecordingRules
import com.callscribe.app.core.DesktopPairing
import com.callscribe.app.core.PhoneNumbers
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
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
                    .putExtra(RecordingService.EXTRA_CALLER_LABEL, "Manual recording")
                    .putExtra(RecordingService.EXTRA_CALL_APP, "MANUAL")
                    .putExtra(RecordingService.EXTRA_MANUAL, true)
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
                if (recording.audioDeleted) {
                    Toast.makeText(context, "Audio expired; the saved notes are still available.", Toast.LENGTH_SHORT).show()
                } else if (runCatching { settings.pairing() }.isFailure) {
                    Toast.makeText(context, "Pair the desktop securely in Settings first", Toast.LENGTH_SHORT).show()
                    screen = Screen.SETTINGS
                } else {
                    enqueueSummary(context, recording)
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
                    Text(if (isRecording) "Tap stop when the call is over" else "Auto-record the apps and callers selected in Settings", style = MaterialTheme.typography.bodyMedium)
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
                 IconButton(onClick = { onShare(recording) }, enabled = !recording.audioDeleted) { Icon(Icons.Outlined.Share, "Share audio") }
            }
            HorizontalDivider()
            Text("${recording.callType.label} · ${AudioSources.name(recording.source)}", style = MaterialTheme.typography.bodyMedium)
            Text(recording.callerLabel, style = MaterialTheme.typography.bodyMedium)
            if (recording.audioDeleted) Text("Audio deleted by retention. Notes are kept.", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    var callerIdGranted by remember { mutableStateOf(hasPermission(context, Manifest.permission.READ_CALL_LOG)) }
    var notificationGranted by remember { mutableStateOf(Build.VERSION.SDK_INT < 33 || hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        micGranted = result[Manifest.permission.RECORD_AUDIO] == true || hasPermission(context, Manifest.permission.RECORD_AUDIO)
        phoneGranted = result[Manifest.permission.READ_PHONE_STATE] == true || hasPermission(context, Manifest.permission.READ_PHONE_STATE)
        callerIdGranted = result[Manifest.permission.READ_CALL_LOG] == true || hasPermission(context, Manifest.permission.READ_CALL_LOG)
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
            PermissionRow("Caller ID (optional)", "Match phone numbers to your rules; denied calls follow the unknown-caller rule", callerIdGranted)
            PermissionRow("Notifications", "Show recording status", notificationGranted)
            Button(onClick = { launcher.launch(buildList {
                add(Manifest.permission.RECORD_AUDIO)
                add(Manifest.permission.READ_PHONE_STATE)
                add(Manifest.permission.READ_CALL_LOG)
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
    var fingerprint by remember { mutableStateOf(settings.fingerprint) }
    var speaker by remember { mutableStateOf(settings.autoSpeaker) }
    var message by remember { mutableStateOf<String?>(null) }
    var selectedApps by remember { mutableStateOf(settings.selectedApps) }
    var rules by remember { mutableStateOf(settings.rules) }
    var contactName by remember { mutableStateOf("") }
    var contactNumber by remember { mutableStateOf("") }
    var retentionDays by remember { mutableStateOf(settings.retentionDays.toString()) }
    val qrScanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { qr -> runCatching { DesktopPairing.fromQr(qr) }.onSuccess { pairing ->
            settings.savePairing(pairing); address = pairing.address; token = pairing.token; fingerprint = pairing.sha256; message = "Desktop securely paired"
        }.onFailure { message = it.message ?: "Pairing QR is invalid" } }
    }
    val contactResult = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0).orEmpty()
                    val number = cursor.getString(1).orEmpty()
                    val normalized = PhoneNumbers.normalize(number)
                    if (name.isNotBlank() || normalized != null) {
                        rules = rules.copy(entries = rules.entries + ContactRule(UUID.randomUUID().toString(), name.takeIf(String::isNotBlank), normalized))
                        settings.rules = rules
                        message = if (normalized != null) "Contact added" else "Added the name for app calls; this contact has no valid phone number."
                    } else message = "This contact has no usable name or phone number."
                }
            }
        }.onFailure { message = "Could not add this contact" }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) contactResult.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
        else message = "Contacts permission denied; add a name or number manually."
    }
    val callPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.READ_PHONE_STATE] == true || hasPermission(context, Manifest.permission.READ_PHONE_STATE)) {
            selectedApps = selectedApps + CallApp.PHONE
            settings.selectedApps = selectedApps
            message = if (granted[Manifest.permission.READ_CALL_LOG] == true || hasPermission(context, Manifest.permission.READ_CALL_LOG)) "Phone caller matching is enabled" else "Caller ID permission is off; unidentified callers follow your unknown-caller setting."
        } else message = "Phone-call detection needs phone-state permission."
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Outlined.ArrowBack, "Back") } })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Desktop connection", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("CallScribe uploads over Wi-Fi and waits for the desktop summary.", style = MaterialTheme.typography.bodyMedium)
            Text("Pairing QR supplies host, port, access token and the server certificate fingerprint.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                val options = ScanOptions().apply { setDesiredBarcodeFormats(ScanOptions.QR_CODE); setPrompt("Scan the CallScribe Desktop pairing QR"); setBeepEnabled(false); setOrientationLocked(false) }
                qrScanner.launch(options)
            }, modifier = Modifier.fillMaxWidth()) { Text("Scan pairing QR") }
            OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth(), label = { Text("Desktop HTTPS address") }, placeholder = { Text("https://192.168.1.5:8765") }, singleLine = true)
            OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), label = { Text("Required access token") }, singleLine = true)
            OutlinedTextField(fingerprint, { fingerprint = it }, Modifier.fillMaxWidth(), label = { Text("Certificate SHA-256 fingerprint") }, placeholder = { Text("AA:BB:… (32 byte pairs)") }, singleLine = true)
            Button(onClick = {
                runCatching { DesktopPairing.manual(address, token, fingerprint) }
                    .onSuccess { settings.savePairing(it); message = "Settings saved securely"; onDone() }
                    .onFailure { message = it.message ?: "Check the HTTPS address and certificate fingerprint" }
            }, modifier = Modifier.fillMaxWidth()) { Text("Save connection") }
            Text("HTTPS only. The desktop certificate must match the saved pin; unpaired servers and redirects are rejected.", style = MaterialTheme.typography.bodySmall)
            message?.let { Text(it, color = if (it.contains("denied", true) || it.contains("invalid", true) || it.contains("could not", true)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
            HorizontalDivider()
            Text("Recording", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Apps to auto-record", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            CallApp.entries.forEach { app ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(selectedApps.contains(app), onCheckedChange = { checked ->
                        if (app == CallApp.PHONE && checked && !hasPermission(context, Manifest.permission.READ_PHONE_STATE)) {
                            callPermissionLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG)); return@Checkbox
                        }
                        if (app == CallApp.PHONE && checked && !hasPermission(context, Manifest.permission.READ_CALL_LOG)) {
                            callPermissionLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG)); return@Checkbox
                        }
                        selectedApps = if (checked) selectedApps + app else selectedApps - app
                        settings.selectedApps = selectedApps
                    })
                    Text(app.label)
                }
            }
            if (CallApp.PHONE in selectedApps && !hasPermission(context, Manifest.permission.READ_CALL_LOG)) {
                Text("Without caller ID permission, phone calls use your unknown-caller rule.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { callPermissionLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG)) }) {
                    Text("Enable phone caller matching")
                }
            }
            Text("Call recording rules", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            RuleMode.entries.forEach { mode ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(rules.mode == mode, onClick = { rules = rules.copy(mode = mode); settings.rules = rules })
                    Text(mode.label)
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(rules.recordUnknown, onCheckedChange = { rules = rules.copy(recordUnknown = it); settings.rules = rules })
                Text("Record unknown callers")
            }
            if (rules.mode == RuleMode.ASK) {
                OutlinedTextField(rules.askSeconds.toString(), { value -> value.toIntOrNull()?.let { rules = rules.copy(askSeconds = it.coerceIn(1, 120)); settings.rules = rules } },
                    Modifier.fillMaxWidth(), label = { Text("Consent notification timeout (seconds, 1–120)") }, singleLine = true)
                Text("If you do not respond:", style = MaterialTheme.typography.labelLarge)
                listOf(RuleDecision.SKIP to "Skip this call", RuleDecision.RECORD to "Record this call").forEach { (decision, label) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(rules.askDefault == decision, onClick = { rules = rules.copy(askDefault = decision); settings.rules = rules })
                        Text(label)
                    }
                }
            }
            if (rules.mode == RuleMode.ALLOWLIST || rules.mode == RuleMode.BLOCKLIST) {
                rules.entries.forEach { entry ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${entry.name ?: "Number"} · ${entry.number ?: "name match"}", Modifier.weight(1f), maxLines = 2)
                        TextButton(onClick = { rules = rules.copy(entries = rules.entries - entry); settings.rules = rules }) { Text("Remove") }
                    }
                }
                OutlinedTextField(contactName, { contactName = it }, Modifier.fillMaxWidth(), label = { Text("Name (optional)") }, singleLine = true)
                OutlinedTextField(contactNumber, { contactNumber = it }, Modifier.fillMaxWidth(), label = { Text("Phone number (optional)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val normalized = PhoneNumbers.normalize(contactNumber)
                        if (contactName.isBlank() && contactNumber.isBlank()) message = "Enter a name or phone number first"
                        else if (contactNumber.isNotBlank() && normalized == null) message = "Enter a valid phone number (+91 by default)"
                        else {
                            rules = rules.copy(entries = rules.entries + ContactRule(UUID.randomUUID().toString(), contactName.trim().takeIf(String::isNotBlank), normalized))
                            settings.rules = rules; contactName = ""; contactNumber = ""; message = "Rule added"
                        }
                    }, modifier = Modifier.weight(1f)) { Text("Add rule") }
                    OutlinedButton(onClick = {
                        if (hasPermission(context, Manifest.permission.READ_CONTACTS)) contactResult.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
                        else permissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                    }, modifier = Modifier.weight(1f)) { Text("Pick contact") }
                }
                Text("Numbers normalize to E.164 (+91 by default). Contacts permission is requested only when you open the picker.", style = MaterialTheme.typography.bodySmall)
            }
            Text("Audio retention", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(retentionDays, { value ->
                if (value.isEmpty() || value.toIntOrNull() in 0..3650) { retentionDays = value; value.toIntOrNull()?.let { settings.retentionDays = it } }
            }, Modifier.fillMaxWidth(), label = { Text("Delete audio after N days (0 = off)") }, singleLine = true,
                supportingText = { Text("Notes are retained. Leave at 0 to keep audio indefinitely.") })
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
    val file = runCatching { RecordingStore(context).exportAudio(recording, share = true) }.getOrElse {
        Toast.makeText(context, "Audio is unavailable or expired", Toast.LENGTH_SHORT).show()
        return
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    PrivacyMaintenance.cleanShareLater(context)
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "audio/mp4"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }, "Share recording").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun enqueueSummary(context: Context, recording: Recording) {
    val uploadData = Data.Builder()
        .putString(UploadWorker.KEY_RECORDING_ID, recording.id)
        .build()
    val upload = OneTimeWorkRequestBuilder<UploadWorker>()
        .setConstraints(UploadWorker.constraints())
        .setInputData(uploadData)
        .addTag("callscribe-upload-${recording.id}")
        .build()
    val pollData = Data.Builder()
        .putString(NotePollWorker.KEY_RECORDING_ID, recording.id)
        .build()
    val poll = OneTimeWorkRequestBuilder<NotePollWorker>()
        .setInputData(pollData)
        .addTag("callscribe-note-${recording.id}")
        .build()
    WorkManager.getInstance(context).beginWith(upload).then(poll).enqueue()
}
