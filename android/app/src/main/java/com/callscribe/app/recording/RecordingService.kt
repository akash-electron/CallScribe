package com.callscribe.app.recording

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.callscribe.app.MainActivity
import com.callscribe.app.R
import com.callscribe.app.accessibility.CallConsentCoordinator
import com.callscribe.app.accessibility.DetectionDiagnostics
import com.callscribe.app.accessibility.DetectionEvent
import com.callscribe.app.core.AudioSources
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioRouteTimeline
import com.callscribe.app.core.ActiveCall
import com.callscribe.app.core.CallType
import com.callscribe.app.core.EarbudsWarning
import com.callscribe.app.core.ShizukuRecordingDecision
import com.callscribe.app.core.ShizukuSources
import com.callscribe.app.core.SpeakerDecision
import com.callscribe.app.core.WhatsAppRecording
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.RecordingStatus
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallerIdentity
import com.callscribe.app.data.CallerResolution
import com.callscribe.app.payments.PaymentApps
import com.callscribe.app.payments.WhatsAppPaymentSafety
import com.callscribe.app.shizuku.ShellCaptureStatus
import com.callscribe.app.shizuku.ShizukuController
import com.callscribe.app.shizuku.ShizukuRecorderClient
import com.callscribe.app.shizuku.ShellRecorderClient
import com.callscribe.app.selfadb.SelfAdbController
import com.callscribe.app.selfadb.SelfAdbState
import com.callscribe.app.selfadb.SelfAdbRecorderClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

class RecordingService : Service() {
    private lateinit var store: RecordingStore
    private lateinit var settings: AppSettings
    private var speakerSettingObserver: AutoCloseable? = null
    private var rulesObserver: AutoCloseable? = null
    private var callIntent: Intent? = null
    private var recorder: AudioCaptureRecorder? = null
    private var preparedRecorder: AudioCaptureRecorder? = null
    private var preparedId: String? = null
    private var preparedApp: String? = null
    private var preparedOutput: File? = null
    private val preparationTimeout = android.os.Handler(android.os.Looper.getMainLooper())
    private val preparationExpired = Runnable { if (preparedId != null && !mutableRecording.value) stopRecording() }
    private var shellRecorder: ShellRecorderClient? = null
    private var activeRecording: Recording? = null
    private var startedAt = 0L
    private var autoSpeaker = false
    private var speakerConfirmed = false
    private var speakerFallbackRequested = false
    private var previousCommunicationDevice: AudioDeviceInfo? = null
    private var previousSpeakerphoneOn = false
    private var routeMonitor: AudioRouteMonitor? = null
    private var callMonitor: VoipCallMonitor? = null
    private var voipCallEnded = false
    private var testSource: Int? = null
    private var testJob: Job? = null
    private var meterJob: Job? = null
    private var discardRequested = false
    private val callPortions = mutableListOf<String>()
    private var captureJob: Job? = null
    private var latestStartId = 0
    private val operations = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        instance = this
        serviceActive = true
        com.callscribe.app.updates.UpdateInstaller.deferForCall(this)
        store = RecordingStore(this)
        settings = AppSettings(this)
        createNotificationChannel()
        speakerSettingObserver = settings.observeAutoSpeaker { enabled ->
            if (!enabled) {
                autoSpeaker = false
                speakerConfirmed = false
                restoreSpeakerFallback()
                if (mutableRecording.value) {
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
                }
            } else if (mutableRecording.value) {
                useSpeakerForRoute(userTapped = false)
            }
        }
        rulesObserver = settings.observeRules {
            callIntent?.let { if (!authorized(it)) stopRecording(discard = activeRecording?.let(::excludedByRules) == true) }
            preparedApp?.let { name -> CallApp.entries.find { it.name == name }?.let { app ->
                if (!CallConsentCoordinator.canPrepare(this, app, preparedId) && !CallConsentCoordinator.canStart(this, app, preparedId)) stopRecording()
            } }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        if (intent?.action == ACTION_PREPARE_AUDIO_TESTS) {
            CallConsentCoordinator.endAll(this)
            if (testSource == null) stopRecording()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_START_AUDIO_TEST) {
            if (WhatsAppAudioTest.blocksRecording) { stopSelf(); return START_NOT_STICKY }
            if (testSource != null || captureJob?.isActive == true) return START_NOT_STICKY
            if (!showForegroundNotification()) return START_NOT_STICKY
            captureJob = scope.launch { operations.withLock { startAudioTest(intent) } }
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_PREPARE_CALL) {
            prepareCall(intent)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP_AUDIO_TEST) {
            if (testSource != null || activeRecording == null) stopRecording()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP || intent?.action == ACTION_DISCARD) {
            preparedApp?.let { name -> CallApp.entries.find { it.name == name }?.let { app ->
                CallConsentCoordinator.skip(this, app, preparedId)
            } }
            stopRecording(discard = intent.action == ACTION_DISCARD)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP_CALL) {
            val requestedApp = intent.getStringExtra(EXTRA_CALL_APP)
            val requestedId = intent.getStringExtra(EXTRA_ID)
            if (activeRecording?.callApp == requestedApp && (requestedId == null || activeRecording?.id == requestedId))
                stopRecording(discard = intent.getBooleanExtra(EXTRA_DISCARD, false))
            else if (preparedApp == requestedApp && (requestedId == null || preparedId == requestedId)) stopRecording()
            else if (!mutableRecording.value && captureJob?.isActive != true) stopSelf(startId)
            return if (mutableRecording.value) START_STICKY else START_NOT_STICKY
        }
        if (intent?.action == ACTION_SPEAKER_CONFIRMED) {
            if (mutableRecording.value && speakerAllowed() && activeRecording?.id == intent.getStringExtra(EXTRA_ID)) {
                speakerConfirmed = true
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
            }
            return if (mutableRecording.value) START_STICKY else {
                stopSelf()
                START_NOT_STICKY
            }
        }
        if (intent?.action == ACTION_USE_SPEAKER) {
            if (mutableRecording.value && activeRecording?.id == intent.getStringExtra(EXTRA_ID)) {
                // Re-read the route: a notification can outlive the headset connection.
                routeMonitor?.refresh()
                useSpeakerForRoute(userTapped = true)
            }
            return if (mutableRecording.value) START_STICKY else {
                stopSelf(startId)
                START_NOT_STICKY
            }
        }
        if (mutableRecording.value) return START_STICKY
        if (intent?.action != ACTION_START || AudioTestSession.isActive || WhatsAppAudioTest.blocksRecording) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!authorized(intent)) {
            stopSelf()
            return START_NOT_STICKY
        }

        mutableRecording.value = true
        if (!showForegroundNotification()) return START_NOT_STICKY
        captureJob = scope.launch { operations.withLock { startCallRecording(intent) } }
        return START_STICKY
    }

    private suspend fun startCallRecording(intent: Intent) {
        if (!authorized(intent)) { releaseCapture(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        callIntent = intent
        mutableLevels.value = emptyList()
        val type = CallType.fromName(intent.getStringExtra(EXTRA_CALL_TYPE))
        val normalSource = settings.normalSource(type)
        autoSpeaker = SpeakerDecision.shouldEnable(
            settings.autoSpeaker, intent.getBooleanExtra(EXTRA_AUTO_SPEAKER, false), AudioTestSession.isActive
        )
        speakerConfirmed = autoSpeaker && intent.getBooleanExtra(EXTRA_SPEAKER_CONFIRMED, false)
        val id = intent.getStringExtra(EXTRA_ID) ?: UUID.randomUUID().toString()
        val prepared = preparedRecorder?.takeIf { preparedId == id && preparedApp == intent.getStringExtra(EXTRA_CALL_APP) }
        if (prepared == null) discardPrepared()
        else recorder = prepared // Own cleanup even if foreground notification/route startup fails.
        val output = preparedOutput?.takeIf { prepared != null } ?: store.newFile(id)
        preparationTimeout.removeCallbacks(preparationExpired)
        preparedRecorder = null
        preparedId = null
        preparedApp = null
        preparedOutput = null
        val connectionPoint = intent.getLongExtra(EXTRA_CONNECTED_AT, SystemClock.elapsedRealtime())
            .coerceIn(0, SystemClock.elapsedRealtime())
        val bufferedMs = if (prepared != null) (SystemClock.elapsedRealtime() - connectionPoint).coerceIn(0, 2_000) else 0
        activeRecording = Recording(id, output.absolutePath, System.currentTimeMillis() - bufferedMs, source = normalSource, callType = type,
            callerLabel = intent.getStringExtra(EXTRA_CALLER_LABEL) ?: "Unknown caller",
            callApp = intent.getStringExtra(EXTRA_CALL_APP), callerName = intent.getStringExtra(EXTRA_CALLER_NAME),
            callerNumber = intent.getStringExtra(EXTRA_CALLER_NUMBER))
        val app = CallApp.entries.find { it.name == activeRecording?.callApp }
        CallConsentCoordinator.caller(app, intent.getStringExtra(EXTRA_CALL_SESSION))?.let { caller ->
            activeRecording = activeRecording?.withCaller(caller)
        }
        store.save(activeRecording!!)
        startedAt = activeRecording!!.createdAt
        mutableActiveCall.value = ActiveCall(id, activeRecording?.callApp, activeRecording!!.displayCaller, SystemClock.elapsedRealtime() - bufferedMs,
            callerNumber = activeRecording?.secondaryCallerNumber)
        routeMonitor = AudioRouteMonitor(getSystemService(AudioManager::class.java)) { }.apply {
            bluetoothNamesAllowed = { this@RecordingService.bluetoothNamesAllowed() }
            onDeviceChanged = { device -> audioDeviceChanged(device) }
        }
        routeMonitor?.start()
        if (type == CallType.WHATSAPP) {
            voipCallEnded = false
            callMonitor = VoipCallMonitor(getSystemService(AudioManager::class.java), { recorder?.level ?: 0 }, onEnded = {
                voipCallEnded = true
                DetectionDiagnostics.record(DetectionEvent.CALL_ENDED, app)
                stopRecording()
            }).also { it.start() }
        }

        if (!showForegroundNotification()) { releaseCapture(); return }
        if (autoSpeaker && !speakerConfirmed) enableSpeakerFallback()

        if (prepared != null) {
            if (withContext(Dispatchers.IO) { prepared.start(intent.getLongExtra(EXTRA_CONNECTED_AT, SystemClock.elapsedRealtime())) }) {
                DetectionDiagnostics.record(DetectionEvent.RECORDING_STARTED)
                activeRecording = activeRecording?.copy(source = prepared.source,
                    captureNote = "Mono microphone capture; includes the other side as the microphone hears it",
                    peakLevel = 0, themPeakLevel = 0)
                activeRecording?.let(store::save)
                startMeter(prepared)
                return
            }
            withContext(Dispatchers.IO) { prepared.stop() }
            recorder = null
        }

        val status = ShizukuController.status(this)
        val savedSource = settings.savedSource(type)
        val builtIn = settings.selfAdbEnabled && SelfAdbController.status.value.state == SelfAdbState.CONNECTED
        // WhatsApp uses one mono mic file, including the other side only as the mic hears it.
        // Shell fallback can need separate AAC portions, so it is reserved for phone calls.
        val shellSources = if (type == CallType.WHATSAPP) emptyList() else
            ShizukuSources.fallbackOrder(type, settings.preferredSource(type), Build.VERSION.SDK_INT, Build.MANUFACTURER)
        val candidates = buildList<ShellRecorderClient> {
            if (shellSources.isNotEmpty()) {
                if (builtIn) add(SelfAdbRecorderClient())
                if (ShizukuRecordingDecision.useShizuku(settings.shizukuEnabled, status, savedSource)) add(ShizukuRecorderClient(this@RecordingService))
            }
        }
        for (client in candidates) {
            shellRecorder = client
            try {
                client.bind()
                if (!authorized(intent)) { releaseCapture(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
                val shell = client.start(shellSources, output)
                if (shell.started && shell.running && shell.error == null) {
                    DetectionDiagnostics.record(DetectionEvent.RECORDING_STARTED)
                    updateShellMetadata(shell)
                    monitorShell(client, output, type)
                    return
                }
                fallbackNote(shell.error ?: "Shizuku could not start an audio source")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { fallbackNote(getString(if (client is SelfAdbRecorderClient) R.string.adb_capture_error else R.string.shizuku_capture_error)) }
            client.close()
            shellRecorder = null
        }
        if (type != CallType.WHATSAPP && candidates.isEmpty() && settings.shizukuEnabled && (savedSource == null || ShizukuSources.isShizuku(savedSource))) {
            fallbackNote(status.label)
        }
        startNormal(output, type)
    }

    private fun fallbackNote(reason: String) {
        activeRecording = activeRecording?.copy(fallbackReason = "$reason. Used the normal accessibility-assisted audio method; speaker preference unchanged.")
        activeRecording?.let(store::save)
    }

    private fun updateShellMetadata(status: ShellCaptureStatus) {
        activeRecording = activeRecording?.copy(
            source = status.source, peakLevel = status.peak, themPeakLevel = status.themPeak,
            captureNote = if (status.source == ShizukuSources.VOICE_CALL) "${shellRecorder?.modeLabel} · combined call audio"
                else "${shellRecorder?.modeLabel} · stereo: left = You, right = Them"
        )
        activeRecording?.let(store::save)
    }

    private fun monitorShell(client: ShellRecorderClient, output: File, type: CallType) {
        testJob = scope.launch {
            while (shellRecorder === client && activeRecording != null) {
                delay(500)
                val status = try { client.status() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
                val failed = status == null || !status.running || status.error != null
                if (!failed) publishLevel(status!!.level)
                if (!failed && !ShizukuRecordingDecision.shouldFallback(status!!.elapsedMs, status.themPeak)) continue
                operations.withLock {
                    if (shellRecorder !== client) return@withLock
                    status?.let(::updateShellMetadata)
                    val reason = when {
                        failed -> status?.error ?: "${client.modeLabel} disconnected during recording"
                        status?.remoteMeterAvailable == false -> "${client.modeLabel} VOICE_CALL had no independent downlink meter, so the other side could not be verified"
                        else -> "${client.modeLabel} other-side stream was silent during the first 5 seconds"
                    }
                    // Preserve the shell portion; the normal recorder may use a different AAC format.
                    val stopped = client.stop()
                    client.close()
                    shellRecorder = null
                    var continuation = output
                    activeRecording?.let { saved ->
                        if (output.length() > 32) {
                            val portionId = "${saved.id}-shizuku"
                            withContext(Dispatchers.IO) { store.seal(saved.copy(id = portionId, durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0),
                                status = if (stopped?.hasAudio == true) RecordingStatus.RECORDED else RecordingStatus.FAILED,
                                error = if (stopped?.hasAudio == true) null else "Shizuku disconnected before the audio file was finalized.",
                                  captureNote = "${saved.captureNote}. Shell portion before fallback; continuation saved separately.", fallbackReason = reason)) }
                            callPortions += portionId
                        }
                        continuation = store.newFile("${saved.id}-fallback")
                        activeRecording = saved.copy(filePath = continuation.absolutePath)
                        startedAt = System.currentTimeMillis()
                    }
                    fallbackNote(reason)
                    startNormal(continuation, type)
                }
                return@launch
            }
        }
    }

    private suspend fun startNormal(output: File, type: CallType) {
        if (callIntent?.let { !authorized(it) } == true) {
            releaseCapture()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val setup = if (type == CallType.WHATSAPP) settings.whatsAppRecordingSetup else null
        val available = AudioSourceSupport.available(this)
        val order = if (setup != null) WhatsAppRecording.sourceOrder(setup.source, available)
            else ShizukuRecordingDecision.normalOrder(settings.normalSource(type), available)
        val callApp = CallApp.entries.find { it.name == activeRecording?.callApp }
        val failures = mutableListOf<String>()
        // WhatsApp handles startup failures and silence inside one PCM input and one muxer.
        for (source in if (setup != null) order.take(1) else order) {
            val capture = AudioCaptureRecorder(output, source,
                sampleRate = if (setup != null) 48_000 else 44_100, gain = setup?.gain ?: 1,
                hints = if (setup?.hints == true) ({ VendorAudioHints.lease(this) }) else null,
                silenceSources = order.takeIf { setup != null }, onSilenceSwitch = { _, next ->
                    DetectionDiagnostics.silenceSwitch(next, callApp)
                })
            recorder = capture
            if (withContext(Dispatchers.IO) { capture.start() }) {
                DetectionDiagnostics.record(DetectionEvent.RECORDING_STARTED)
                activeRecording = activeRecording?.copy(source = capture.source,
                    captureNote = if (setup != null) "Mono microphone capture; includes the other side as the microphone hears it" else "Normal accessibility-assisted audio capture",
                    peakLevel = 0, themPeakLevel = 0)
                activeRecording?.let(store::save)
                startMeter(capture)
                return
            }
            failures += "${AudioSources.name(source)}: ${capture.error ?: "unavailable"}"
            withContext(Dispatchers.IO) { capture.stop() }
            recorder = null
            if (!capture.isTerminated) break
        }
        activeRecording = activeRecording?.copy(status = RecordingStatus.FAILED, error = failures.joinToString("; "))
        releaseCapture()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startMeter(capture: AudioCaptureRecorder) {
        meterJob?.cancel()
        meterJob = scope.launch {
            while (recorder === capture && mutableRecording.value) {
                if (activeRecording?.source != capture.source) {
                    activeRecording = activeRecording?.copy(source = capture.source,
                        fallbackReason = "Digital silence for the first 3 seconds; switched to ${AudioSources.name(capture.source)} in the same audio file.")
                    activeRecording?.let(store::save)
                }
                publishLevel(capture.level)
                delay(150)
            }
        }
    }

    private fun prepareCall(intent: Intent) {
        if (mutableRecording.value || captureJob?.isActive == true || preparedId == intent.getStringExtra(EXTRA_ID)) return
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val app = intent.getStringExtra(EXTRA_CALL_APP) ?: return
        val callApp = CallApp.entries.find { it.name == app } ?: return
        if (!CallConsentCoordinator.canPrepare(this, callApp, id)) { stopSelf(latestStartId); return }
        val setup = settings.whatsAppRecordingSetup
        val order = WhatsAppRecording.sourceOrder(setup.source, AudioSourceSupport.available(this))
        discardPrepared()
        val output = store.newFile(id)
        val candidate = AudioCaptureRecorder(output, order.first(),
            sampleRate = 48_000, gain = setup.gain,
            hints = if (setup.hints) ({ VendorAudioHints.lease(this) }) else null,
            silenceSources = order, onSilenceSwitch = { _, next -> DetectionDiagnostics.silenceSwitch(next, callApp) })
        preparedId = id
        preparedApp = app
        preparedOutput = output
        preparedRecorder = candidate
        if (!showForegroundNotification()) { discardPrepared(); return }
        preparationTimeout.postDelayed(preparationExpired, 120_000)
        captureJob = scope.launch {
            operations.withLock {
                val ready = withContext(Dispatchers.IO) { candidate.prepare() }
                if (!ready || (!CallConsentCoordinator.canPrepare(this@RecordingService, callApp, id) &&
                        !CallConsentCoordinator.canStart(this@RecordingService, callApp, id))) {
                    discardPrepared()
                    if (!mutableRecording.value) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(latestStartId) }
                }
            }
        }
    }

    private fun discardPrepared() {
        preparationTimeout.removeCallbacks(preparationExpired)
        val id = preparedId
        val output = preparedOutput
        preparedRecorder?.stop()
        preparedRecorder = null
        preparedId = null
        preparedApp = null
        preparedOutput = null
        if (id != null && output != null) store.discardCapture(Recording(id, output.absolutePath, System.currentTimeMillis()))
    }

    private fun showForegroundNotification(): Boolean {
        val notification = buildNotification()
        try {
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        } catch (failure: RuntimeException) {
            DetectionDiagnostics.record(when {
                Build.VERSION.SDK_INT >= 31 && failure is android.app.ForegroundServiceStartNotAllowedException -> DetectionEvent.FGS_START_BLOCKED
                failure is SecurityException -> DetectionEvent.MICROPHONE_PERMISSION_BLOCKED
                else -> DetectionEvent.START_FAILED
            })
            mutableRecording.value = false
            stopSelf()
            return false
        }
        return true
    }

    private suspend fun startAudioTest(intent: Intent) {
        val source = intent.getIntExtra(EXTRA_SOURCE, -1)
        if (!AudioTestSession.isActive || !intent.getBooleanExtra(EXTRA_SPEAKER_OFF_CONFIRMED, false) ||
            (source !in AudioSourceSupport.available(this) && source !in ShizukuSources.availableFor(settings.testCallType, Build.VERSION.SDK_INT, Build.MANUFACTURER))
        ) {
            if (recorder == null && shellRecorder == null) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
            return
        }
        if (testSource != null) return
        releaseCapture()
        if (!AudioTestSession.isActive) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(latestStartId)
            return
        }
        settings.autoSpeaker = false
        autoSpeaker = false
        speakerConfirmed = false
        testSource = source
        val output = File(cacheDir, "audio-test-$source-${UUID.randomUUID()}.m4a")
        AudioTestSession.start(source, output.absolutePath)
        if (!showForegroundNotification()) { releaseCapture(); return }
        mutableRecording.value = true
        var shellStatus: ShellCaptureStatus? = null
        try {
            if (ShizukuSources.isShizuku(source)) {
                val builtIn = settings.selfAdbEnabled && SelfAdbController.status.value.state == SelfAdbState.CONNECTED
                check(settings.labEnabled && (builtIn || ShizukuRecordingDecision.useShizuku(true, ShizukuController.status(this)))) { "Lab audio is not connected." }
                val client: ShellRecorderClient = if (builtIn) SelfAdbRecorderClient() else ShizukuRecorderClient(this)
                shellRecorder = client
                client.bind()
                shellStatus = client.start(listOf(source), output)
                check(shellStatus.started && shellStatus.running && shellStatus.error == null) { shellStatus.error ?: "Shell source could not start" }
            } else {
                val capture = AudioCaptureRecorder(output, source)
                recorder = capture
                check(withContext(Dispatchers.IO) { capture.start() }) { capture.error ?: "Audio source could not start" }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            AudioTestSession.finish(source, false, getString(com.callscribe.app.R.string.audio_test_error))
            testSource = null
            releaseCapture()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        testJob = scope.launch {
            delay(4_000)
            operations.withLock {
                if (testSource != source) return@withLock
                val capture = recorder
                withContext(Dispatchers.IO) { capture?.stop() }
                shellStatus = shellRecorder?.stop() ?: shellStatus
                val hasAudio = if (ShizukuSources.isShizuku(source)) shellStatus?.hasAudio == true && output.length() >= 32 else capture?.hasAudio == true
                AudioTestSession.finish(source, hasAudio, shellStatus?.error ?: capture?.error,
                    shellStatus?.peak ?: capture?.peak ?: 0, shellStatus?.themPeak ?: 0, shellStatus?.remoteMeterAvailable ?: true)
                shellRecorder?.close()
                shellRecorder = null
                recorder = null
                testSource = null
                mutableRecording.value = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun publishLevel(level: Int) {
        mutableLevels.value = (mutableLevels.value + (level / 32768f).coerceIn(0f, 1f)).takeLast(20)
    }

    private fun stopRecording(discard: Boolean = false) {
        callMonitor?.close()
        callMonitor = null
        discardRequested = discardRequested || discard
        val stopId = latestStartId
        captureJob?.cancel()
        testJob?.cancel()
        scope.launch {
            operations.withLock {
                releaseCapture()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(stopId)
            }
        }
    }

    private suspend fun releaseCapture() {
        callMonitor?.close()
        callMonitor = null
        routeMonitor?.close()
        routeMonitor = null
        meterJob?.cancel()
        meterJob = null
        if (testJob !== currentCoroutineContext()[Job]) testJob?.cancel()
        testJob = null
        withContext(NonCancellable) {
            if (activeRecording == null && preparedId != null) discardPrepared()
            try {
                val normal = recorder
                if (normal != null) withContext(Dispatchers.IO) { normal.stop() }
                activeRecording = activeRecording?.let { recording ->
                    if (normal == null) recording else recording.copy(
                        source = normal.source,
                        peakLevel = normal.peak,
                        status = if (normal.hasAudio) recording.status else RecordingStatus.FAILED,
                        error = if (normal.hasAudio) recording.error else normal.error ?: recording.error ?: "Audio source produced no usable recording"
                    )
                }
                if (shellRecorder != null) {
                    val finalStatus = shellRecorder?.stop()
                    finalStatus?.let(::updateShellMetadata)
                    if (finalStatus?.hasAudio != true) activeRecording = activeRecording?.copy(
                        status = RecordingStatus.FAILED, error = finalStatus?.error ?: "Shizuku produced no finalized audio file"
                    )
                }
                shellRecorder?.close()
            } finally {
                recorder = null
                shellRecorder = null
                mutableRecording.value = false
                restoreSpeakerFallback()
            }
            activeRecording?.let { recording ->
                val duration = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
                withContext(Dispatchers.IO) {
                    if (discardRequested || excludedByRules(recording)) {
                        store.discardCapture(recording)
                        store.all().filter { it.id in callPortions }.forEach(store::discardCapture)
                    } else {
                        val finished = store.seal(CallerResolution.resolve(this@RecordingService, recording.copy(durationMs = duration)))
                        if (finished.status != RecordingStatus.FAILED) com.callscribe.app.notifications.AppNotifications.saved(this@RecordingService, finished)
                        if (finished.callApp == CallApp.PHONE.name) CallerResolution.enqueue(this@RecordingService, finished.id)
                        com.callscribe.app.upload.RecordingProcessing.enqueueIfConfigured(this@RecordingService, finished)
                        store.all().filter { it.id in callPortions }.forEach {
                            com.callscribe.app.upload.RecordingProcessing.enqueueIfConfigured(this@RecordingService, it)
                        }
                    }
                }
            }
            activeRecording = null
            mutableActiveCall.value = null
            mutableLevels.value = emptyList()
            discardRequested = false
            callPortions.clear()
            callIntent?.let { intent ->
                CallApp.entries.find { it.name == intent.getStringExtra(EXTRA_CALL_APP) }?.let { app ->
                    if (voipCallEnded || settings.whatsAppPaymentPaused)
                        CallConsentCoordinator.finished(this@RecordingService, app, intent.getStringExtra(EXTRA_CALL_SESSION))
                    else CallConsentCoordinator.skip(this@RecordingService, app, intent.getStringExtra(EXTRA_CALL_SESSION))
                }
            }
            callIntent = null
            voipCallEnded = false
            testSource?.let { AudioTestSession.interrupt(it) }
            testSource = null
            if (settings.whatsAppPaymentPaused) WhatsAppPaymentSafety.showPaused(this@RecordingService)
        }
    }

    private fun speakerAllowed(): Boolean =
        SpeakerDecision.shouldEnable(settings.autoSpeaker, autoSpeaker, AudioTestSession.isActive || WhatsAppAudioTest.blocksRecording)

    private fun applyCaller(id: String, caller: CallerIdentity) {
        val recording = activeRecording?.takeIf { it.id == id } ?: return
        if (excludedByRules(recording.withCaller(recording.caller.keepFirstGood(caller)))) {
            stopRecording(discard = true)
            return
        }
        if (recording.withCaller(recording.caller.keepFirstGood(caller)) == recording) return
        scope.launch { operations.withLock {
            // Serialise with sealing/fallback, and update current metadata so a late label cannot restore a staging path.
            val updated = store.update(id) { current -> current.withCaller(current.caller.keepFirstGood(caller)) } ?: return@withLock
            activeRecording?.takeIf { it.id == id }?.let { activeRecording = it.withCaller(updated.caller) }
            mutableActiveCall.value?.takeIf { it.id == id }?.let { call ->
                mutableActiveCall.value = call.copy(callerLabel = updated.displayCaller, callerNumber = updated.secondaryCallerNumber)
            }
        } }
    }

    private fun audioRouteChanged(route: AudioRoute) {
        val device = ActiveAudioRoute.device(getSystemService(AudioManager::class.java), bluetoothNamesAllowed())
        audioDeviceChanged(device.copy(route = route))
    }

    private fun bluetoothNamesAllowed(): Boolean = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun audioDeviceChanged(device: com.callscribe.app.core.AudioDeviceSnapshot) {
        val route = device.route
        val recording = activeRecording ?: return
        val call = mutableActiveCall.value ?: return
        val timeline = AudioRouteTimeline.append(recording.routeTimeline, route, call.elapsedAt(SystemClock.elapsedRealtime()), device.productName, device.usb)
        activeRecording = recording.copy(routeTimeline = timeline, earbudsNote = EarbudsWarning.note(recording.callType, timeline))
        activeRecording?.let(store::save)
        mutableActiveCall.value = call.copy(route = route)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification())
        useSpeakerForRoute(userTapped = false)
    }

    private fun useSpeakerForRoute(userTapped: Boolean) {
        if (!mutableRecording.value || testSource != null || activeRecording?.callType != CallType.WHATSAPP) return
        if (!SpeakerDecision.shouldSwitchRoute(mutableActiveCall.value?.route, settings.autoSpeaker, userTapped,
                AudioTestSession.isActive || WhatsAppAudioTest.blocksRecording)) return
        if (!userTapped) autoSpeaker = true
        enableSpeakerFallback(userRequested = userTapped)
    }

    private fun authorized(intent: Intent): Boolean {
        if (intent.getBooleanExtra(EXTRA_MANUAL, false)) return true
        val app = CallApp.entries.find { it.name == intent.getStringExtra(EXTRA_CALL_APP) } ?: return false
        return CallConsentCoordinator.canStart(this, app, intent.getStringExtra(EXTRA_CALL_SESSION))
    }

    private fun excludedByRules(recording: Recording): Boolean {
        val app = CallApp.entries.find { it.name == recording.callApp } ?: return false
        val caller = recording.caller.keepFirstGood(CallConsentCoordinator.caller(app, recording.id) ?: CallerIdentity())
        return settings.rules.decide(caller, app) == com.callscribe.app.core.RuleDecision.SKIP
    }

    private fun enableSpeakerFallback(userRequested: Boolean = false) {
        if (!userRequested && !speakerAllowed()) return
        val audioManager = getSystemService(AudioManager::class.java) ?: return
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val speaker = audioManager.availableCommunicationDevices
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } ?: return
                if (!userRequested && !speakerAllowed()) return
                val previous = audioManager.communicationDevice
                if (audioManager.setCommunicationDevice(speaker)) {
                    if (!speakerFallbackRequested) previousCommunicationDevice = previous
                    speakerFallbackRequested = true
                }
            } else {
                if (!userRequested && !speakerAllowed()) return
                @Suppress("DEPRECATION")
                if (!speakerFallbackRequested) previousSpeakerphoneOn = audioManager.isSpeakerphoneOn
                speakerFallbackRequested = true
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = true
            }
            routeMonitor?.refresh()
        } catch (_: RuntimeException) { /* The call app may reject routing; the user can use its control. */ }
    }

    private fun restoreSpeakerFallback() {
        if (!speakerFallbackRequested) return
        speakerFallbackRequested = false
        val audioManager = getSystemService(AudioManager::class.java) ?: return
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                if (audioManager.communicationDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                    val previous = previousCommunicationDevice?.takeIf { saved ->
                        audioManager.availableCommunicationDevices.any { it.id == saved.id }
                    }
                    if (previous == null || !audioManager.setCommunicationDevice(previous)) audioManager.clearCommunicationDevice()
                }
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = previousSpeakerphoneOn
            }
        } catch (_: RuntimeException) { /* Routing is owned by the call app. */ }
        previousCommunicationDevice = null
    }

    private fun buildNotification(): Notification {
        val strings = com.callscribe.app.notifications.AppNotifications.localized(this)
        val voip = testSource == null && activeRecording?.callType == CallType.WHATSAPP
        val paymentPaused = voip && settings.whatsAppPaymentPaused
        val earbuds = testSource == null && activeRecording?.callType == CallType.WHATSAPP && mutableActiveCall.value?.route?.earbuds == true
        val baseMessage = if (testSource != null) {
            getString(R.string.notification_test, getString(AudioSourceSupport.label(testSource!!)))
        } else if (preparedId != null && !mutableRecording.value) {
            strings.getString(R.string.notification_waiting_for_answer)
        } else if (earbuds) {
            getString(R.string.notification_earbuds) + ". " + getString(R.string.notification_recording)
        } else if (speakerAllowed() && !speakerConfirmed) {
            getString(R.string.notification_speaker)
        } else {
            getString(R.string.notification_recording)
        }
        val message = if (paymentPaused) strings.getString(R.string.payment_recording_continues) else baseMessage
        val expanded = if (paymentPaused) "$message\n$baseMessage\n${strings.getString(R.string.payment_reopen_tip)}" else message
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(strings.getString(if (testSource != null) R.string.notification_test_title else if (preparedId != null && !mutableRecording.value) R.string.notification_waiting_title else if (voip) R.string.payment_recording_title else R.string.recording))
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expanded))
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        if (voip) {
            if (paymentPaused) builder.addAction(0, PaymentApps.reopenLabel(this), PaymentApps.reopenPendingIntent(this))
            else if (com.callscribe.app.accessibility.CallAccessibilityService.connected.value)
                builder.addAction(0, strings.getString(R.string.payment_pause), WhatsAppPaymentSafety.pausePendingIntent(this))
        }
        builder.addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.stop),
                PendingIntent.getService(
                    this, 1, Intent(this, RecordingService::class.java).setAction(ACTION_STOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        if (earbuds) builder.addAction(
            android.R.drawable.ic_lock_silent_mode_off, getString(R.string.use_speaker),
            PendingIntent.getService(this, 2,
                Intent(this, RecordingService::class.java).setAction(ACTION_USE_SPEAKER)
                    .setData(android.net.Uri.parse("callscribe://recording/${activeRecording!!.id}/speaker"))
                    .putExtra(EXTRA_ID, activeRecording!!.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        )
        return builder.build()
    }

    private fun refreshPaymentNotification(): Boolean {
        if (!mutableRecording.value || activeRecording?.callType != CallType.WHATSAPP) return false
        try { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification()) }
        catch (_: RuntimeException) { /* Denying notifications must never interrupt the active microphone. */ }
        return true
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.channel_recording), NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        recorder?.restoreHints()
        preparedRecorder?.restoreHints()
        preparationTimeout.removeCallbacks(preparationExpired)
        captureJob?.cancel()
        testJob?.cancel()
        speakerSettingObserver?.close()
        rulesObserver?.close()
        routeMonitor?.close()
        routeMonitor = null
        callMonitor?.close()
        callMonitor = null
        restoreSpeakerFallback()
        scope.launch {
            operations.withLock { releaseCapture() }
            serviceActive = false
            scope.cancel()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private var instance: RecordingService? = null
        fun updateCaller(id: String, caller: CallerIdentity) { instance?.applyCaller(id, caller) }
        fun isPreparing(app: CallApp): Boolean = instance?.preparedApp == app.name
        fun refreshPaymentNotification(): Boolean = instance?.refreshPaymentNotification() == true
        @Volatile var serviceActive: Boolean = false
            private set
        private val mutableRecording = MutableStateFlow(false)
        val isRecording = mutableRecording.asStateFlow()
        private val mutableActiveCall = MutableStateFlow<ActiveCall?>(null)
        val activeCall = mutableActiveCall.asStateFlow()
        private val mutableLevels = MutableStateFlow<List<Float>>(emptyList())
        val levels = mutableLevels.asStateFlow()
        const val ACTION_START = "com.callscribe.app.action.START_RECORDING"
        const val ACTION_PREPARE_CALL = "com.callscribe.app.action.PREPARE_CALL"
        const val ACTION_STOP = "com.callscribe.app.action.STOP_RECORDING"
        const val ACTION_DISCARD = "com.callscribe.app.action.DISCARD_RECORDING"
        const val EXTRA_DISCARD = "discardExcludedCall"
        const val ACTION_STOP_CALL = "com.callscribe.app.action.STOP_CALL_RECORDING"
        const val ACTION_SPEAKER_CONFIRMED = "com.callscribe.app.action.SPEAKER_CONFIRMED"
        const val ACTION_USE_SPEAKER = "com.callscribe.app.action.USE_SPEAKER"
        const val ACTION_PREPARE_AUDIO_TESTS = "com.callscribe.app.action.PREPARE_AUDIO_TESTS"
        const val ACTION_START_AUDIO_TEST = "com.callscribe.app.action.START_AUDIO_TEST"
        const val ACTION_STOP_AUDIO_TEST = "com.callscribe.app.action.STOP_AUDIO_TEST"
        const val EXTRA_SOURCE = "audioSource"
        const val EXTRA_AUTO_SPEAKER = "autoSpeaker"
        const val EXTRA_SPEAKER_CONFIRMED = "speakerConfirmed"
        const val EXTRA_ID = "recordingId"
        const val EXTRA_SPEAKER_OFF_CONFIRMED = "speakerOffConfirmed"
        const val EXTRA_CALL_TYPE = "callType"
        const val EXTRA_CALLER_LABEL = "callerLabel"
        const val EXTRA_CALLER_NAME = "callerName"
        const val EXTRA_CALLER_NUMBER = "callerNumber"
        const val EXTRA_CALL_APP = "callApp"
        const val EXTRA_CALL_SESSION = "callSession"
        const val EXTRA_CONNECTED_AT = "connectedAtMs"
        const val EXTRA_MANUAL = "manual"
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 17
    }
}
