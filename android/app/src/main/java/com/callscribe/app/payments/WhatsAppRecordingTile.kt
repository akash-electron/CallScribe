package com.callscribe.app.payments

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.callscribe.app.R
import com.callscribe.app.accessibility.CallAccessibilityService
import com.callscribe.app.accessibility.CallAccessibilitySettings
import com.callscribe.app.accessibility.DetectionStatusMonitor
import com.callscribe.app.notifications.AppNotifications

class WhatsAppRecordingTile : TileService() {
    override fun onStartListening() { super.onStartListening(); update() }

    override fun onClick() {
        super.onClick()
        if (DetectionStatusMonitor.enabled(this) || CallAccessibilityService.connected.value) {
            if (!WhatsAppPaymentSafety.pause(this)) openSettings()
        } else openSettings()
        update()
    }

    private fun update() {
        val strings = AppNotifications.localized(this)
        qsTile?.apply {
            label = strings.getString(R.string.whatsapp_recording)
            state = if (DetectionStatusMonitor.enabled(this@WhatsAppRecordingTile) && CallAccessibilityService.connected.value)
                Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= 29) subtitle = strings.getString(if (state == Tile.STATE_ACTIVE) R.string.payment_pause else R.string.payment_turn_back_on)
            updateTile()
        }
    }

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated") // PendingIntent overload exists only on API 34+.
    private fun openSettings() = unlockAndRun {
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(WhatsAppPaymentSafety.settingsPendingIntent(this))
        else startActivityAndCollapse(CallAccessibilitySettings.supportedIntent(this))
    }
}
