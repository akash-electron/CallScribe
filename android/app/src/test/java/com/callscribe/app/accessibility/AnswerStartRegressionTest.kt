package com.callscribe.app.accessibility

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.callscribe.app.core.CallApp
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.recording.RecordingService
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.util.ReflectionHelpers

/** Replay anonymised window snapshots, including an early communication-mode switch. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class AnswerStartRegressionTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private var packageName = "com.whatsapp"

    @Before fun isolateStorage() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val preferences = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        for (name in listOf("settings", "detection-diagnostics", "recordings"))
            preferences[name] = context.getSharedPreferences("answer-start-$name", Context.MODE_PRIVATE)
        CallNotifications.calls.clear()
    }

    @Test fun outgoingAnswered() = replay("outgoing_answered")
    @Test fun outgoingUnanswered() = replay("outgoing_unanswered")
    @Test fun incomingAnswered() = replay("incoming_answered")
    @Test fun incomingDeclined() = replay("incoming_declined")
    @Test fun whatsAppBusinessReplaysTheSameAnswerAndMissedCallSequences() {
        packageName = "com.whatsapp.w4b"
        for (sequence in listOf("outgoing_answered", "outgoing_unanswered", "incoming_answered", "incoming_declined")) replay(sequence)
    }

    @Suppress("DEPRECATION")
    private fun replay(name: String) {
        val sequences = javaClass.getResourceAsStream("/answer-start/sequences.json")!!.bufferedReader().use { JSONObject(it.readText()) }
        val frames = sequences.getJSONArray(name)
        val audio = context.getSystemService(AudioManager::class.java)
        audio.mode = AudioManager.MODE_NORMAL
        val controller = Robolectric.buildService(CallAccessibilityService::class.java).create()
        val service = controller.get()
        val application = shadowOf(context as Application)
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED).apply { packageName = this@AnswerStartRegressionTest.packageName }
        val base = SystemClock.uptimeMillis()
        var starts = 0
        try {
            ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            for (index in 0 until frames.length()) {
                val frame = frames.getJSONObject(index)
                SystemClock.setCurrentTimeMillis(base + frame.getLong("at"))
                val root = node(id = "call_screen_root")
                shadowOf(root).addChild(node("Test Contact", "title"))
                shadowOf(root).addChild(node(frame.getString("status"), "subtitle"))
                when (frame.getString("controls")) {
                    "outgoing" -> {
                        shadowOf(root).addChild(node("End call", "end_call_button", true))
                        shadowOf(root).addChild(node("Mute", "mute_button", true))
                    }
                    "incoming" -> {
                        shadowOf(root).addChild(node("Answer", "accept_call_button", true))
                        shadowOf(root).addChild(node("Decline call", "decline_call_button", true))
                    }
                }
                shadowOf(service).setRootInActiveWindow(root.takeUnless { frame.getString("controls") == "minimised" })
                audio.mode = when (frame.getString("mode")) {
                    "communication" -> AudioManager.MODE_IN_COMMUNICATION
                    "ringtone" -> AudioManager.MODE_RINGTONE
                    else -> AudioManager.MODE_NORMAL
                }
                service.onAccessibilityEvent(event)
                shadowOf(Looper.getMainLooper()).idle()
                while (true) {
                    val intent = application.nextStartedService ?: break
                    if (intent.action == RecordingService.ACTION_START) {
                        starts++
                        assertEquals(CallApp.fromPackage(packageName)!!.name, intent.getStringExtra(RecordingService.EXTRA_CALL_APP))
                        assertEquals("Test Contact", intent.getStringExtra(RecordingService.EXTRA_CALLER_NAME))
                    }
                }
                assertEquals("$name frame $index: ${frame.getString("status")}", frame.getInt("starts"), starts)
                assertTrue("Detection alone must not persist a recording", RecordingStore(context).all().isEmpty())
            }
        } finally {
            controller.destroy()
            CallConsentCoordinator.endAll(context)
            event.recycle()
        }
    }

    @Suppress("DEPRECATION")
    private fun node(text: String = "", id: String = "", clickable: Boolean = false) = AccessibilityNodeInfo.obtain().apply {
        packageName = this@AnswerStartRegressionTest.packageName; this.text = text; viewIdResourceName = "$packageName:id/$id"
        isVisibleToUser = true; isClickable = clickable
    }
}
