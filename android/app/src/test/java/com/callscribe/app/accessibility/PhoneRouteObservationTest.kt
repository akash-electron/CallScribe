package com.callscribe.app.accessibility

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.telephony.TelephonyManager
import com.callscribe.app.core.PhoneStateBroadcast
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.recording.PhoneAudioDevices
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class PhoneRouteObservationTest {
    @Test fun unansweredRingingNeverBecomesImportedAudioDeviceHistory() {
        val context = RuntimeEnvironment.getApplication()
        @Suppress("UNCHECKED_CAST")
        val cache = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
            .get(null) as MutableMap<String, android.content.SharedPreferences>
        listOf("settings", "phone-audio-devices").forEach { name ->
            cache[name] = context.getSharedPreferences("phone-route-$name", Context.MODE_PRIVATE)
                .also { it.edit().clear().commit() }
        }
        AppSettings(context).selectedApps = emptySet()
        val receiver = PhoneStateReceiver()
        fun receive(state: String) {
            receiver.onReceive(context, Intent(PhoneStateBroadcast.ACTION).putExtra(TelephonyManager.EXTRA_STATE, state))
            shadowOf(Looper.getMainLooper()).idle()
        }
        val prefs = cache.getValue("phone-audio-devices")
        try {
            receive(TelephonyManager.EXTRA_STATE_RINGING)
            assertEquals("Ringtone route must not start a session", "[]", prefs.getString("sessions", "[]"))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(45))
            receive(TelephonyManager.EXTRA_STATE_OFFHOOK)
            val answered = JSONArray(prefs.getString("sessions", "[]")).getJSONObject(0)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
            receive(TelephonyManager.EXTRA_STATE_IDLE)
            val ended = JSONArray(prefs.getString("sessions", "[]")).getJSONObject(0)
            assertEquals(answered.getLong("start"), ended.getLong("start"))
            // Robolectric advances Android's monotonic clock, not Java wall time.
            // The recorded session must still start at answer and close at idle.
            assertTrue("Answered session must close at idle", ended.getLong("end") >= ended.getLong("start"))
            val routes = PhoneAudioDevices.forImport(context, ended.getLong("start"), ended.getLong("end") - ended.getLong("start"))
            assertFalse(routes.isEmpty())
            assertEquals(0L, routes.first().offsetMs)
        } finally { PhoneAudioDevices.observe(context, false) }
    }
}
