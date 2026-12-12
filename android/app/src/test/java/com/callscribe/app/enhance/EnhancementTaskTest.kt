package com.callscribe.app.enhance

import android.app.Application
import android.content.Context
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallType
import com.callscribe.app.core.EarbudsWarning
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioRouteChange
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.EnhancementStatus
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SecureStorage
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = Application::class, shadows = [TestAudioCrypto::class])
@ConscryptMode(ConscryptMode.Mode.OFF)
class EnhancementTaskTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: RecordingStore
    private var decodes = 0

    @Before fun isolateStorage() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val prefs = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        for (name in listOf("settings", "recordings")) {
            prefs[name] = context.getSharedPreferences("enhance-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
        }
        store = RecordingStore(context)
    }

    private fun recording(type: CallType = CallType.WHATSAPP, app: CallApp = CallApp.WHATSAPP): Recording {
        val id = java.util.UUID.randomUUID().toString()
        val file = store.newFile(id)
        WavWriter(file, 16_000, 1).use { writer ->
            writer.write(FloatArray(16_000) { (0.01 * sin(2 * PI * 1_000 * it / 16_000)).toFloat() })
        }
        return store.seal(Recording(id, file.absolutePath, 1_000, callType = type, callApp = app.name,
            earbudsNote = EarbudsWarning.NOTE))
    }

    private fun task() = EnhancementTask(context) { input, output, check ->
        decodes++; check(); input.copyTo(output)
    }

    @Test fun enhancedAndOriginalRoundTripSeparatelyAndShareUploadDefaultToEnhanced() {
        val original = recording()
        val sealedBytes = File(original.filePath).readBytes()
        task().run(original.id)
        val current = store.all().single()
        assertEquals(original.filePath, current.filePath)
        assertEquals(EnhancementStatus.READY, current.enhancementStatus)
        assertNotEquals(current.filePath, current.enhancedFilePath)
        assertArrayEquals(sealedBytes, File(current.filePath).readBytes())
        val enhanced = File(checkNotNull(current.enhancedFilePath)).readBytes()
        assertFalse(sealedBytes.contentEquals(enhanced))
        for (plain in listOf(store.exportAudio(original), store.exportAudio(original, share = true), store.exportAudio(original, playback = true))) {
            assertEquals("wav", plain.extension)
            assertArrayEquals(enhanced, plain.readBytes())
            plain.delete()
        }
        store.exportAudio(current, original = true).let { plain -> assertArrayEquals(sealedBytes, plain.readBytes()); plain.delete() }
        store.update(original.id) { it.copy(transcript = "saved later") }
        assertEquals(current.enhancedFilePath, store.all().single().enhancedFilePath)
        assertEquals(EarbudsWarning.NOTE, store.all().single().earbudsNote)
        task().run(original.id)
        assertEquals(1, decodes)
        assertNull(EnhanceWorker.request(context, original)) // A stale snapshot cannot mark a ready file pending.
        assertEquals(EnhancementStatus.READY, store.all().single().enhancementStatus)
    }

    @Test fun settingDefaultsOnAndPersistsOffWhileSimAndAllVoipAppsUseTheRightPolicy() {
        assertTrue(AppSettings(context).smartEnhance)
        for (app in CallApp.entries) {
            val sample = Recording("id", "unused", 1, callType = app.callType, callApp = app.name)
            assertEquals(app != CallApp.PHONE, EnhancementPolicy.needed(sample, true))
        }
        val sim = recording(CallType.PHONE, CallApp.PHONE)
        task().run(sim.id)
        assertNull(store.all().single().enhancedFilePath)
        val voip = recording()
        AppSettings(context).smartEnhance = false
        assertFalse(AppSettings(context).smartEnhance)
        task().run(voip.id)
        assertEquals(0, decodes)
        assertTrue(store.all().all { it.enhancedFilePath == null })
        AppSettings(context).smartEnhance = true
        task().run(voip.id)
        assertEquals(1, decodes)
    }

    @Test fun failedDecodeAndCancellationKeepOriginalAndCleanAllPlaintextStaging() {
        val original = recording()
        val before = File(original.filePath).readBytes()
        assertThrows(IllegalStateException::class.java) {
            EnhancementTask(context) { _, output, _ -> output.writeText("partial"); error("decode failed") }.run(original.id)
        }
        assertNull(store.all().single().enhancedFilePath)
        assertArrayEquals(before, File(original.filePath).readBytes())
        assertThrows(InterruptedException::class.java) { task().run(original.id) { throw InterruptedException() } }
        assertArrayEquals(before, File(original.filePath).readBytes())
        assertTrue(File(context.noBackupFilesDir, "enhance-staging").listFiles().orEmpty().isEmpty())
        assertTrue(File(context.cacheDir, "upload-audio").listFiles().orEmpty().isEmpty())
        assertThrows(IllegalStateException::class.java) { store.exportAudio(original, share = true) }
        store.exportAudio(original, original = true).delete()
    }

    @Test fun retentionAndDeletionRemoveBothVariantsAndADeletedCallCannotBeResurrected() {
        val original = recording()
        task().run(original.id)
        val enhanced = checkNotNull(store.all().single().enhancedFilePath)
        store.maintain(1)
        assertFalse(File(original.filePath).exists())
        assertFalse(File(enhanced).exists())
        assertTrue(store.all().single().audioDeleted)
        assertThrows(IllegalStateException::class.java) { store.exportAudio(original) }
        val next = recording()
        task().run(next.id)
        val nextEnhanced = checkNotNull(store.all().find { it.id == next.id }!!.enhancedFilePath)
        store.delete(next) // A stale original-only UI snapshot must still delete the new enhanced copy.
        assertFalse(File(next.filePath).exists()); assertFalse(File(nextEnhanced).exists())
        val during = recording()
        EnhancementTask(context) { input, output, _ -> input.copyTo(output); store.delete(during) }.run(during.id)
        assertFalse(store.all().any { it.id == during.id })
    }

    @Test fun enhancementRequestIsAnOfflineIdOnlyWorkManagerJob() {
        val original = recording()
        val request = checkNotNull(EnhanceWorker.request(context, original))
        assertEquals(original.id, request.workSpec.input.getString(EnhanceWorker.KEY_ID))
        assertEquals(EnhanceWorker::class.java.name, request.workSpec.workerClassName)
        assertEquals(androidx.work.NetworkType.NOT_REQUIRED, request.workSpec.constraints.requiredNetworkType)
        assertEquals(EnhancementStatus.PENDING, store.all().single().enhancementStatus)
        AppSettings(context).smartEnhance = false
        assertNull(EnhanceWorker.request(context, original))
    }

    @Test fun encryptedRouteTimelineRoundTripsAndDrivesTheEnhancementJobGain() {
        val original = recording()
        val routes = listOf(AudioRouteChange(0, AudioRoute.SPEAKER), AudioRouteChange(900, AudioRoute.WIRED_HEADSET, "Jabra", usb = true))
        store.update(original.id) { it.copy(routeTimeline = routes) }
        assertEquals(routes, RecordingStore(context).all().single().routeTimeline)
        task().run(original.id)
        val current = store.all().single()
        assertEquals(routes, current.routeTimeline)
        val plain = store.exportAudio(current)
        try {
            WavReader(plain).use { reader ->
                val samples = FloatArray(reader.frames.toInt())
                reader.read(samples)
                // Measure the steady sine after the biquad startup transient.
                assertEquals(0.08, samples.sliceArray(1_600 until 14_400).maxOf { kotlin.math.abs(it) }.toDouble(), 0.002)
            }
        } finally { plain.delete() }
    }
}

/** Only the Keystore boundary is replaced. No claim of exercising Android cryptography on a JVM. */
@Implements(SecureStorage::class)
class TestAudioCrypto {
    @Implementation fun encrypt(context: Context, source: File, destination: File) { source.copyTo(destination) }
    @Implementation fun decrypt(context: Context, source: File, destination: File) { source.copyTo(destination, overwrite = true) }
}
