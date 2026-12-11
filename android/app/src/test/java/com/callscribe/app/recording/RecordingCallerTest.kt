package com.callscribe.app.recording

import android.app.Application
import android.content.Context
import android.os.Looper
import com.callscribe.app.core.ActiveCall
import com.callscribe.app.core.CallerIdentity
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SecureStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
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
class RecordingCallerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun isolateStorage() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val prefs = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        listOf("settings", "recordings", "detection-diagnostics").forEach {
            prefs[it] = context.getSharedPreferences("recording-caller-$it", Context.MODE_PRIVATE)
        }
    }

    @Test fun lateIdentityUpdatesSavedAndLiveRecordingAndIgnoresAnotherSession() {
        val controller = Robolectric.buildService(RecordingService::class.java).create()
        val service = controller.get()
        val store = RecordingStore(context)
        val recording = Recording("active", "unused.enc", 1000, callApp = "WHATSAPP")
        val active: MutableStateFlow<ActiveCall?> = ReflectionHelpers.getStaticField(RecordingService::class.java, "mutableActiveCall")
        ReflectionHelpers.setField(service, "activeRecording", recording)
        active.value = ActiveCall(recording.id, "WHATSAPP", "Unknown caller", 10)
        store.save(recording)
        try {
            RecordingService.updateCaller("other", CallerIdentity(name = "Wrong session"))
            assertEquals("Unknown caller", store.all().single().displayCaller)
            RecordingService.updateCaller("active", CallerIdentity(number = "+919876543210"))
            RecordingService.updateCaller("active", CallerIdentity(name = "प्रिया शर्मा"))
            RecordingService.updateCaller("active", CallerIdentity(name = "Ringing"))
            RecordingService.updateCaller("active", CallerIdentity(name = "Another label"))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("प्रिया शर्मा", store.all().single().displayCaller)
            assertEquals("+919876543210", store.all().single().callerNumber)
            assertEquals("प्रिया शर्मा", active.value?.callerLabel)
            assertEquals("+919876543210", active.value?.callerNumber)
        } finally {
            ReflectionHelpers.setField(service, "activeRecording", null)
            active.value = null
            controller.destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test fun identityQueuedBehindFinalizationPreservesSealedPathAndRetentionState() {
        val controller = Robolectric.buildService(RecordingService::class.java).create()
        val service = controller.get()
        val store = RecordingStore(context)
        val recording = Recording("active", "old-staging.m4a", 1000, callApp = "WHATSAPP")
        ReflectionHelpers.setField(service, "activeRecording", recording)
        store.save(recording)
        val operations = ReflectionHelpers.getField<Mutex>(service, "operations")
        runBlocking { operations.lock() }
        try {
            RecordingService.updateCaller("active", CallerIdentity(name = "Priya"))
            val sealed = recording.copy(filePath = "sealed-current.m4a.enc", audioDeleted = true)
            store.save(sealed)
            ReflectionHelpers.setField(service, "activeRecording", null)
            operations.unlock()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(sealed.withCaller(CallerIdentity(name = "Priya")), store.all().single())
        } finally {
            if (operations.isLocked) operations.unlock()
            ReflectionHelpers.setField(service, "activeRecording", null)
            controller.destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
