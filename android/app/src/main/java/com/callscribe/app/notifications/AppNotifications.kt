package com.callscribe.app.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.callscribe.app.MainActivity
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.Recording
import java.util.Locale

object AppNotifications {
    const val RECORDING = "recording"
    const val SAVED = "call-saved"
    const val UPDATES = "app-updates"
    const val NEWS = "electron-news"
    const val EXTRA_DESTINATION = "notificationDestination"
    const val EXTRA_RECORDING = "notificationRecording"
    const val DEST_UPDATE = "updates"
    const val DEST_NEWS = "news"
    const val DEST_DETAIL = "detail"

    fun localized(context: Context): Context {
        val language = AppSettings(context).uiLanguage.ifBlank { context.resources.configuration.locales[0].language }
        return context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) })
    }

    fun channels(context: Context) {
        val strings = localized(context)
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
            NotificationChannel(RECORDING, strings.getString(R.string.channel_recording), NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(SAVED, strings.getString(R.string.channel_saved), NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(UPDATES, strings.getString(R.string.updates_title), NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(NEWS, strings.getString(R.string.news_title), NotificationManager.IMPORTANCE_DEFAULT)
        ))
    }

    fun allowed(context: Context, channel: String): Boolean =
        (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            context.getSystemService(NotificationManager::class.java).getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE

    fun destination(context: Context, destination: String, id: String = ""): PendingIntent = PendingIntent.getActivity(context, 0,
        Intent(context, MainActivity::class.java).setData(Uri.Builder().scheme("callscribe").authority("notification")
            .appendPath(destination).appendPath(id).build())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_DESTINATION, destination).putExtra(EXTRA_RECORDING, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun saved(context: Context, recording: Recording) {
        try {
            channels(context)
            if (!AppSettings(context).savedNotifications || !allowed(context, SAVED)) return
            val strings = localized(context)
            val message = recording.displayCaller
            context.getSystemService(NotificationManager::class.java).notify("saved-${recording.id}", 18,
                NotificationCompat.Builder(context, SAVED).setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(strings.getString(R.string.channel_saved)).setContentText(message)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(destination(context, DEST_DETAIL, recording.id)).setAutoCancel(true).build())
        } catch (_: RuntimeException) { /* Optional alerts cannot interrupt saving/importing audio. */ }
    }
}
