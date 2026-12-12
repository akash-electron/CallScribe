package com.callscribe.app.payments

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.callscribe.app.R
import com.callscribe.app.accessibility.CallAccessibilityService
import com.callscribe.app.accessibility.CallAccessibilitySettings
import com.callscribe.app.accessibility.DetectionStatusMonitor
import com.callscribe.app.data.AppSettings
import com.callscribe.app.notifications.AppNotifications
import com.callscribe.app.recording.RecordingService
import java.util.concurrent.TimeUnit

object WhatsAppPaymentSafety {
    const val ACTION_PAUSE = "com.callscribe.app.PAUSE_FOR_PAYMENTS"
    const val REMINDER_WORK = "whatsapp-payment-reminder"
    const val STATUS_ID = 914
    const val REMINDER_ID = 915
    private const val STATUS_CHANNEL = "whatsapp-recording-controls"
    private const val REMINDER_CHANNEL = "whatsapp-recording-reminder"

    /** disableSelf is the only state-changing system API here. Resuming is always the user's choice. */
    fun pause(context: Context, paymentPackage: String? = null): Boolean {
        if (!CallAccessibilityService.pauseForPayments()) return false
        PaymentApps.rememberPausedApp(context, paymentPackage)
        AppSettings(context).apply {
            whatsAppPaymentPaused = true
            if (paymentReminderEnabled) WorkManager.getInstance(context)
                .enqueueUniqueWork(REMINDER_WORK, ExistingWorkPolicy.REPLACE, reminderRequest(paymentReminderMinutes))
        }
        showPaused(context)
        refreshTile(context)
        return true
    }

    fun reminderRequest(minutes: Int) = OneTimeWorkRequestBuilder<PaymentReminderWorker>()
        .setInitialDelay(minutes.coerceIn(1, 120).toLong(), TimeUnit.MINUTES).build()

    fun connected(context: Context) {
        val settings = AppSettings(context)
        if (settings.paymentReminderEnabled) WorkManager.getInstance(context).cancelUniqueWork(REMINDER_WORK)
        settings.whatsAppPaymentPaused = false
        RecordingService.refreshPaymentNotification()
        context.getSystemService(NotificationManager::class.java).cancel(REMINDER_ID)
        show(context, paused = false)
        refreshTile(context)
    }

    fun disconnected(context: Context) {
        if (AppSettings(context).whatsAppPaymentPaused) showPaused(context)
        else context.getSystemService(NotificationManager::class.java).cancel(STATUS_ID)
        refreshTile(context)
    }

    fun showPaused(context: Context, reminder: Boolean = false) {
        if (!AppSettings(context).whatsAppPaymentPaused) return
        if (RecordingService.isRecording.value && RecordingService.activeCall.value?.let { it.callApp != com.callscribe.app.core.CallApp.PHONE.name } == true) {
            RecordingService.refreshPaymentNotification()
            context.getSystemService(NotificationManager::class.java).cancel(STATUS_ID)
            context.getSystemService(NotificationManager::class.java).cancel(REMINDER_ID)
            return
        }
        show(context, paused = true, reminder = reminder)
    }

    private fun show(context: Context, paused: Boolean, reminder: Boolean = false) {
        try {
            val strings = AppNotifications.localized(context)
            val manager = context.getSystemService(NotificationManager::class.java)
            val channel = if (reminder) REMINDER_CHANNEL else STATUS_CHANNEL
            manager.createNotificationChannel(NotificationChannel(channel, strings.getString(R.string.whatsapp_recording),
                if (reminder) NotificationManager.IMPORTANCE_DEFAULT else NotificationManager.IMPORTANCE_LOW))
            if (!AppNotifications.allowed(context, channel)) return
            val text = strings.getString(if (paused) R.string.payment_paused_notification else R.string.payment_recording_notification) +
                if (paused) "\n" + strings.getString(R.string.payment_reopen_tip) else ""
            val builder = NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(strings.getString(if (paused) R.string.payment_turn_back_on else R.string.whatsapp_recording)).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(settingsPendingIntent(context)).setOngoing(!paused).setAutoCancel(paused).setOnlyAlertOnce(!reminder)
            if (!paused) builder.addAction(0, strings.getString(R.string.payment_pause), pausePendingIntent(context))
            else {
                builder.addAction(0, strings.getString(R.string.payment_turn_back_on), settingsPendingIntent(context))
                builder.addAction(0, PaymentApps.reopenLabel(context), PaymentApps.reopenPendingIntent(context))
            }
            manager.notify(if (reminder) REMINDER_ID else STATUS_ID, builder.build())
        } catch (_: RuntimeException) { /* Notification denial must never prevent disableSelf. Home and the tile remain available. */ }
    }

    fun settingsPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(context, STATUS_ID,
        CallAccessibilitySettings.supportedIntent(context), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun pausePendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(context, STATUS_ID,
        Intent(context, PaymentPauseReceiver::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun refreshTile(context: Context) {
        TileService.requestListeningState(context, ComponentName(context, WhatsAppRecordingTile::class.java))
    }
}

class PaymentPauseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == WhatsAppPaymentSafety.ACTION_PAUSE && !WhatsAppPaymentSafety.pause(context, intent.getStringExtra(PaymentApps.EXTRA_PACKAGE))) {
            // A disconnected service cannot call disableSelf. Tell the truth and let the user turn it off in Settings.
            android.widget.Toast.makeText(context, R.string.payment_pause_unavailable, android.widget.Toast.LENGTH_LONG).show()
        }
    }
}

class PaymentReminderWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        val settings = AppSettings(applicationContext)
        if (settings.paymentReminderEnabled && settings.whatsAppPaymentPaused && !DetectionStatusMonitor.enabled(applicationContext)) {
            WhatsAppPaymentSafety.showPaused(applicationContext, reminder = true)
        }
        return Result.success()
    }
}
