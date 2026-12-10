package com.callscribe.app.accessibility

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import android.os.Handler
import android.os.Looper
import com.callscribe.app.R
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallerIdentity
import com.callscribe.app.core.RecordingRules
import com.callscribe.app.core.RuleDecision
import com.callscribe.app.recording.RecordingService
import java.util.UUID

object CallConsentCoordinator {
    private const val CHANNEL = "call-consent"
    private const val EXTRA_ID = "consentId"
    private val pending = mutableMapOf<String, PendingConsent>()
    private val timeouts = mutableMapOf<String, Runnable>()
    @Volatile private var phoneConsent: Pair<RuleDecision, CallerIdentity>? = null
    private val handler = Handler(Looper.getMainLooper())

    fun ask(context: Context, app: CallApp, caller: CallerIdentity, rules: RecordingRules) {
        val id = UUID.randomUUID().toString()
        synchronized(pending) { pending[id] = PendingConsent(app, caller, System.currentTimeMillis(), rules) }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Call recording consent", NotificationManager.IMPORTANCE_HIGH))
        fun action(decision: RuleDecision): PendingIntent = PendingIntent.getBroadcast(context, id.hashCode() + decision.ordinal,
            Intent(context, CallDecisionReceiver::class.java).putExtra(EXTRA_ID, id).putExtra(CallDecisionReceiver.EXTRA_DECISION, decision.name)
                .putExtra(CallDecisionReceiver.EXTRA_APP, app.name).putExtra(CallDecisionReceiver.EXTRA_CALLER_NAME, caller.name)
                .putExtra(CallDecisionReceiver.EXTRA_CALLER_NUMBER, caller.number), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.notify(id.hashCode(), NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Record this call?")
            .setContentText("Choose Record or Skip. Default: ${rules.askDefault.name.lowercase()} after ${rules.askSeconds} seconds.")
            .setAutoCancel(true).addAction(0, "Record", action(RuleDecision.RECORD)).addAction(0, "Skip", action(RuleDecision.SKIP)).build())
        val timeout = Runnable {
            val stillPending = synchronized(pending) { id in pending }
            if (stillPending) {
                synchronized(pending) { pending.remove(id); timeouts.remove(id) }
                manager.cancel(id.hashCode())
                val decision = rules.afterAsk(rules.askSeconds * 1_000L)
                if (app == CallApp.PHONE) phoneConsent = decision to caller
                else if (decision == RuleDecision.RECORD) startRecording(context, app, caller)
            }
        }
        synchronized(pending) { timeouts[id] = timeout }
        handler.postDelayed(timeout, rules.askSeconds.coerceIn(1, 120) * 1_000L)
    }

    fun consume(id: String): PendingConsent? = synchronized(pending) { timeouts.remove(id)?.let(handler::removeCallbacks); pending.remove(id) }
    fun cancel(context: Context, app: CallApp) {
        val removed = synchronized(pending) {
            val ids = pending.filterValues { it.app == app }.keys.toList()
            ids.forEach { timeouts.remove(it)?.let(handler::removeCallbacks); pending.remove(it) }
            ids
        }
        removed.forEach { context.getSystemService(NotificationManager::class.java).cancel(it.hashCode()) }
    }
    fun startRecording(context: Context, app: CallApp, caller: CallerIdentity) {
        androidx.core.content.ContextCompat.startForegroundService(context, Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_START)
            .putExtra(RecordingService.EXTRA_CALL_TYPE, app.callType.name).putExtra(RecordingService.EXTRA_CALL_APP, app.name)
            .putExtra(RecordingService.EXTRA_CALLER_LABEL, caller.label).putExtra(RecordingService.EXTRA_MANUAL, false))
    }
    fun answerPhone(context: Context, app: CallApp, caller: CallerIdentity, decision: RuleDecision) {
        phoneConsent = decision to caller
        if (runCatching { context.getSystemService(android.telephony.TelephonyManager::class.java)?.callState }.getOrNull() == android.telephony.TelephonyManager.CALL_STATE_OFFHOOK && decision == RuleDecision.RECORD) {
            phoneConsent = null
            startRecording(context, app, caller)
        }
    }
    fun consumePhoneConsent(caller: CallerIdentity): Boolean {
        val choice = phoneConsent ?: return false
        phoneConsent = null
        if (choice.first != RuleDecision.RECORD) return false
        val incoming = caller.normalizedNumber
        val chosen = choice.second.normalizedNumber
        return incoming == null || chosen == null || incoming == chosen
    }
    fun clearPhoneConsent() { phoneConsent = null }
    data class PendingConsent(val app: CallApp, val caller: CallerIdentity, val createdAt: Long, val rules: RecordingRules)
    const val CONSENT_ID = EXTRA_ID
}

class CallDecisionReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(CallConsentCoordinator.CONSENT_ID) ?: return
        val pending = CallConsentCoordinator.consume(id)
        val decision = runCatching { RuleDecision.valueOf(intent.getStringExtra(EXTRA_DECISION).orEmpty()) }.getOrNull() ?: return
        if (decision != RuleDecision.RECORD) return
        val app = pending?.app ?: runCatching { CallApp.valueOf(intent.getStringExtra(EXTRA_APP).orEmpty()) }.getOrNull() ?: return
        val caller = pending?.caller ?: CallerIdentity(intent.getStringExtra(EXTRA_CALLER_NUMBER), intent.getStringExtra(EXTRA_CALLER_NAME))
        if (app == CallApp.PHONE) CallConsentCoordinator.answerPhone(context, app, caller, decision)
        else CallConsentCoordinator.startRecording(context, app, caller)
    }

    companion object {
        const val EXTRA_DECISION = "decision"
        const val EXTRA_APP = "callApp"
        const val EXTRA_CALLER_NAME = "callerName"
        const val EXTRA_CALLER_NUMBER = "callerNumber"
    }
}
