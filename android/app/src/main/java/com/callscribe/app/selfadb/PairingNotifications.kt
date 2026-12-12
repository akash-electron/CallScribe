package com.callscribe.app.selfadb

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.callscribe.app.MainActivity
import com.callscribe.app.R

object PairingNotifications {
    const val CODE = "pairing-code"
    private const val CHANNEL = "builtin-pairing"
    const val ID = 910
    fun show(context: Context, found: Boolean, error: Boolean = false) {
        if (!com.callscribe.app.data.AppSettings(context).labEnabled) return
        context.getSystemService(NotificationManager::class.java).notify(ID, build(context, found, error))
    }
    fun build(context: Context, found: Boolean, error: Boolean = false): android.app.Notification {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.better_call_audio), NotificationManager.IMPORTANCE_HIGH))
        val reply = PendingIntent.getBroadcast(context, 910, Intent(context, PairingCodeReceiver::class.java).setAction("com.callscribe.app.PAIR_CODE"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        val action = NotificationCompat.Action.Builder(0, context.getString(R.string.enter_pairing_code), reply)
            .addRemoteInput(RemoteInput.Builder(CODE).setLabel(context.getString(R.string.enter_pairing_code)).build()).build()
        return NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.better_call_audio))
            .setContentText(context.getString(if (error) R.string.adb_pair_retry else if (found) R.string.adb_pair_ready else R.string.adb_pair_wait))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(if (error) R.string.adb_pair_retry else if (found) R.string.adb_pair_ready else R.string.adb_pair_wait)))
            .setVisibility(NotificationCompat.VISIBILITY_SECRET).setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(context, ID, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .addAction(action).build()
    }
    fun done(context: Context) {
        context.stopService(Intent(context, PairingSessionService::class.java))
        context.getSystemService(NotificationManager::class.java).cancel(ID)
    }
}

/** A short user-started session keeps mDNS/reply alive while Developer options owns the screen. */
class PairingSessionService : android.app.Service() {
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val timeout = Runnable { stopSelf() }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!com.callscribe.app.data.AppSettings(this).labEnabled) { stopSelf(); return START_NOT_STICKY }
        if (android.os.Build.VERSION.SDK_INT >= 34) startForeground(PairingNotifications.ID, PairingNotifications.build(this, false),
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(PairingNotifications.ID, PairingNotifications.build(this, false))
        handler.removeCallbacks(timeout); handler.postDelayed(timeout, 180_000)
        return START_NOT_STICKY
    }
    override fun onBind(intent: Intent?): android.os.IBinder? = null
    override fun onDestroy() { handler.removeCallbacks(timeout); stopForeground(STOP_FOREGROUND_REMOVE); super.onDestroy() }
}

class PairingCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!com.callscribe.app.data.AppSettings(context).labEnabled) return
        if (intent.action != "com.callscribe.app.PAIR_CODE") return
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(PairingNotifications.CODE)?.toString()?.trim()?.toCharArray() ?: return
        intent.replaceExtras(null as android.os.Bundle?)
        val pending = goAsync()
        SelfAdbController.initialize(context)
        SelfAdbController.pair(code) { pending.finish() }
    }
}
