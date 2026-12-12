package com.callscribe.app.accessibility

import android.content.Context
import android.os.SystemClock
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.AudioSources
import com.callscribe.app.data.SecureStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Only enumerated events may enter diagnostics. No window/notification text, identities or exceptions. */
enum class DetectionEvent {
    CONNECTED, DISCONNECTED, INTERRUPTED, HEARTBEAT, COMMUNICATION_MODE, NORMAL_MODE,
    CALL_DETECTED, CALL_ENDED, CALL_NOTIFICATION, NOTIFICATION_REMOVED, AUDIO_UID_VISIBLE,
    AUDIO_UID_HIDDEN, RULES_BLOCKED, CONSENT_PENDING, START_REQUESTED, RECORDING_STARTED,
    FGS_START_BLOCKED, MICROPHONE_PERMISSION_BLOCKED, START_FAILED,
    SILENCE_SWITCH_TO_VOICE_RECOGNITION, SILENCE_SWITCH_TO_MIC, SILENCE_SWITCH_TO_VOICE_COMMUNICATION
}
data class DetectionEntry(val time: Long, val event: DetectionEvent, val app: CallApp? = null)
data class DetectionHealth(val connected: Boolean = false, val heartbeat: Long = 0,
                           val failure: DetectionEvent? = null) {
    fun active(enabled: Boolean, microphone: Boolean): Boolean = connected && enabled && microphone

    fun status(enabled: Boolean, microphone: Boolean, now: Long = SystemClock.elapsedRealtime()): DetectionStatus = when {
        !enabled -> DetectionStatus.DISABLED
        !microphone -> DetectionStatus.MICROPHONE_MISSING
        !active(enabled, microphone) -> DetectionStatus.DISCONNECTED
        now - heartbeat > HEARTBEAT_STALE_MS -> DetectionStatus.MAY_BE_PAUSED
        else -> DetectionStatus.ACTIVE
    }

    companion object {
        const val HEARTBEAT_INTERVAL_MS = 30_000L
        const val HEARTBEAT_STALE_MS = 120_000L
    }
}

object DetectionDiagnostics {
    private val mutableEntries = MutableStateFlow<List<DetectionEntry>>(emptyList())
    val entries = mutableEntries.asStateFlow()
    private val mutableHealth = MutableStateFlow(DetectionHealth())
    val health = mutableHealth.asStateFlow()
    private var preferences: android.content.SharedPreferences? = null

    @Synchronized fun initialize(context: Context) {
        if (preferences != null) return
        preferences = SecureStorage.preferences(context, "detection-diagnostics")
        val saved = runCatching { JSONArray(preferences?.getString("events", "[]")) }.getOrElse { JSONArray() }
        mutableEntries.value = (0 until saved.length()).mapNotNull { i -> runCatching {
            saved.getJSONObject(i).let { DetectionEntry(it.getLong("time"), DetectionEvent.valueOf(it.getString("event")),
                CallApp.entries.find { app -> app.name == it.optString("app") }) }
        }.getOrNull() }.takeLast(200)
    }

    @Synchronized fun record(event: DetectionEvent, app: CallApp? = null) {
        mutableEntries.value = (mutableEntries.value + DetectionEntry(System.currentTimeMillis(), event, app)).takeLast(200)
        preferences?.edit()?.putString("events", JSONArray().apply { mutableEntries.value.forEach { entry ->
            put(JSONObject().put("time", entry.time).put("event", entry.event.name).put("app", entry.app?.name.orEmpty()))
        } }.toString())?.apply()
        if (event in setOf(DetectionEvent.FGS_START_BLOCKED, DetectionEvent.MICROPHONE_PERMISSION_BLOCKED, DetectionEvent.START_FAILED)) {
            mutableHealth.value = mutableHealth.value.copy(failure = event)
        }
        if (event == DetectionEvent.RECORDING_STARTED) mutableHealth.value = mutableHealth.value.copy(failure = null)
    }

    fun silenceSwitch(source: Int, app: CallApp?) = record(when (source) {
        AudioSources.VOICE_RECOGNITION -> DetectionEvent.SILENCE_SWITCH_TO_VOICE_RECOGNITION
        AudioSources.MIC -> DetectionEvent.SILENCE_SWITCH_TO_MIC
        AudioSources.VOICE_COMMUNICATION -> DetectionEvent.SILENCE_SWITCH_TO_VOICE_COMMUNICATION
        else -> error("Invalid silence fallback source")
    }, app)

    fun connected(value: Boolean) {
        mutableHealth.value = DetectionHealth(value, if (value) SystemClock.elapsedRealtime() else 0)
        record(if (value) DetectionEvent.CONNECTED else DetectionEvent.DISCONNECTED)
    }
    fun beat() { mutableHealth.value = mutableHealth.value.copy(heartbeat = SystemClock.elapsedRealtime()) }
    fun report(): String = buildString {
        appendLine("CallScribe detection log (last 200 events; no audio or contact data)")
        entries.value.forEach { appendLine("${java.time.Instant.ofEpochMilli(it.time)} ${it.event.name} ${it.app?.name.orEmpty()}") }
    }
}
