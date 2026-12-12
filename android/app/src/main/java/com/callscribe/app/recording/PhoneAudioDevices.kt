package com.callscribe.app.recording

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioRouteChange
import com.callscribe.app.core.AudioRouteTimeline
import com.callscribe.app.data.SecureStorage
import org.json.JSONArray
import org.json.JSONObject

data class PhoneDeviceSession(val start: Long, val end: Long, val routes: List<AudioRouteChange>)

/** Match an OEM file only when a single observed call covers its date and duration. */
object PhoneDeviceMatch {
    fun routes(sessions: List<PhoneDeviceSession>, start: Long, duration: Long): List<AudioRouteChange> {
        val match = sessions.filter { it.end > 0 && kotlin.math.abs(it.start - start) <= 120_000 &&
            kotlin.math.abs(it.end - (start + duration)) <= 120_000 }.singleOrNull() ?: return emptyList()
        return match.routes
    }
}

/** Encrypted, short-lived route-only history for the phone's own recorder/import path. */
object PhoneAudioDevices {
    private const val KEY = "sessions"
    private const val RETAIN_MS = 48L * 60 * 60 * 1000
    private val handler = Handler(Looper.getMainLooper())
    private var monitor: AudioRouteMonitor? = null
    private var started = 0L
    private var elapsedStart = 0L

    fun observe(context: Context, active: Boolean) {
        val app = context.applicationContext
        if (Looper.myLooper() != Looper.getMainLooper()) { handler.post { observe(app, active) }; return }
        if (active) {
            if (monitor != null) return
            started = System.currentTimeMillis()
            elapsedStart = SystemClock.elapsedRealtime()
            val prefs = prefs(app)
            val sessions = read(prefs).filter { started - it.start in 0..RETAIN_MS }
            write(prefs, (sessions + PhoneDeviceSession(started, 0, emptyList())).takeLast(100))
            monitor = AudioRouteMonitor(app.getSystemService(AudioManager::class.java)) { }.apply {
                bluetoothNamesAllowed = { Build.VERSION.SDK_INT < 31 || app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED }
                onDeviceChanged = { device ->
                    try {
                        synchronized(this@PhoneAudioDevices) {
                            write(prefs, read(prefs).map { session -> if (session.start != started || session.end != 0L) session else
                                session.copy(routes = AudioRouteTimeline.append(session.routes, device.route,
                                    SystemClock.elapsedRealtime() - elapsedStart, device.productName, device.usb)) })
                        }
                    } catch (_: Exception) { /* Route-only metadata failure cannot interrupt the phone call. */ }
                }
            }
            monitor?.start()
        } else {
            monitor?.refresh()
            monitor?.close()
            monitor = null
            val now = System.currentTimeMillis()
            synchronized(this) {
                val prefs = prefs(app)
                write(prefs, read(prefs).filter { now - it.start in 0..RETAIN_MS }.map { session ->
                    if (session.end == 0L) session.copy(end = now) else session
                })
            }
            started = 0
        }
    }

    fun forImport(context: Context, start: Long, duration: Long): List<AudioRouteChange> = synchronized(this) {
        // Optional metadata must never make a valid audio import fail (e.g. Keystore unavailable).
        runCatching { PhoneDeviceMatch.routes(read(prefs(context)), start, duration) }.getOrDefault(emptyList())
    }

    private fun prefs(context: Context) = SecureStorage.preferences(context, "phone-audio-devices")
    private fun read(prefs: SharedPreferences): List<PhoneDeviceSession> = runCatching {
        val array = JSONArray(prefs.getString(KEY, "[]"))
        (0 until array.length()).map { index ->
            val session = array.getJSONObject(index)
            val routes = session.getJSONArray("routes")
            PhoneDeviceSession(session.getLong("start"), session.getLong("end"), (0 until routes.length()).map { routeIndex ->
                val route = routes.getJSONObject(routeIndex)
                AudioRouteChange(route.getLong("offset"), AudioRoute.valueOf(route.getString("route")),
                    route.optString("name").takeIf { it.isNotBlank() && it != "null" }, route.optBoolean("usb"))
            })
        }
    }.getOrDefault(emptyList())
    private fun write(prefs: SharedPreferences, sessions: List<PhoneDeviceSession>) {
        check(prefs.edit().putString(KEY, JSONArray().apply { sessions.forEach { session ->
            put(JSONObject().put("start", session.start).put("end", session.end).put("routes", JSONArray().apply {
                session.routes.forEach { route -> put(JSONObject().put("offset", route.offsetMs).put("route", route.route.name)
                    .put("name", route.deviceName).put("usb", route.usb)) }
            }))
        } }.toString()).commit())
    }
}
