package com.callscribe.app.summary

import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.content.SharedPreferences
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import com.callscribe.app.core.DesktopPairing
import com.callscribe.app.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.File
import java.io.RandomAccessFile
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class SummaryWorkerTest {
    @Test fun installedModelSavesTranscriptAndOfflineRetryReusesIt() = runBlocking {
        val context = RuntimeEnvironment.getApplication() as Application
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val prefs = field.get(null) as MutableMap<String, SharedPreferences>
        for (name in listOf("recordings", "settings")) prefs[name] = context.getSharedPreferences("speech-$name", 0)
        AppSettings(context).apply { summaryCharging = false; speechLanguage = "hi" }
        val store = RecordingStore(context)
        val recording = Recording("r", "private", 1, summaryEngine = SummaryEngine.OFFLINE, summaryState = SummaryState.QUEUED)
        store.save(recording)
        val model = ModelStore(context, SpeechModel.BASE)
        model.file.parentFile!!.mkdirs()
        RandomAccessFile(model.file, "rw").use { it.setLength(model.model.bytes) }
        val audio = File.createTempFile("call", ".wav", context.cacheDir)
        fun worker() = TestListenableWorkerBuilder<SummaryWorker>(context)
            .setInputData(workDataOf("id" to "r", "engine" to "OFFLINE")).build()
        val result = worker().process({ audio }) { path, _, _ ->
            assertEquals(model.file, path)
            object : Transcriber {
                override suspend fun transcribe(file: File, language: String, onProgress: (Int) -> Unit): String {
                    assertEquals("hi", language)
                    onProgress(42)
                    assertEquals(42, store.all().single().summaryProgress)
                    return "नमस्ते"
                }
            }
        }
        assertEquals(ListenableWorker.Result.success(), result)
        assertFalse(audio.exists())
        assertEquals("नमस्ते", store.all().single().transcript)
        assertEquals(SummaryState.DONE, store.all().single().summaryState)
        model.delete()
        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        store.save(recording)
        assertEquals(ListenableWorker.Result.failure(), worker().doWork())
        assertEquals(SummaryState.FAILED, store.all().single().summaryState)
    }

    private fun prepare(engine: SummaryEngine): Pair<Application, RecordingStore> {
        val context = RuntimeEnvironment.getApplication() as Application
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val prefs = field.get(null) as MutableMap<String, SharedPreferences>
        for (name in listOf("recordings", "settings")) prefs[name] = context.getSharedPreferences("$engine-$name", 0)
        AppSettings(context).apply { summaryCharging = false; summaryEngine = engine }
        val store = RecordingStore(context)
        store.save(Recording("r", "private", 1, summaryEngine = engine, summaryState = SummaryState.QUEUED))
        return context to store
    }

    @Test fun desktopEngineUploadsToThePairedDesktopWithoutASpeechModel() = runBlocking {
        val (context, store) = prepare(SummaryEngine.DESKTOP)
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val work = WorkManager.getInstance(context)
        fun worker() = TestListenableWorkerBuilder<SummaryWorker>(context)
            .setInputData(workDataOf("id" to "r", "engine" to "DESKTOP")).build()
        assertEquals(ListenableWorker.Result.failure(), worker().doWork()) // Not paired.
        assertTrue(work.getWorkInfosForUniqueWork("recording-processing-r").get().isEmpty())
        store.update("r") { it.copy(summaryState = SummaryState.QUEUED) }
        AppSettings(context).savePairing(DesktopPairing.manual("https://192.168.1.2:8765", "token", "ab".repeat(32)))
        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        val tags = work.getWorkInfosForUniqueWork("recording-processing-r").get().flatMap { it.tags }
        assertTrue("callscribe-upload-r" in tags && "callscribe-note-r" in tags)
    }

    @Test fun refusedForegroundNotificationStillTranscribes() = runBlocking {
        val (context, store) = prepare(SummaryEngine.OFFLINE)
        val model = ModelStore(context, SpeechModel.BASE)
        model.file.parentFile!!.mkdirs()
        RandomAccessFile(model.file, "rw").use { it.setLength(model.model.bytes) }
        var refused = 0
        val worker = TestListenableWorkerBuilder<SummaryWorker>(context)
            .setInputData(workDataOf("id" to "r", "engine" to "OFFLINE"))
            .setForegroundUpdater { _, _, _ -> refused++; throw ForegroundServiceStartNotAllowedException("background") }.build()
        val result = worker.process({ File.createTempFile("call", ".wav", context.cacheDir) }) { _, _, _ ->
            object : Transcriber {
                override suspend fun transcribe(file: File, language: String, onProgress: (Int) -> Unit): String {
                    onProgress(50)
                    return "hello"
                }
            }
        }
        model.delete()
        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(1, refused)
        assertEquals("hello", store.all().single().transcript)
    }
}
