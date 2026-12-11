package com.callscribe.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.PrivacyMaintenance
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.recording.RecordingService
import com.callscribe.app.ui.AppLanguage
import com.callscribe.app.ui.AppTab
import com.callscribe.app.ui.rememberWaitingForWifi
import com.callscribe.app.core.CallApp
import com.callscribe.app.ui.DetailScreen
import com.callscribe.app.ui.HomeScreen
import com.callscribe.app.ui.OnboardingScreen
import com.callscribe.app.ui.SettingsScreen
import com.callscribe.app.ui.ShizukuSetupScreen
import com.callscribe.app.ui.TestAudioScreen
import com.callscribe.app.ui.theme.CallScribeTheme
import com.callscribe.app.upload.NotePollWorker
import com.callscribe.app.upload.UploadWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val appearance = remember { AppSettings(this@MainActivity) }
            var dark by remember { mutableStateOf(appearance.darkTheme) }
            DisposableEffect(appearance) {
                val observer = appearance.observeTheme { dark = appearance.darkTheme }
                onDispose { observer.close() }
            }
            // Read in this composition scope so theme toggles rerun the window side effect.
            val darkTheme = dark
            SideEffect {
                val transparent = android.graphics.Color.TRANSPARENT
                val bars = if (darkTheme) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
                if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
            }
            // Keep the onboarding redesign's explicit owners across the localized Context.
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides this@MainActivity, LocalActivity provides this@MainActivity) {
                AppLanguage { CallScribeTheme(darkTheme = darkTheme) { CallScribeApp() } }
            }
        }
    }
}

private enum class Screen { HOME, CALLS, DETAIL, SETTINGS, WHATSAPP_RECORDING, TEST_AUDIO, SHIZUKU_SETUP, DETECTION_LOG, SELF_ADB }

@Composable
private fun CallScribeApp() {
    val context = LocalContext.current
    val settings = remember { AppSettings(context) }
    val store = remember { RecordingStore(context) }
    val scope = rememberCoroutineScope()
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var recordings by remember { mutableStateOf(emptyList<Recording>()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var onboarding by remember { mutableStateOf(!settings.onboardingComplete) }
    val isRecording by RecordingService.isRecording.collectAsStateWithLifecycle()
    val activeCall by RecordingService.activeCall.collectAsStateWithLifecycle()
    val levels by RecordingService.levels.collectAsStateWithLifecycle()
    val waitingForWifi = rememberWaitingForWifi()
    var detectedApps by remember { mutableStateOf(emptySet<CallApp>()) }
    DisposableEffect(store) {
        val observation = store.observe { refresh++ }
        onDispose { observation.close() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    LaunchedEffect(refresh) {
        try {
            recordings = withContext(Dispatchers.IO) { store.all() }
            detectedApps = withContext(Dispatchers.IO) {
                settings.selectedApps.filter { app -> app.packages.any { pkg ->
                    runCatching { context.packageManager.getApplicationInfo(pkg, 0) }.isSuccess
                } }.toSet()
            }
            failed = false
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    BackHandler(enabled = screen != Screen.HOME) {
        screen = if (screen == Screen.DETAIL || screen == Screen.SETTINGS || screen == Screen.CALLS) Screen.HOME else Screen.SETTINGS
    }
    if (onboarding) {
        OnboardingScreen(settings, onDone = { settings.onboardingComplete = true; onboarding = false })
        return
    }
    when (screen) {
        Screen.HOME, Screen.CALLS -> HomeScreen(
            recordings, isRecording, activeCall, loading, failed,
            onRecord = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    settings.setupStep = 1; onboarding = true
                    Toast.makeText(context, R.string.record_error, Toast.LENGTH_LONG).show()
                } else {
                    val intent = Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_START)
                        .putExtra(RecordingService.EXTRA_SOURCE, settings.audioSource)
                        .putExtra(RecordingService.EXTRA_AUTO_SPEAKER, settings.autoSpeaker)
                        .putExtra(RecordingService.EXTRA_CALL_TYPE, settings.testCallType.name)
                        .putExtra(RecordingService.EXTRA_CALLER_LABEL, "Manual recording")
                        .putExtra(RecordingService.EXTRA_CALL_APP, "MANUAL")
                        .putExtra(RecordingService.EXTRA_MANUAL, true)
                    runCatching { ContextCompat.startForegroundService(context, intent) }
                        .onFailure { Toast.makeText(context, R.string.record_error, Toast.LENGTH_LONG).show() }
                }
            },
            onStop = {
                runCatching { context.startService(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_STOP)) }
                    .onFailure { Toast.makeText(context, R.string.record_error, Toast.LENGTH_LONG).show() }
            },
            onOpen = { selectedId = it; screen = Screen.DETAIL }, onSettings = { screen = Screen.SETTINGS },
            onTestAudio = { screen = Screen.TEST_AUDIO }, onRetry = { loading = true; refresh++ },
            onDiscard = {
                runCatching { context.startService(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_DISCARD)) }
                    .onFailure { Toast.makeText(context, R.string.discard_error, Toast.LENGTH_LONG).show() }
            }, onHome = { screen = Screen.HOME }, onCalls = { screen = Screen.CALLS }, callsOnly = screen == Screen.CALLS,
            detectedApps = detectedApps, levels = levels, waitingForWifi = waitingForWifi
        )
        Screen.DETAIL -> DetailScreen(
            recording = recordings.firstOrNull { it.id == selectedId }, active = isRecording && activeCall?.id == selectedId,
            onBack = { screen = Screen.HOME }, onShare = { shareRecording(context, it) },
            onSend = { recording ->
                when {
                    recording.audioDeleted -> Toast.makeText(context, R.string.audio_retained_notes, Toast.LENGTH_SHORT).show()
                    runCatching { settings.pairing() }.isFailure -> {
                        Toast.makeText(context, R.string.pair_before_send, Toast.LENGTH_SHORT).show(); screen = Screen.SETTINGS
                    }
                    else -> { enqueueSummary(context, recording); refresh++ }
                }
            },
            onCheck = { key, checked ->
                val id = selectedId
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) {
                        if (id != null) store.update(id) { it.copy(actionChecks = it.actionChecks + (key to checked)) }
                    } }.onFailure { Toast.makeText(context, R.string.action_save_failed, Toast.LENGTH_LONG).show() }
                }
            }
        )
        Screen.SETTINGS -> SettingsScreen(settings, onBack = { screen = Screen.HOME },
            onDetectionLog = { screen = Screen.DETECTION_LOG },
            onWhatsAppRecording = { screen = Screen.WHATSAPP_RECORDING },
            onSetup = { settings.onboardingComplete = false; onboarding = true },
            onTab = { tab -> screen = when (tab) { AppTab.HOME -> Screen.HOME; AppTab.CALLS -> Screen.CALLS; AppTab.SETTINGS -> Screen.SETTINGS } })
        Screen.TEST_AUDIO -> TestAudioScreen(settings, onBack = { screen = Screen.WHATSAPP_RECORDING }, onShizukuSetup = { screen = Screen.SHIZUKU_SETUP },
            onBetterAudioSetup = { screen = Screen.SELF_ADB })
        Screen.WHATSAPP_RECORDING -> com.callscribe.app.ui.WhatsAppRecordingScreen(settings, onBack = { screen = Screen.SETTINGS },
            onSelfAdbSetup = { screen = Screen.SELF_ADB }, onShizukuSetup = { screen = Screen.SHIZUKU_SETUP }, onTest = { screen = Screen.TEST_AUDIO })
        Screen.SHIZUKU_SETUP -> ShizukuSetupScreen(onBack = { screen = Screen.WHATSAPP_RECORDING }, onTest = { screen = Screen.TEST_AUDIO })
        Screen.DETECTION_LOG -> com.callscribe.app.ui.DetectionLogScreen(onBack = { screen = Screen.SETTINGS })
        Screen.SELF_ADB -> com.callscribe.app.ui.SelfAdbSetupScreen(onBack = { screen = Screen.WHATSAPP_RECORDING }, onTest = { screen = Screen.TEST_AUDIO })
    }
}

private fun shareRecording(context: Context, recording: Recording) {
    val file = runCatching { RecordingStore(context).exportAudio(recording, share = true) }.getOrElse {
        Toast.makeText(context, R.string.audio_unavailable, Toast.LENGTH_SHORT).show(); return
    }
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        PrivacyMaintenance.cleanShareLater(context)
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "audio/mp4"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, context.getString(R.string.app_name)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Toast.makeText(context, R.string.share_error, Toast.LENGTH_LONG).show() }
}

private fun enqueueSummary(context: Context, recording: Recording) {
    val upload = OneTimeWorkRequestBuilder<UploadWorker>().setConstraints(UploadWorker.constraints())
        .setInputData(Data.Builder().putString(UploadWorker.KEY_RECORDING_ID, recording.id).build())
        .addTag("callscribe-upload-${recording.id}").build()
    val poll = OneTimeWorkRequestBuilder<NotePollWorker>()
        .setInputData(Data.Builder().putString(NotePollWorker.KEY_RECORDING_ID, recording.id).build())
        .addTag("callscribe-note-${recording.id}").build()
    WorkManager.getInstance(context).beginWith(upload).then(poll).enqueue()
}
