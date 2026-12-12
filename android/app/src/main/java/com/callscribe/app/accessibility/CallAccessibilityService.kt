package com.callscribe.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallScreenDetection
import com.callscribe.app.core.CallScreenNode
import com.callscribe.app.core.CallSignals
import com.callscribe.app.core.DetectedCall
import com.callscribe.app.core.CallerIdentity
import com.callscribe.app.core.SpeakerDecision
import com.callscribe.app.core.SpeakerToggle
import com.callscribe.app.core.SpeakerToggleState
import com.callscribe.app.data.AppSettings
import com.callscribe.app.recording.AudioTestSession
import com.callscribe.app.recording.RecordingService
import com.callscribe.app.recording.WhatsAppAudioTest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

@Suppress("DEPRECATION") // Nodes still need recycling on the supported Android 8–12 releases.
class CallAccessibilityService : AccessibilityService() {
    private lateinit var settings: AppSettings
    private var speakerSettingObserver: AutoCloseable? = null
    private var rulesObserver: AutoCloseable? = null
    private var callActive = false
    private var callPackage: String? = null
    private var recordingId: String? = null
    private var preparedApp: CallApp? = null
    private var autoSpeaker = false
    private var speakerClickAttempted = false
    private var speakerConfirmed = false
    private var speakerRetryDeadline = 0L
    private var signals = CallSignals()
    private var audioSignals: CallAudioSignals? = null
    private val handler = Handler(Looper.getMainLooper())
    private val heartbeat = object : Runnable {
        override fun run() {
            if (instance !== this@CallAccessibilityService) return
            DetectionDiagnostics.beat()
            DetectionDiagnostics.record(DetectionEvent.HEARTBEAT)
            handler.postDelayed(this, DetectionHealth.HEARTBEAT_INTERVAL_MS)
        }
    }
    private val signalPoll = object : Runnable {
        override fun run() {
            if (instance !== this@CallAccessibilityService) return
            sampleSignals()
            handler.postDelayed(this, 1_000)
        }
    }
    private val speakerRetry = object : Runnable {
        override fun run() {
            if (!shouldTrySpeaker()) return
            rootInActiveWindow?.let { root ->
                try {
                    if (root.packageName?.toString() == callPackage) {
                        if (CallScreenDetection.detect(CallPackageResolver.detectionPackage(root.packageName?.toString()), collectNodes(root)) != null) updateSpeaker(root)
                    }
                } finally {
                    root.recycle()
                }
            }
            val remaining = speakerRetryDeadline - SystemClock.uptimeMillis()
            if (shouldTrySpeaker() && remaining > 0) {
                handler.postDelayed(this, minOf(SPEAKER_RETRY_INTERVAL_MS, remaining))
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        settings = AppSettings(this)
        DetectionDiagnostics.initialize(this)
        speakerSettingObserver = settings.observeAutoSpeaker { enabled ->
            if (!enabled) {
                autoSpeaker = false
                handler.removeCallbacks(speakerRetry)
            }
        }
        rulesObserver = settings.observeRules { handler.post {
            if (CallPackageResolver.fromPackage(callPackage) !in settings.selectedApps && callActive) stopRecording()
            applySelectedPackages()
        } }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        mutableConnected.value = true
        DetectionDiagnostics.connected(true)
        applySelectedPackages()
        audioSignals?.close()
        audioSignals = CallAudioSignals(this, handler) { sampleSignals() }
        handler.removeCallbacks(heartbeat)
        handler.postDelayed(heartbeat, DetectionHealth.HEARTBEAT_INTERVAL_MS)
        handler.removeCallbacks(signalPoll)
        handler.post(signalPoll)
        com.callscribe.app.payments.WhatsAppPaymentSafety.connected(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        // Only the package from an already delivered window event is used; never read payment-app nodes.
        if (!settings.whatsAppPaymentPaused && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            com.callscribe.app.payments.PaymentApps.foreground(this, event.packageName?.toString())
        sampleSignals()
    }

    private fun sampleSignals() {
        if (instance !== this || settings.whatsAppPaymentPaused) return
        val root = rootInActiveWindow
        try {
            val packageName = root?.packageName?.toString()
            val app = CallPackageResolver.fromPackage(packageName)?.takeIf { packageName in allowedPackages() }
            val nodes = if (root != null && app != null) collectNodes(root) else emptyList()
            val screen = CallScreenDetection.detect(CallPackageResolver.detectionPackage(packageName), nodes)
            val incoming = CallScreenDetection.incoming(CallPackageResolver.detectionPackage(packageName), nodes)
            val connection = CallScreenDetection.connection(CallPackageResolver.detectionPackage(packageName), nodes)
            val notifications = CallNotifications.calls.values.filter { it.app in settings.selectedApps }.groupBy { it.app }
                .mapValues { (_, calls) -> calls.fold(CallerIdentity()) { caller, call -> caller.keepFirstGood(call.caller) } }
            val ringingNotifications = CallNotifications.calls.values.filter { it.ringing }.map { it.app }.toSet()
            val detected = signals.update(audioSignals?.communicating == true, app, screen,
                notifications.keys, audioSignals?.activeApps().orEmpty(), notifications, incoming, connection,
                SystemClock.elapsedRealtime(), ringingNotifications)
                ?.takeIf { it.app in settings.selectedApps }
            val preparing = signals.preparing?.takeIf { it.app in settings.selectedApps }
            if (preparedApp != null && preparedApp != (detected ?: preparing)?.app) {
                preparedApp?.let { CallConsentCoordinator.end(this, it) }
                preparedApp = null
            }
            if (preparing != null && !connection.connected && !connection.ended) {
                CallConsentCoordinator.prepare(this, preparing.app, preparing.caller)?.let {
                    preparedApp = it.app
                }
            }
            when {
                detected == null && callActive -> stopRecording()
                connection.ended -> {
                    val ended = app ?: preparedApp
                    ended?.let { CallConsentCoordinator.end(this, it) }
                    preparedApp = null
                }
                detected != null && (!callActive || CallPackageResolver.fromPackage(callPackage) != detected.app) -> {
                    if (callActive) stopRecording()
                    startRecording(root, detected)
                }
                detected != null -> {
                    // Some apps publish the contact label after the call controls appear.
                    recordingId = CallConsentCoordinator.observe(this, detected.app, detected.caller, connected = true,
                        connectedAtMs = detected.connectedAtMs)?.id
                    if (root != null && screen != null && detected.app in setOf(CallApp.WHATSAPP, CallApp.WHATSAPP_BUSINESS)) updateSpeaker(root)
                }
            }
        } finally {
            root?.recycle()
        }
    }

    internal fun collectNodes(root: AccessibilityNodeInfo): List<CallScreenNode> {
        val pkg = root.packageName?.toString()?.takeIf { it in allowedPackages() } ?: return emptyList()
        return buildList { appendNodes(root, this, false, null, pkg) }
    }

    private fun appendNodes(node: AccessibilityNodeInfo, output: MutableList<CallScreenNode>, parentClickable: Boolean, parentIndex: Int?, pkg: String) {
        if (node.packageName?.toString() != pkg) return
        val clickable = node.isClickable || parentClickable
        val index = output.size
        output += CallScreenNode(node.text?.toString().orEmpty(), node.contentDescription?.toString().orEmpty(), node.viewIdResourceName.orEmpty(), clickable,
            node.isVisibleToUser, parentIndex)
        for (index in 0 until node.childCount) node.getChild(index)?.let { child ->
            try {
                appendNodes(child, output, clickable, index, pkg)
            } finally {
                child.recycle()
            }
        }
    }

    private fun startRecording(root: AccessibilityNodeInfo?, detected: DetectedCall) {
        preparedApp = null
        callActive = true
        callPackage = root?.packageName?.toString()?.takeIf { CallPackageResolver.fromPackage(it) == detected.app }
            ?: detected.app.packages.first()
        DetectionDiagnostics.record(DetectionEvent.CALL_DETECTED, detected.app)
        autoSpeaker = SpeakerDecision.shouldEnable(settings.autoSpeaker, requested = true,
            testInProgress = AudioTestSession.isActive || WhatsAppAudioTest.blocksRecording)
        speakerClickAttempted = false
        speakerConfirmed = false
        speakerRetryDeadline = SystemClock.uptimeMillis() + SPEAKER_RETRY_WINDOW_MS
        val call = CallConsentCoordinator.observe(this, detected.app, detected.caller, connected = true,
            connectedAtMs = detected.connectedAtMs) { start ->
            recordingId = start.id
            // Prefer WhatsApp's own control before the recording service requests audio routing.
            speakerConfirmed = autoSpeaker && root != null && CallPackageResolver.fromPackage(root.packageName?.toString()) == detected.app &&
                detected.app in setOf(CallApp.WHATSAPP, CallApp.WHATSAPP_BUSINESS) && tryEnableSpeaker(root)
            speakerConfirmed
        }
        recordingId = call?.id
        if (detected.app in setOf(CallApp.WHATSAPP, CallApp.WHATSAPP_BUSINESS)) {
            if (root != null && CallPackageResolver.fromPackage(root.packageName?.toString()) == detected.app) updateSpeaker(root)
            if (shouldTrySpeaker()) handler.postDelayed(speakerRetry, SPEAKER_RETRY_INTERVAL_MS)
        }
    }

    private fun stopRecording() {
        val endedApp = CallPackageResolver.fromPackage(callPackage)
        DetectionDiagnostics.record(DetectionEvent.CALL_ENDED, endedApp)
        endedApp?.let { if (!foregroundOwns(it)) CallConsentCoordinator.end(this, it) }
        callActive = false
        callPackage = null
        recordingId = null
        preparedApp = null
        handler.removeCallbacks(speakerRetry)
    }

    private fun shouldTrySpeaker(): Boolean =
        callActive && autoSpeaker && !speakerConfirmed &&
            SystemClock.uptimeMillis() <= speakerRetryDeadline && speakerAllowed()

    private fun speakerAllowed(): Boolean =
        SpeakerDecision.shouldEnable(settings.autoSpeaker, autoSpeaker, AudioTestSession.isActive || WhatsAppAudioTest.blocksRecording) &&
            CallPackageResolver.fromPackage(callPackage)?.let { CallConsentCoordinator.canStart(this, it, recordingId) } == true

    private fun allowedPackages(): Set<String> {
        val apps = settings.selectedApps.intersect(setOf(CallApp.PHONE, CallApp.WHATSAPP, CallApp.WHATSAPP_BUSINESS))
        val dialer = if (CallApp.PHONE in apps) runCatching { getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage }.getOrNull() else null
        return CallPackageResolver.packages(apps, dialer)
    }

    private fun applySelectedPackages() {
        if (!::settings.isInitialized) return
        // selectedPackages supplies an unparsed sentinel when empty; never subscribe to ALL apps.
        val packages = allowedPackages()
        val current = serviceInfo ?: return
        if (current.packageNames?.toSet() != packages) setServiceInfo(android.accessibilityservice.AccessibilityServiceInfo().also {
            it.eventTypes = current.eventTypes
            it.feedbackType = current.feedbackType
            it.flags = current.flags
            it.notificationTimeout = current.notificationTimeout
            it.packageNames = packages.toTypedArray()
        })
    }

    private fun updateSpeaker(root: AccessibilityNodeInfo) {
        if (speakerRetryDeadline < SystemClock.uptimeMillis() && !speakerClickAttempted && speakerAllowed()) {
            // Consent can be granted after the initial five-second window.
            speakerRetryDeadline = SystemClock.uptimeMillis() + SPEAKER_RETRY_WINDOW_MS
        }
        if (!shouldTrySpeaker() || !tryEnableSpeaker(root)) return
        speakerConfirmed = true
        handler.removeCallbacks(speakerRetry)
        startService(
            Intent(this, RecordingService::class.java)
                .setAction(RecordingService.ACTION_SPEAKER_CONFIRMED)
                .putExtra(RecordingService.EXTRA_ID, recordingId)
        )
    }

    private fun tryEnableSpeaker(node: AccessibilityNodeInfo): Boolean {
        if (!speakerAllowed()) return false
        if (node.isVisibleToUser && node.isEnabled) {
            when (SpeakerToggle.state(node.contentDescription?.toString(), node.text?.toString(), node.isChecked, node.isSelected)) {
                SpeakerToggleState.ALREADY_ON -> return true
                SpeakerToggleState.NEEDS_ENABLE -> if (clickSpeakerControl(node)) return true
                SpeakerToggleState.NOT_SPEAKER -> Unit
            }
        }
        for (index in 0 until node.childCount) node.getChild(index)?.let { child ->
            try {
                if (tryEnableSpeaker(child)) return true
            } finally {
                child.recycle()
            }
        }
        return false
    }

    private fun clickSpeakerControl(node: AccessibilityNodeInfo): Boolean {
        var target: AccessibilityNodeInfo? = AccessibilityNodeInfo.obtain(node)
        try {
            while (target != null && target.packageName?.toString() == callPackage) {
                // The label can be a child of a checked/selected toggle.
                if (target.isChecked || target.isSelected ||
                    SpeakerToggle.state(target.contentDescription?.toString(), target.text?.toString()) == SpeakerToggleState.ALREADY_ON
                ) return true
                if (target.isClickable) {
                    if (!target.isEnabled || !target.isVisibleToUser || speakerClickAttempted || !speakerAllowed()) return false
                    // Even a failed ACTION_CLICK is never repeated within this call.
                    speakerClickAttempted = true
                    return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
                val parent = target.parent
                target.recycle()
                target = parent
            }
        } finally {
            target?.recycle()
        }
        return false
    }

    override fun onInterrupt() {
        DetectionDiagnostics.record(DetectionEvent.INTERRUPTED)
        handler.removeCallbacks(speakerRetry)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        mutableConnected.value = false
        disconnect()
        detachDetection()
        handler.removeCallbacks(speakerRetry)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        mutableConnected.value = false
        disconnect()
        detachDetection()
        handler.removeCallbacks(speakerRetry)
        speakerSettingObserver?.close()
        rulesObserver?.close()
        super.onDestroy()
    }

    companion object {
        private var instance: CallAccessibilityService? = null
        private val mutableConnected = MutableStateFlow(false)
        val connected = mutableConnected.asStateFlow()
        fun startAutomatic(intent: Intent): Boolean {
            val service = instance?.takeIf { connected.value } ?: return false
            // This live AccessibilityService supplies the Android 14+ while-in-use exemption,
            // even when the signal/consent originally arrived through another component.
            androidx.core.content.ContextCompat.startForegroundService(service, intent)
            return true
        }
        fun refreshSignals() { instance?.let { service -> service.handler.post { service.sampleSignals() } } }
        fun pauseForPayments(): Boolean {
            val service = instance?.takeIf { connected.value } ?: return false
            service.settings.whatsAppPaymentPaused = true
            service.disableSelf()
            service.detachDetection()
            mutableConnected.value = false
            service.disconnect()
            service.handler.removeCallbacks(service.speakerRetry)
            return true
        }
        private const val SPEAKER_RETRY_INTERVAL_MS = 1_000L
        private const val SPEAKER_RETRY_WINDOW_MS = 5_000L
    }

    private fun detachDetection() {
        preparedApp?.let { CallConsentCoordinator.end(this, it) }
        preparedApp = null
        val app = CallPackageResolver.fromPackage(callPackage)
        // The foreground recorder owns an active VoIP call and its end detection from here on.
        if (app != null && !(RecordingService.isRecording.value && RecordingService.activeCall.value?.callApp == app.name))
            CallConsentCoordinator.end(this, app)
        callActive = false
        callPackage = null
        recordingId = null
        signals = CallSignals()
    }

    private fun foregroundOwns(app: CallApp): Boolean = app != CallApp.PHONE && RecordingService.isRecording.value &&
        RecordingService.activeCall.value?.callApp == app.name

    private fun disconnect() {
        if (instance === this) instance = null
        DetectionDiagnostics.connected(false)
        handler.removeCallbacks(heartbeat)
        handler.removeCallbacks(signalPoll)
        audioSignals?.close()
        audioSignals = null
        com.callscribe.app.payments.WhatsAppPaymentSafety.disconnected(this)
    }
}
