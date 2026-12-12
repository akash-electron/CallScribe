package com.callscribe.app.ui

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.R
import com.callscribe.app.accessibility.CallAccessibilityService
import com.callscribe.app.data.AppSettings
import com.callscribe.app.payments.DeveloperOptions
import com.callscribe.app.payments.PaymentApp
import com.callscribe.app.payments.PaymentApps
import com.callscribe.app.payments.WhatsAppPaymentSafety
import com.callscribe.app.recording.RecordingService
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.MotionTextButton as TextButton

@Composable
fun PaymentSafetyHomeCards(settings: AppSettings) {
    val context = LocalContext.current
    val navigation = LocalActivity.current ?: context
    var revision by remember { mutableIntStateOf(0) }
    val connected by CallAccessibilityService.connected.collectAsStateWithLifecycle()
    val recording by RecordingService.isRecording.collectAsStateWithLifecycle()
    val call by RecordingService.activeCall.collectAsStateWithLifecycle()
    val continues = recording && call?.let { it.callApp != com.callscribe.app.core.CallApp.PHONE.name } == true
    DisposableEffect(settings, context) {
        val preferences = settings.observePaymentSafety { revision++ }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { revision++ }
        }
        try {
            DeveloperOptions.keys.forEach { context.contentResolver.registerContentObserver(Settings.Global.getUriFor(it), false, observer) }
        } catch (_: SecurityException) { /* OEM restrictions still allow the resume refresh. */ }
        onDispose { preferences.close(); context.contentResolver.unregisterContentObserver(observer) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    val options = remember(revision) { DeveloperOptions.read(context) }
    // Turning all three off clears dismissal so a later enable is explained again.
    LaunchedEffect(options.mask) { if (options.mask == 0) settings.devOptionsWarningDismissedMask = 0 }
    if (!options.showWarning(settings.devOptionsWarningDismissedMask) && !settings.whatsAppPaymentPaused && !connected) return
    Column(Modifier.padding(bottom = AppSpacing.medium), verticalArrangement = Arrangement.spacedBy(AppSpacing.medium)) {
        if (options.showWarning(settings.devOptionsWarningDismissedMask)) AppCard {
            SectionTitle(stringResource(R.string.payment_dev_title), AppIcons.Info)
            Text(stringResource(R.string.payment_dev_warning))
            PrimaryButton(stringResource(R.string.open_developer), {
                openSetupSettings(navigation, android.content.Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), android.content.Intent(Settings.ACTION_SETTINGS))
            }, Modifier.fillMaxWidth())
            TextButton(onClick = { settings.devOptionsWarningDismissedMask = options.mask; revision++ }, Modifier.heightIn(min = AppSpacing.touchTarget)) {
                Text(stringResource(R.string.payment_dismiss))
            }
        }
        if (settings.whatsAppPaymentPaused) AppCard {
            SectionTitle(stringResource(if (continues) R.string.payment_detection_paused_title else R.string.payment_paused_title), AppIcons.Shield)
            Text(stringResource(if (continues) R.string.payment_recording_continues else R.string.payment_paused_notification))
            PaymentReopenButtons(PaymentApps.selected(context))
            if (!continues) PrimaryButton(stringResource(R.string.payment_turn_back_on), { openCallDetectionSettings(navigation) }, Modifier.fillMaxWidth())
        } else if (connected) AppCard {
            SectionTitle(stringResource(R.string.whatsapp_recording), AppIcons.Accessibility)
            PaymentPauseButton()
        }
    }
}

@Composable
private fun PaymentReopenButtons(selected: PaymentApp?) {
    val context = LocalContext.current
    val label = if (selected == null) stringResource(R.string.payment_choose_app) else stringResource(R.string.payment_open_again, selected.label)
    PrimaryButton(label, { context.startActivity(PaymentApps.reopenIntent(context)) }, Modifier.fillMaxWidth())
    if (selected != null) TextButton(onClick = { context.startActivity(PaymentApps.reopenIntent(context, choose = true)) },
        modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) { Text(stringResource(R.string.payment_choose_app)) }
    Text(stringResource(R.string.payment_reopen_tip), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun PaymentPauseButton() {
    val context = LocalContext.current
    val navigation = LocalActivity.current ?: context
    PrimaryButton(stringResource(R.string.payment_pause), {
        if (!WhatsAppPaymentSafety.pause(context)) {
            Toast.makeText(context, R.string.payment_pause_unavailable, Toast.LENGTH_LONG).show()
            openCallDetectionSettings(navigation)
        }
    }, Modifier.fillMaxWidth())
}

@Composable
fun PaymentAppsHelp(settings: AppSettings) {
    val context = LocalContext.current
    val navigation = LocalActivity.current ?: context
    var remind by remember { mutableStateOf(settings.paymentReminderEnabled) }
    var minutes by remember { mutableIntStateOf(settings.paymentReminderMinutes) }
    var revision by remember { mutableIntStateOf(0) }
    val connected by CallAccessibilityService.connected.collectAsStateWithLifecycle()
    DisposableEffect(settings) {
        val observer = settings.observePaymentSafety { revision++ }
        onDispose { observer.close() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    val paused = remember(connected, revision) { settings.whatsAppPaymentPaused }
    SettingsSection(stringResource(R.string.payment_apps)) {
        Text(stringResource(R.string.payment_apps_help))
        Text(stringResource(R.string.payment_apps_steps), style = MaterialTheme.typography.bodyMedium)
        if (connected) PaymentPauseButton()
        else PrimaryButton(stringResource(if (paused) R.string.payment_turn_back_on else R.string.open_accessibility),
            { openCallDetectionSettings(navigation) }, Modifier.fillMaxWidth())
        if (paused) PaymentReopenButtons(PaymentApps.selected(context))
        SettingsToggle(stringResource(R.string.payment_remind), stringResource(R.string.payment_remind_help), remind) {
            remind = it
            settings.paymentReminderEnabled = it
            if (!it) {
                androidx.work.WorkManager.getInstance(context).cancelUniqueWork(WhatsAppPaymentSafety.REMINDER_WORK)
                context.getSystemService(android.app.NotificationManager::class.java).cancel(WhatsAppPaymentSafety.REMINDER_ID)
            }
        }
        if (remind) Column(Modifier.selectableGroup()) {
            Text(stringResource(R.string.payment_remind_after), Modifier.padding(top = AppSpacing.small), style = MaterialTheme.typography.labelLarge)
            listOf(5, 10, 15, 30).forEach { value ->
                SettingsRadio(stringResource(R.string.payment_minutes, value), minutes == value) {
                    minutes = value; settings.paymentReminderMinutes = value
                }
            }
        }
    }
}
