package com.callscribe.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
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
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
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
import com.callscribe.app.ui.IntroScreen
import com.callscribe.app.ui.OnboardingScreen
import com.callscribe.app.ui.SettingsScreen
import com.callscribe.app.ui.hasOpenSettingsDrawer
import com.callscribe.app.ui.ShizukuSetupScreen
import com.callscribe.app.ui.TestAudioScreen
import com.callscribe.app.ui.theme.CallScribeTheme
import com.callscribe.app.ui.theme.AppMotion
import com.callscribe.app.ui.theme.AppMotionPolicy
import com.callscribe.app.ui.theme.LocalMotionEnabled
import com.callscribe.app.upload.RecordingProcessing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Process-wide, so a vivo-killed process restored from saved state still counts as a fresh open. */
private object IntroSession { var playedInProcess = false }

class MainActivity : ComponentActivity() {
    // Owner rule: the full intro plays every time the user opens the app again after leaving it
    // (fresh process, Back, Home or Recents), but not for rotation/theme/language recreation,
    // notification taps, or returning from a screen CallScribe itself opened (settings, permissions, payments).
    private var introVisible by mutableStateOf(false)
    private var backgroundedAt = 0L
    private var leftForOwnLaunch = false
    private var isChangingConfig = false
    private var splashFinished by mutableStateOf(android.os.Build.VERSION.SDK_INT < 31)
    private var notificationIntent by mutableStateOf<Intent?>(null)
    private var startupReady = false

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        notificationIntent = intent
    }

    override fun startActivity(intent: Intent?, options: Bundle?) {
        leftForOwnLaunch = true
        super.startActivity(intent, options)
    }

    @Deprecated("Deprecated in Java")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        leftForOwnLaunch = true
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun onStop() {
        super.onStop()
        isChangingConfig = isChangingConfigurations
        if (!isChangingConfig) backgroundedAt = android.os.SystemClock.elapsedRealtime()
    }

    override fun onResume() {
        super.onResume()
        val returning = backgroundedAt != 0L && !isChangingConfig
        if (returning && !leftForOwnLaunch && intent?.action == Intent.ACTION_MAIN &&
            notificationIntent?.action == Intent.ACTION_MAIN &&
            android.os.SystemClock.elapsedRealtime() - backgroundedAt >= 1_500L) introVisible = true
        backgroundedAt = 0L
        leftForOwnLaunch = false
        if (startupReady) (application as CallScribeApplication).onUiReady(introShown = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("intro_visible", introVisible)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val startup = application as CallScribeApplication
        startup.onUiStarting()
        setTheme(R.style.Theme_CallScribe)
        super.onCreate(savedInstanceState)
        notificationIntent = intent
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            // Remove the platform splash at first draw; no second system exit animation.
            splashScreen.setOnExitAnimationListener { it.remove(); splashFinished = true }
        }
        // The platform splash (and its exit callback) is skipped on warm/restored starts and some
        // vivo launches; never let the intro wait for a callback that will not come.
        window.decorView.postDelayed({ splashFinished = true }, 600L)
        // Owner wants the full intro every time the app is opened fresh from the launcher
        // (after it was closed), never on rotation/theme/language recreation or notification taps.
        val introRequested = intent?.action == Intent.ACTION_MAIN &&
            (!IntroSession.playedInProcess || savedInstanceState == null)
        if (savedInstanceState?.getBoolean("intro_visible") == true || introRequested) introVisible = true
        IntroSession.playedInProcess = true
        enableEdgeToEdge()
        setContent {
            // Keystore, preferences and legacy migration never run in Activity.onCreate/draw.
            var loaded by remember { mutableStateOf<AppSettings?>(null) }
            LaunchedEffect(Unit) { loaded = startup.loadUiSettings() }
            val appearance = loaded
            if (appearance == null) {
                CallScribeTheme { Surface(Modifier.fillMaxSize()) {} }
                return@setContent
            }
            // Always the full, slower (2.6 s) intro, not the short repeat cut.
            val firstLaunch = true
            var mode by remember { mutableStateOf(appearance.themeMode) }
            DisposableEffect(appearance) {
                val observer = appearance.observeTheme { mode = appearance.themeMode }
                onDispose { observer.close() }
            }
            val darkTheme = mode.isDark(isSystemInDarkTheme())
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
                AppLanguage {
                    CallScribeTheme(darkTheme = darkTheme) {
                        AppMotionPolicy {
                            val intro = introVisible
                            LaunchedEffect(intro) {
                                if (!intro) {
                                    startupReady = true
                                    startup.onUiReady(introShown = introRequested)
                                }
                            }
                            Surface(Modifier.fillMaxSize()) {
                                if (intro) IntroScreen(ready = splashFinished, firstLaunch = firstLaunch,
                                    onFinished = { introVisible = false })
                                else CallScribeApp(notificationIntent)
                            }
                        }
                    }
                }
            }
        }
    }
}

internal enum class Screen { HOME, CALLS, DETAIL, SETTINGS, APPEARANCE, LANGUAGE, PHONE_CALLS, NOTIFICATIONS, PRIVACY, SUMMARY, RECORDING_RULES, ABOUT, LAB, WHATSAPP_RECORDING, TEST_AUDIO, WHATSAPP_AUDIO_TEST, SHIZUKU_SETUP, DETECTION_LOG, SELF_ADB, ONBOARDING, UPDATES, NEWS }

@Composable
private fun CallScribeApp(notificationIntent: Intent?) {
    val context = LocalContext.current
    val settings = remember { AppSettings(context) }
    val store = remember { RecordingStore(context) }
    val scope = rememberCoroutineScope()
    val navigation = rememberNavController()
    val start = remember { if (settings.onboardingComplete) Screen.HOME else Screen.ONBOARDING }
    val motion = LocalMotionEnabled.current
    fun show(target: Screen) { navigation.navigate(target.name) { launchSingleTop = true } }
    fun home() { navigation.navigate(Screen.HOME.name) { popUpTo(navigation.graph.id) { inclusive = true }; launchSingleTop = true } }
    fun back() { if (!navigation.popBackStack()) home() }
    fun tab(target: AppTab) {
        navigation.navigate(when (target) { AppTab.HOME -> Screen.HOME; AppTab.CALLS -> Screen.CALLS; AppTab.SETTINGS -> Screen.SETTINGS }.name) {
            popUpTo(Screen.HOME.name) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var setupComplete by remember { mutableStateOf(settings.onboardingComplete) }
    LaunchedEffect(notificationIntent, setupComplete) {
        val intent = notificationIntent ?: return@LaunchedEffect
        val notifications = com.callscribe.app.notifications.AppNotifications
        val target = when (intent.getStringExtra(notifications.EXTRA_DESTINATION)) {
            notifications.DEST_DETAIL -> {
                selectedId = intent.getStringExtra(notifications.EXTRA_RECORDING)
                Screen.DETAIL
            }
            notifications.DEST_UPDATE -> Screen.UPDATES
            notifications.DEST_NEWS -> Screen.NEWS
            else -> return@LaunchedEffect
        }
        if (setupComplete) {
            show(target)
            intent.removeExtra(notifications.EXTRA_DESTINATION)
        }
    }
    var refresh by remember { mutableIntStateOf(0) }
    var recordings by remember { mutableStateOf(emptyList<Recording>()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    val isRecording by RecordingService.isRecording.collectAsStateWithLifecycle()
    val activeCall by RecordingService.activeCall.collectAsStateWithLifecycle()
    val levels by RecordingService.levels.collectAsStateWithLifecycle()
    fun deleteCalls(calls: List<Recording>, closeDetail: Boolean) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) {
                val manager = androidx.work.WorkManager.getInstance(context)
                calls.forEach { recording ->
                    if (RecordingService.activeCall.value?.id == recording.id) return@forEach
                    manager.cancelUniqueWork("summary-${recording.id}")
                    manager.cancelUniqueWork("recording-enhance-${recording.id}")
                    manager.cancelUniqueWork("recording-processing-${recording.id}")
                    store.delete(recording)
                    context.getSystemService(android.app.NotificationManager::class.java).cancel("saved-${recording.id}", 18)
                }
            } }.onSuccess { refresh++; if (closeDetail) back() }
                .onFailure { Toast.makeText(context, R.string.call_delete_failed, Toast.LENGTH_LONG).show() }
        }
    }
    val waitingForWifi = rememberWaitingForWifi()
    var detectedApps by remember { mutableStateOf(emptySet<CallApp>()) }
    DisposableEffect(store) {
        val observation = store.observe { refresh++ }
        onDispose { observation.close() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++; com.callscribe.app.importing.BuiltInRecorderImport.scanNow(context) }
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
    val entry by navigation.currentBackStackEntryAsState()
    com.callscribe.app.ui.SettingsDrawer(settings, enabled = setupComplete && entry?.destination?.route != Screen.ONBOARDING.name,
        backStackEntry = entry, onOpen = { destination -> navigation.navigate(destination.route) }) {
    NavHost(navigation, startDestination = start.name, modifier = Modifier.fillMaxSize(),
        enterTransition = {
            if (motion) slideInHorizontally(tween(AppMotion.standard, easing = AppMotion.emphasized)) { it / 12 } + fadeIn(tween(AppMotion.standard, easing = AppMotion.emphasized))
            else EnterTransition.None
        }, exitTransition = {
            if (motion) slideOutHorizontally(tween(AppMotion.standard, easing = AppMotion.emphasized)) { -it / 12 } + fadeOut(tween(AppMotion.standard, easing = AppMotion.emphasized))
            else ExitTransition.None
        }, popEnterTransition = {
            if (motion && !targetState.hasOpenSettingsDrawer()) slideInHorizontally(tween(AppMotion.standard, easing = AppMotion.emphasized)) { -it / 12 } + fadeIn(tween(AppMotion.standard, easing = AppMotion.emphasized))
            else EnterTransition.None
        }, popExitTransition = {
            if (motion && !targetState.hasOpenSettingsDrawer()) slideOutHorizontally(tween(AppMotion.standard, easing = AppMotion.emphasized)) { it / 12 } + fadeOut(tween(AppMotion.standard, easing = AppMotion.emphasized))
            else ExitTransition.None
        }) {
      Screen.entries.forEach { screen -> composable(screen.name) {
        when (screen) {
        Screen.ONBOARDING -> OnboardingScreen(settings, onDone = { settings.onboardingComplete = true; setupComplete = true; home() })
        Screen.HOME, Screen.CALLS -> HomeScreen(
            recordings, isRecording, activeCall, loading, failed,
            onRecord = {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    settings.setupStep = 2; show(Screen.ONBOARDING)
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
            onOpen = { selectedId = it; show(Screen.DETAIL) }, onSettings = { tab(AppTab.SETTINGS) },
            onTestAudio = { show(Screen.TEST_AUDIO) }, onRetry = { loading = true; refresh++ },
            onDiscard = {
                runCatching { context.startService(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_DISCARD)) }
                    .onFailure { Toast.makeText(context, R.string.discard_error, Toast.LENGTH_LONG).show() }
            }, onHome = { tab(AppTab.HOME) }, onCalls = { tab(AppTab.CALLS) }, callsOnly = screen == Screen.CALLS,
            detectedApps = detectedApps, levels = levels, waitingForWifi = waitingForWifi,
            onDeleteCalls = { deleteCalls(it, false) },
            autoRecordStatus = {
                com.callscribe.app.ui.AutoRecordStatusCard(settings,
                onFixSetup = { settings.setupStep = 2; show(Screen.ONBOARDING) },
                onFixAdvanced = { show(Screen.WHATSAPP_RECORDING) }, onFixSettings = { show(Screen.RECORDING_RULES) },
                onPhone = { show(Screen.PHONE_CALLS) })
                com.callscribe.app.ui.PaymentSafetyHomeCards(settings) }
        )
        Screen.DETAIL -> DetailScreen(
            recording = recordings.firstOrNull { it.id == selectedId }, active = isRecording && activeCall?.id == selectedId,
            onBack = ::back, onShare = { shareRecording(context, it) },
            onSummarySettings = { show(Screen.SUMMARY) },
            onSend = { recording ->
                when {
                    recording.audioDeleted -> Toast.makeText(context, R.string.audio_retained_notes, Toast.LENGTH_SHORT).show()
                    runCatching { settings.pairing() }.isFailure -> {
                        Toast.makeText(context, R.string.pair_before_send, Toast.LENGTH_SHORT).show(); tab(AppTab.SETTINGS)
                    }
                    else -> { RecordingProcessing.enqueue(context, recording); refresh++ }
                }
            },
            onCheck = { key, checked ->
                val id = selectedId
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) {
                        if (id != null) store.update(id) { it.copy(actionChecks = it.actionChecks + (key to checked)) }
                    } }.onFailure { Toast.makeText(context, R.string.action_save_failed, Toast.LENGTH_LONG).show() }
                }
            }, onDelete = { deleteCalls(listOf(it), true) }
        )
        Screen.SETTINGS -> SettingsScreen(settings, onTab = ::tab,
            onOpen = { destination -> navigation.navigate(destination.route) { launchSingleTop = true } })
        Screen.APPEARANCE -> com.callscribe.app.ui.AppearanceScreen(settings, ::back)
        Screen.LANGUAGE -> com.callscribe.app.ui.LanguageScreen(::back)
        Screen.PHONE_CALLS -> com.callscribe.app.ui.PhoneCallsScreen(settings, ::back,
            onSetup = { settings.setupStep = 0; show(Screen.ONBOARDING) })
        Screen.NOTIFICATIONS -> com.callscribe.app.ui.NotificationsScreen(settings, ::back)
        Screen.PRIVACY -> com.callscribe.app.ui.PrivacyScreen(settings, ::back)
        Screen.SUMMARY -> com.callscribe.app.ui.SummarySettingsScreen(settings, ::back)
        Screen.RECORDING_RULES -> com.callscribe.app.ui.RecordingRulesScreen(settings, ::back)
        Screen.ABOUT -> com.callscribe.app.ui.AboutScreen(::back, onUpdates = { show(Screen.UPDATES) }, onNews = { show(Screen.NEWS) }, onLab = {
            settings.labEnabled = true
            com.callscribe.app.payments.LabFeatures.sync(context)
            show(Screen.LAB)
        })
        Screen.LAB -> if (settings.labEnabled) com.callscribe.app.ui.LabScreen(settings, ::back,
            onSelfAdb = { show(Screen.SELF_ADB) }, onShizuku = { show(Screen.SHIZUKU_SETUP) }) else LaunchedEffect(Unit) { back() }
        Screen.UPDATES -> com.callscribe.app.ui.UpdatesScreen(settings, ::back)
        Screen.NEWS -> com.callscribe.app.ui.NewsScreen(::back)
        Screen.TEST_AUDIO -> TestAudioScreen(settings, onBack = ::back)
        Screen.WHATSAPP_RECORDING -> com.callscribe.app.ui.WhatsAppRecordingScreen(settings, onBack = ::back,
            onTest = { show(Screen.TEST_AUDIO) },
            onDetectionLog = { show(Screen.DETECTION_LOG) },
            onMatrixTest = { show(Screen.WHATSAPP_AUDIO_TEST) })
        Screen.WHATSAPP_AUDIO_TEST -> com.callscribe.app.ui.WhatsAppAudioTestScreen(settings, onBack = ::back)
        Screen.SHIZUKU_SETUP -> if (settings.labEnabled) ShizukuSetupScreen(onBack = ::back, onTest = { show(Screen.TEST_AUDIO) }) else LaunchedEffect(Unit) { back() }
        Screen.DETECTION_LOG -> com.callscribe.app.ui.DetectionLogScreen(onBack = ::back)
        Screen.SELF_ADB -> if (settings.labEnabled) com.callscribe.app.ui.SelfAdbSetupScreen(onBack = ::back, onTest = { show(Screen.TEST_AUDIO) }) else LaunchedEffect(Unit) { back() }
        }
      } }
    }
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
            type = if (file.extension == "wav") "audio/wav" else "audio/mp4"
            putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }, context.getString(R.string.app_name)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Toast.makeText(context, R.string.share_error, Toast.LENGTH_LONG).show() }
}
