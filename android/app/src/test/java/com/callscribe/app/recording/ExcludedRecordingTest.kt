package com.callscribe.app.recording

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import com.callscribe.app.core.ActiveCall
import com.callscribe.app.core.CallerIdentity
import com.callscribe.app.core.ContactRule
import com.callscribe.app.core.RecordingRules
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SecureStorage
import kotlinx.coroutines.flow.MutableStateFlow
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class ExcludedRecordingTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val recordingState: MutableStateFlow<Boolean> get() = ReflectionHelpers.getStaticField(RecordingService::class.java, "mutableRecording")
    private val callState: MutableStateFlow<ActiveCall?> get() = ReflectionHelpers.getStaticField(RecordingService::class.java, "mutableActiveCall")

    @Before fun isolate() {
        @Suppress("UNCHECKED_CAST")
        val cache = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }.get(null) as MutableMap<String, android.content.SharedPreferences>
        listOf("settings", "recordings", "detection-diagnostics").forEach { name ->
            cache[name] = context.getSharedPreferences("excluded-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
        }
        recordingState.value = false; callState.value = null
    }

    @Test fun lateExcludedNameStopsAndDiscardsAudioMetadataAndEarlierCallPortions() {
        AppSettings(context).rules = RecordingRules(neverRecord = listOf(ContactRule("never", name = "Priya")))
        val controller = Robolectric.buildService(RecordingService::class.java).create()
        val service = controller.get()
        val store = RecordingStore(context)
        val capture = store.newFile("excluded-call").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val portion = store.newFile("earlier-portion").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val sample = Recording("excluded-call", capture.absolutePath, 1_000, callApp = "WHATSAPP")
        val earlier = Recording("earlier-portion", portion.absolutePath, 1_000, callApp = "WHATSAPP")
        store.save(sample); store.save(earlier)
        ReflectionHelpers.setField(service, "activeRecording", sample)
        ReflectionHelpers.getField<MutableList<String>>(service, "callPortions").add(earlier.id)
        recordingState.value = true
        callState.value = ActiveCall(sample.id, "WHATSAPP", "Unknown caller", 1)
        try {
            // An action for a different session must not discard this call.
            service.onStartCommand(Intent(context, RecordingService::class.java).setAction(RecordingService.ACTION_STOP_CALL)
                .putExtra(RecordingService.EXTRA_CALL_APP, "WHATSAPP").putExtra(RecordingService.EXTRA_ID, "stale")
                .putExtra(RecordingService.EXTRA_DISCARD, true), 0, 1)
            assertTrue(recordingState.value)
            assertTrue(capture.exists())
            RecordingService.updateCaller(sample.id, CallerIdentity(name = " PRIYA "))
            val deadline = System.nanoTime() + 5_000_000_000L
            while (callState.value != null && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertFalse(recordingState.value)
            assertNull(callState.value)
            assertTrue(store.all().isEmpty())
            assertFalse(capture.exists())
            assertFalse(portion.exists())
        } finally {
            ReflectionHelpers.setField(service, "activeRecording", null)
            recordingState.value = false; callState.value = null
            controller.destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
