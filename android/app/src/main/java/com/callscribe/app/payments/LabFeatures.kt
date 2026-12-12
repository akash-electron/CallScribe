package com.callscribe.app.payments

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.callscribe.app.data.AppSettings
import com.callscribe.app.selfadb.PairingSessionService

object LabFeatures {
    fun sync(context: Context) {
        val enabled = AppSettings(context).labEnabled
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        for (name in listOf(PairingSessionService::class.java.name, "rikka.shizuku.ShizukuProvider")) {
            context.packageManager.setComponentEnabledSetting(ComponentName(context, name), state, PackageManager.DONT_KILL_APP)
        }
        if (!enabled) {
            com.callscribe.app.selfadb.PairingNotifications.done(context)
            androidx.work.WorkManager.getInstance(context).cancelUniqueWork("self-adb-reconnect")
        }
    }
}
