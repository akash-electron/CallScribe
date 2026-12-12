package com.callscribe.app.accessibility

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.TelephonyManager
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallerIdentity
import com.callscribe.app.core.PhoneStateBroadcast

class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        val sender = if (Build.VERSION.SDK_INT >= 34) sentFromUid.takeIf { it >= 0 } else null
        if (!PhoneStateBroadcast.valid(intent.action, state, sender)) return
        // The phone recorder starts at answer. Ringtone routing is not part of
        // its audio and must not appear in the imported call's device timeline.
        if (state == TelephonyManager.EXTRA_STATE_OFFHOOK || state == TelephonyManager.EXTRA_STATE_IDLE) {
            runCatching { com.callscribe.app.recording.PhoneAudioDevices.observe(context, state == TelephonyManager.EXTRA_STATE_OFFHOOK) }
        }
        if (state == TelephonyManager.EXTRA_STATE_IDLE) {
            CallConsentCoordinator.end(context, CallApp.PHONE)
            return
        }
        com.callscribe.app.updates.UpdateInstaller.deferForCall(context)
        @Suppress("DEPRECATION")
        val number = if (context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED)
            intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER) else null
        CallConsentCoordinator.observe(context, CallApp.PHONE, CallerIdentity(number = number),
            connected = state == TelephonyManager.EXTRA_STATE_OFFHOOK)
    }
}
