package com.callscribe.app.accessibility

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.callscribe.app.R
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallRecordingGate
import com.callscribe.app.core.CallerIdentity
import com.callscribe.app.core.RuleDecision
import com.callscribe.app.data.AppSettings
import com.callscribe.app.recording.AudioTestSession
import com.callscribe.app.recording.RecordingService
import com.callscribe.app.recording.WhatsAppAudioTest

object CallConsentCoordinator {
    private const val CHANNEL = "call-consent"
    private const val EXTRA_ID = "consentId"
    private val gate = CallRecordingGate()
    private val timeouts = mutableMapOf<String, Runnable>()
    private val handler = Handler(Looper.getMainLooper())
    private var rulesObserver: AutoCloseable? = null

    private fun observeSettings(context: Context) {
        if (rulesObserver != null) return
        val application = context.applicationContext
        val settings = AppSettings(application)
        rulesObserver = settings.observeRules { handler.post {
            CallApp.entries.forEach { app -> gate.current(app)?.let { call ->
                if (app !in settings.selectedApps || settings.rules.decide(call.caller, app) == RuleDecision.SKIP) {
                    gate.skip(app)
                    cancelNotification(application, call.id)
                    stopRecording(application, app, discard = settings.rules.decide(call.caller, app) == RuleDecision.SKIP, id = call.id)
                }
            } }
        } }
    }

    fun observe(context: Context, app: CallApp, caller: CallerIdentity, connected: Boolean,
                 connectedAtMs: Long? = null,
                 beforeStart: ((CallRecordingGate.Session) -> Boolean)? = null): CallRecordingGate.Session? {
        com.callscribe.app.updates.UpdateInstaller.deferForCall(context)
        observeSettings(context)
        val settings = AppSettings(context)
        if (app == CallApp.PHONE && settings.builtInImportEnabledAt > 0) return null
        if (app !in settings.selectedApps || AudioTestSession.isActive) return null
        if (WhatsAppAudioTest.onDetected(context, app, connected) || WhatsAppAudioTest.blocksRecording) return null
        val previous = gate.current(app)
        val call = gate.observe(app, caller, settings.rules, connected, SystemClock.elapsedRealtime(), connectedAtMs)
        RecordingService.updateCaller(call.id, call.caller)
        if ((call.startRequested || call.prepareRequested) && call.decision == RuleDecision.SKIP && previous?.decision != RuleDecision.SKIP) {
            gate.skip(app)
            stopRecording(context, app, discard = true, id = call.id)
            DetectionDiagnostics.record(DetectionEvent.RULES_BLOCKED, app)
        }
        if (previous != null && previous.id != call.id) {
            cancelNotification(context, previous.id)
            stopRecording(context, app)
        }
        if (call.decision == RuleDecision.ASK && (connected || app == CallApp.PHONE)) ask(context, call) else cancelNotification(context, call.id)
        if (previous == null && call.decision != RuleDecision.RECORD) DetectionDiagnostics.record(
            if (call.decision == RuleDecision.ASK) DetectionEvent.CONSENT_PENDING else DetectionEvent.RULES_BLOCKED, app)
        startIfReady(context, call, beforeStart)
        return gate.current(app)
    }

    /**
     * Prepare only an in-memory microphone pre-roll while a VoIP call is ringing. The gate
     * remains disconnected, so no RecordingService capture/file may be started from this path.
     */
    fun prepare(context: Context, app: CallApp, caller: CallerIdentity): CallRecordingGate.Session? {
        if (app == CallApp.PHONE) return null
        val call = observe(context, app, caller, connected = false) ?: return null
        val settings = AppSettings(context)
        if (call.decision != RuleDecision.RECORD) return call
        val prepared = gate.requestPrepare(app, call.id, settings.rules, settings.selectedApps) ?: return gate.current(app)
        val intent = Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_PREPARE_CALL)
            .putExtra(RecordingService.EXTRA_ID, prepared.id)
            .putExtra(RecordingService.EXTRA_CALL_TYPE, prepared.app.callType.name)
            .putExtra(RecordingService.EXTRA_CALL_APP, prepared.app.name)
            .putExtra(RecordingService.EXTRA_CALLER_LABEL, prepared.caller.label)
            .putExtra(RecordingService.EXTRA_CALLER_NAME, prepared.caller.name)
            .putExtra(RecordingService.EXTRA_CALLER_NUMBER, prepared.caller.normalizedNumber)
        try {
            check(CallAccessibilityService.startAutomatic(intent)) { "Call detection service is not connected" }
        } catch (_: RuntimeException) {
            // The connected path retries through ACTION_START. A failed preparation must not
            // grant recording permission or create a saved item.
        }
        return gate.current(app)
    }

    private fun ask(context: Context, call: CallRecordingGate.Session) {
        val id = call.id
        if (id in timeouts) return
        val rules = call.rules
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.consent_channel), NotificationManager.IMPORTANCE_HIGH))
        fun action(decision: RuleDecision): PendingIntent = PendingIntent.getBroadcast(context, 0,
            Intent(context, CallDecisionReceiver::class.java)
                .setData(Uri.parse("callscribe://consent/$id/${decision.name}"))
                .putExtra(EXTRA_ID, id).putExtra(CallDecisionReceiver.EXTRA_DECISION, decision.name)
                .putExtra(CallDecisionReceiver.EXTRA_APP, call.app.name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(id.hashCode(), NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(context.getString(R.string.consent_title))
            .setContentText(context.getString(R.string.consent_message, context.getString(if (rules.askDefault == RuleDecision.RECORD) R.string.consent_record else R.string.consent_skip), rules.askSeconds))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true).addAction(0, context.getString(R.string.consent_record), action(RuleDecision.RECORD))
            .addAction(0, context.getString(R.string.consent_skip), action(RuleDecision.SKIP)).build())
        val timeout = Runnable {
            cancelNotification(context, id)
            gate.expire(call.app, id, SystemClock.elapsedRealtime())?.let { startIfReady(context, it) }
        }
        timeouts[id] = timeout
        val remaining = rules.askSeconds.coerceIn(1, 120) * 1_000L - (SystemClock.elapsedRealtime() - call.createdAt)
        handler.postDelayed(timeout, remaining.coerceAtLeast(0))
    }

    private fun cancelNotification(context: Context, id: String) {
        timeouts.remove(id)?.let(handler::removeCallbacks)
        context.getSystemService(NotificationManager::class.java).cancel(id.hashCode())
    }

    fun choose(context: Context, app: CallApp, id: String, decision: RuleDecision) {
        cancelNotification(context, id)
        val call = gate.resolve(app, id, decision) ?: return // Expired/ended notifications grant nothing.
        startIfReady(context, call)
    }

    private fun startIfReady(context: Context, call: CallRecordingGate.Session,
                             beforeStart: ((CallRecordingGate.Session) -> Boolean)? = null) {
        if (AudioTestSession.isActive || WhatsAppAudioTest.blocksRecording) return
        val settings = AppSettings(context)
        val start = gate.requestStart(call.app, call.id, settings.rules, settings.selectedApps) ?: return
        try {
            val speakerConfirmed = beforeStart?.invoke(start) == true
            val intent = Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_START)
                    .putExtra(RecordingService.EXTRA_ID, start.id)
                    .putExtra(RecordingService.EXTRA_CALL_SESSION, start.id)
                    .putExtra(RecordingService.EXTRA_CONNECTED_AT, start.connectedAtMs ?: SystemClock.elapsedRealtime())
                    .putExtra(RecordingService.EXTRA_CALL_TYPE, start.app.callType.name)
                    .putExtra(RecordingService.EXTRA_CALL_APP, start.app.name)
                    .putExtra(RecordingService.EXTRA_AUTO_SPEAKER, settings.autoSpeaker)
                    .putExtra(RecordingService.EXTRA_SPEAKER_CONFIRMED, speakerConfirmed)
                    .putExtra(RecordingService.EXTRA_CALLER_LABEL, start.caller.label)
                    .putExtra(RecordingService.EXTRA_CALLER_NAME, start.caller.name)
                    .putExtra(RecordingService.EXTRA_CALLER_NUMBER, start.caller.normalizedNumber)
                    .putExtra(RecordingService.EXTRA_MANUAL, false)
            check(CallAccessibilityService.startAutomatic(intent)) { "Call detection service is not connected" }
            DetectionDiagnostics.record(DetectionEvent.START_REQUESTED, start.app)
        } catch (failure: RuntimeException) {
            val event = when {
                android.os.Build.VERSION.SDK_INT >= 31 && failure is android.app.ForegroundServiceStartNotAllowedException -> DetectionEvent.FGS_START_BLOCKED
                failure is SecurityException -> DetectionEvent.MICROPHONE_PERMISSION_BLOCKED
                else -> DetectionEvent.START_FAILED
            }
            startFailed(context, start, event)
        }
    }

    private fun startFailed(context: Context, start: CallRecordingGate.Session, event: DetectionEvent) {
            DetectionDiagnostics.record(event, start.app)
            // Keep the failed session skipped until the actual call ends; a heartbeat must
            // not retry a forbidden start or post a new failure notification every second.
            gate.skip(start.app)
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.consent_channel), NotificationManager.IMPORTANCE_HIGH))
            manager.notify(start.id.hashCode(), NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification).setContentTitle(context.getString(R.string.record_start_failed_title))
                .setContentText(context.getString(R.string.record_start_failed_help))
                .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, com.callscribe.app.MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build())
    }

    fun canStart(context: Context, app: CallApp, sessionId: String?): Boolean {
        val settings = AppSettings(context)
        return !AudioTestSession.isActive && !WhatsAppAudioTest.blocksRecording && gate.canStart(app, sessionId, settings.rules, settings.selectedApps)
    }

    fun canPrepare(context: Context, app: CallApp, sessionId: String?): Boolean {
        val settings = AppSettings(context)
        return !AudioTestSession.isActive && !WhatsAppAudioTest.blocksRecording && !settings.whatsAppPaymentPaused &&
            gate.canPrepare(app, sessionId, settings.rules, settings.selectedApps)
    }

    fun skip(context: Context, app: CallApp, sessionId: String?) {
        if (gate.current(app)?.id != sessionId) return
        gate.skip(app)?.let { cancelNotification(context, it.id) }
    }

    fun end(context: Context, app: CallApp) {
        WhatsAppAudioTest.onCallEnded(context, app)
        gate.end(app)?.let { cancelNotification(context, it.id) }
        stopRecording(context, app)
    }

    /** The foreground recorder has already saved this session; never send a stop to a later call. */
    fun finished(context: Context, app: CallApp, sessionId: String?) {
        if (gate.current(app)?.id != sessionId) return
        WhatsAppAudioTest.onCallEnded(context, app)
        gate.end(app)?.let { cancelNotification(context, it.id) }
    }

    private fun stopRecording(context: Context, app: CallApp, discard: Boolean = false, id: String? = null) {
        if (RecordingService.isRecording.value || RecordingService.isPreparing(app)) context.startService(
            Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_STOP_CALL)
                .putExtra(RecordingService.EXTRA_CALL_APP, app.name)
                .putExtra(RecordingService.EXTRA_ID, id).putExtra(RecordingService.EXTRA_DISCARD, discard))
    }

    fun endAll(context: Context) { CallApp.entries.forEach { end(context, it) } }

    fun hasOngoingCall(): Boolean = WhatsAppAudioTest.state.value.callApp != null || CallApp.entries.any { gate.current(it) != null }

    fun caller(app: CallApp?, id: String?): CallerIdentity? = app?.let { gate.current(it) }?.takeIf { it.id == id }?.caller

    const val CONSENT_ID = EXTRA_ID
}

class CallDecisionReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(CallConsentCoordinator.CONSENT_ID) ?: return
        val decision = runCatching { RuleDecision.valueOf(intent.getStringExtra(EXTRA_DECISION).orEmpty()) }.getOrNull() ?: return
        val app = runCatching { CallApp.valueOf(intent.getStringExtra(EXTRA_APP).orEmpty()) }.getOrNull() ?: return
        CallConsentCoordinator.choose(context, app, id, decision)
    }

    companion object {
        const val EXTRA_DECISION = "decision"
        const val EXTRA_APP = "callApp"
    }
}
