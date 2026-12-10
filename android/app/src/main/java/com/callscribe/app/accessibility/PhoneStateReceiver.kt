package com.callscribe.app.accessibility

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CallLog
import com.callscribe.app.core.CallDetection
import com.callscribe.app.core.CallType
import com.callscribe.app.core.PhoneStateBroadcast
import com.callscribe.app.core.RuleDecision
import com.callscribe.app.data.AppSettings
import com.callscribe.app.recording.AudioTestSession
import com.callscribe.app.recording.RecordingService

class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!PhoneStateBroadcast.valid(intent.action, intent.getStringExtra("state"))) return
        val state = intent.getStringExtra("state")
        // Do not compete with the foreground audio-source test for the microphone.
        if (AudioTestSession.isActive) return
        val action = if (state == "OFFHOOK") {
            RecordingService.ACTION_START
        } else {
            RecordingService.ACTION_STOP
        }
        val settings = AppSettings(context)
        if (com.callscribe.app.core.CallApp.PHONE !in settings.selectedApps) return
        val incomingNumber = if (context.checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED)
            runCatching {
                val cursor = context.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.NUMBER), "${CallLog.Calls.DATE} >= ?", arrayOf((System.currentTimeMillis() - 60_000).toString()), "${CallLog.Calls.DATE} DESC")
                cursor?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() else null
        val caller = com.callscribe.app.core.CallerIdentity(number = incomingNumber)
        if (state == "RINGING") {
            if (settings.rules.decide(caller, com.callscribe.app.core.CallApp.PHONE) == RuleDecision.ASK)
                CallConsentCoordinator.ask(context, com.callscribe.app.core.CallApp.PHONE, caller, settings.rules)
            return // Never open the microphone while the phone is still ringing.
        }
        if (action == RecordingService.ACTION_START) {
            if (settings.rules.mode == com.callscribe.app.core.RuleMode.ASK) {
                val grantedByCaller = CallConsentCoordinator.consumePhoneConsent(caller)
                if (!grantedByCaller) return
            } else if (settings.rules.decide(caller, com.callscribe.app.core.CallApp.PHONE) != RuleDecision.RECORD) return
        }
        if (state == "IDLE") CallConsentCoordinator.clearPhoneConsent()
        val recordingIntent = Intent(context, RecordingService::class.java)
            .setAction(action)
            .putExtra(RecordingService.EXTRA_SOURCE, settings.audioSource)
            .putExtra(RecordingService.EXTRA_CALL_TYPE, CallType.PHONE.name)
            .putExtra(RecordingService.EXTRA_AUTO_SPEAKER, settings.autoSpeaker)
            .putExtra(RecordingService.EXTRA_CALLER_LABEL, caller.label)
            .putExtra(RecordingService.EXTRA_CALL_APP, com.callscribe.app.core.CallApp.PHONE.name)
            .putExtra(RecordingService.EXTRA_MANUAL, false)
        if (action == RecordingService.ACTION_START) {
            context.startForegroundService(recordingIntent)
        } else {
            context.startService(recordingIntent)
        }
    }
}
