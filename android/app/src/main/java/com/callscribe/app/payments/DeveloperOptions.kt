package com.callscribe.app.payments

import android.content.Context
import android.provider.Settings

data class DeveloperOptionsState(val development: Boolean, val usb: Boolean, val wireless: Boolean) {
    val mask: Int get() = (if (development) 1 else 0) or (if (usb) 2 else 0) or (if (wireless) 4 else 0)
    fun showWarning(dismissedMask: Int): Boolean = mask != 0 && mask != dismissedMask
}

/** An honest read-only helper. Never changes, hides or spoofs any system setting. */
object DeveloperOptions {
    val keys = listOf(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, Settings.Global.ADB_ENABLED, "adb_wifi_enabled")
    fun read(context: Context): DeveloperOptionsState {
        fun on(key: String) = runCatching { Settings.Global.getInt(context.contentResolver, key, 0) != 0 }.getOrDefault(false)
        return DeveloperOptionsState(on(keys[0]), on(keys[1]), on(keys[2]))
    }
}
