package com.callscribe.app.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.callscribe.app.core.CallDetection
import com.callscribe.app.core.CallType
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallScreenDetection
import com.callscribe.app.core.CallScreenNode
import com.callscribe.app.core.DetectedCall
import com.callscribe.app.core.RuleDecision
import com.callscribe.app.core.SpeakerDecision
import com.callscribe.app.core.SpeakerToggle
import com.callscribe.app.core.SpeakerToggleState
import com.callscribe.app.data.AppSettings
import com.callscribe.app.recording.AudioTestSession
import com.callscribe.app.recording.RecordingService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

@Suppress("DEPRECATION") // Nodes still need recycling on the supported Android 8–12 releases.
class CallAccessibilityService : AccessibilityService() {
    private lateinit var settings: AppSettings
    private var speakerSettingObserver: AutoCloseable? = null
    private var rulesObserver: AutoCloseable? = null
    private var callActive = false
    private var callPackage: String? = null
    private var recordingId: String? = null
    private var autoSpeaker = false
    private var speakerClickAttempted = false
    private var speakerConfirmed = false
    private var speakerRetryDeadline = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val speakerRetry = object : Runnable {
        override fun run() {
            if (!shouldTrySpeaker()) return
            rootInActiveWindow?.let { root ->
                try {
                    if (root.packageName?.toString() == callPackage) {
                        if (CallScreenDetection.detect(root.packageName?.toString(), collectNodes(root)) != null) updateSpeaker(root) else stopRecording()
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
        speakerSettingObserver = settings.observeAutoSpeaker { enabled ->
            if (!enabled) {
                autoSpeaker = false
                handler.removeCallbacks(speakerRetry)
            }
        }
        rulesObserver = settings.observeRules { handler.post { applySelectedPackages() } }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        mutableConnected.value = true
        applySelectedPackages()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        // Notifications and other apps are not evidence that the WhatsApp call ended.
        if (CallApp.fromPackage(event.packageName?.toString()) == null) return
        val root = rootInActiveWindow ?: return
        try {
            val app = CallApp.fromPackage(root.packageName?.toString()) ?: return
            if (app !in settings.selectedApps) return
            val detected = CallScreenDetection.detect(root.packageName?.toString(), collectNodes(root))
            val active = detected != null
            when {
                active && !callActive -> startRecording(root, detected!!)
                !active && callActive -> stopRecording()
                active && root.packageName?.toString() == callPackage && app in setOf(CallApp.WHATSAPP, CallApp.WHATSAPP_BUSINESS) -> updateSpeaker(root)
            }
        } finally {
            root.recycle()
        }
    }

    private fun collectNodes(root: AccessibilityNodeInfo): List<CallScreenNode> = buildList { appendNodes(root, this) }

    private fun appendNodes(node: AccessibilityNodeInfo, output: MutableList<CallScreenNode>) {
        output += CallScreenNode(node.text?.toString().orEmpty(), node.contentDescription?.toString().orEmpty(), node.viewIdResourceName.orEmpty(), node.isClickable)
        for (index in 0 until node.childCount) node.getChild(index)?.let { child ->
            try {
                appendNodes(child, output)
            } finally {
                child.recycle()
            }
        }
    }

    private fun startRecording(root: AccessibilityNodeInfo, detected: DetectedCall) {
        callActive = true
        callPackage = root.packageName?.toString()
        recordingId = UUID.randomUUID().toString()
        autoSpeaker = SpeakerDecision.shouldEnable(settings.autoSpeaker, requested = true, testInProgress = AudioTestSession.isActive)
        speakerClickAttempted = false
        speakerRetryDeadline = SystemClock.uptimeMillis() + SPEAKER_RETRY_WINDOW_MS
        // Testing reserves the microphone, but leaves this accessibility service bound and watching the call.
        if (AudioTestSession.isActive) return
        when (settings.rules.decide(detected.caller, detected.app)) {
            RuleDecision.SKIP -> { recordingId = null; return }
            RuleDecision.ASK -> { recordingId = null; CallConsentCoordinator.ask(this, detected.app, detected.caller, settings.rules); return }
            RuleDecision.RECORD -> Unit
        }
        // Try WhatsApp's own control before requesting the AudioManager fallback.
        speakerConfirmed = autoSpeaker && tryEnableSpeaker(root)
        val intent = Intent(this, RecordingService::class.java)
            .setAction(RecordingService.ACTION_START)
            .putExtra(RecordingService.EXTRA_ID, recordingId)
            .putExtra(RecordingService.EXTRA_SOURCE, settings.audioSource)
            .putExtra(RecordingService.EXTRA_CALL_TYPE, CallType.WHATSAPP.name)
            .putExtra(RecordingService.EXTRA_AUTO_SPEAKER, autoSpeaker)
            .putExtra(RecordingService.EXTRA_SPEAKER_CONFIRMED, speakerConfirmed)
            .putExtra(RecordingService.EXTRA_CALLER_LABEL, detected.caller.label)
            .putExtra(RecordingService.EXTRA_CALL_APP, detected.app.name)
            .putExtra(RecordingService.EXTRA_MANUAL, false)
        startForegroundService(intent)
        if (autoSpeaker && !speakerConfirmed) handler.postDelayed(speakerRetry, SPEAKER_RETRY_INTERVAL_MS)
    }

    private fun stopRecording() {
        CallApp.fromPackage(callPackage)?.let { CallConsentCoordinator.cancel(this, it) }
        callActive = false
        callPackage = null
        recordingId = null
        handler.removeCallbacks(speakerRetry)
        startService(Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_STOP))
    }

    private fun shouldTrySpeaker(): Boolean =
        callActive && autoSpeaker && !speakerConfirmed &&
            SystemClock.uptimeMillis() <= speakerRetryDeadline && speakerAllowed()

    private fun speakerAllowed(): Boolean =
        SpeakerDecision.shouldEnable(settings.autoSpeaker, autoSpeaker, AudioTestSession.isActive)

    private fun applySelectedPackages() {
        if (!::settings.isInitialized) return
        val dialer = if (CallApp.PHONE in settings.selectedApps) runCatching { getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage }.getOrNull() else null
        val packages = CallApp.selectedPackages(settings.selectedApps, dialer)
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
        handler.removeCallbacks(speakerRetry)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        mutableConnected.value = false
        handler.removeCallbacks(speakerRetry)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        mutableConnected.value = false
        handler.removeCallbacks(speakerRetry)
        speakerSettingObserver?.close()
        rulesObserver?.close()
        super.onDestroy()
    }

    companion object {
        private val mutableConnected = MutableStateFlow(false)
        val connected = mutableConnected.asStateFlow()
        private const val SPEAKER_RETRY_INTERVAL_MS = 1_000L
        private const val SPEAKER_RETRY_WINDOW_MS = 5_000L
    }
}
