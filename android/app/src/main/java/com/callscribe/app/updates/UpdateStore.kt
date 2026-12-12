package com.callscribe.app.updates

import android.content.Context
import android.content.SharedPreferences
import com.callscribe.app.data.SecureStorage
import java.io.File

enum class UpdateStatus { IDLE, QUEUED, CHECKING, CURRENT, AVAILABLE, DOWNLOADING, READY, DEFERRED, INSTALLING, CHECK_FAILED, REJECTED }

class UpdateStore(context: Context) {
    private val prefs = SecureStorage.preferences(context, "updates")
    val directory = File(context.noBackupFilesDir, "updates")
    val apk = File(directory, UpdatePolicy.APK)
    val partial = File(directory, "update.part")
    var status: UpdateStatus
        get() = runCatching { UpdateStatus.valueOf(prefs.getString("status", "IDLE")!!) }.getOrDefault(UpdateStatus.IDLE)
        set(value) { prefs.edit().putString("status", value.name).apply() }
    var lastAttempt: Long
        get() = prefs.getLong("lastAttempt", 0L)
        set(value) { check(prefs.edit().putLong("lastAttempt", value).commit()) }
    var release: AndroidRelease?
        get() = runCatching { AndroidRelease.fromStored(prefs.getString("release", "")!!) }.getOrNull()
        set(value) { prefs.edit().putString("release", value?.json()).apply() }
    var offered: Boolean
        get() = prefs.getBoolean("offered", false)
        set(value) { prefs.edit().putBoolean("offered", value).apply() }
    var pendingAutomaticCheck: Boolean
        get() = prefs.getBoolean("pendingAutomaticCheck", false)
        set(value) { check(prefs.edit().putBoolean("pendingAutomaticCheck", value).commit()) }
    var notifiedVersions: Set<String>
        get() = prefs.getStringSet("notifiedVersions", emptySet()).orEmpty().toSet()
        set(value) { check(prefs.edit().putStringSet("notifiedVersions", value).commit()) }
    var verifiedSha: String
        get() = prefs.getString("verifiedSha", "").orEmpty()
        set(value) { check(prefs.edit().putString("verifiedSha", value).commit()) }
    var installSession: Int
        get() = prefs.getInt("session", -1)
        set(value) { check(prefs.edit().putInt("session", value).commit()) }
    val ready: Boolean get() = offered && verifiedSha.isNotEmpty() && apk.isFile

    fun observe(changed: () -> Unit): AutoCloseable {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> changed() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
}
