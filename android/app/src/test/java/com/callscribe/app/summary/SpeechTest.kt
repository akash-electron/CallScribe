package com.callscribe.app.summary

import com.callscribe.app.enhance.WavWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.test.*

class SpeechTest {
    @get:Rule val folder = TemporaryFolder()
    private val store get() = ModelStore(folder.root, SpeechModel.BASE)

    @Test fun corruptCompleteDownloadIsRejectedBeforeInstall() = runBlocking {
        val partial = File(folder.root, "${store.model.filename}.part")
        RandomAccessFile(partial, "rw").use { it.setLength(store.model.bytes) }
        assertFailsWith<IllegalStateException> { store.download({ _, _ -> fail("Should verify existing bytes") }) {} }
        assertFalse(store.file.exists())
        assertEquals(0L, store.offset)
        assertFailsWith<IllegalStateException> { WhisperNative.init(store.file.path) }
        Unit
    }

    @Test fun incompleteResponseResumesAndFullResponseRestarts() = runBlocking {
        suspend fun attempt(expected: Long, position: Long, bytes: String) {
            assertFailsWith<IOException> {
                store.download({ offset, consume ->
                    assertEquals(expected, offset)
                    consume(bytes.byteInputStream(), position)
                }) {}
            }
        }
        attempt(0, 0, "first")
        attempt(5, 5, "more")
        assertEquals(9L, store.offset)
        attempt(9, 0, "new")
        assertEquals(3L, store.offset)
        assertFalse(store.installed)
    }

    @Test fun freeSpaceAccountsForPartialBytes() {
        assertFailsWith<ModelStore.NoSpace> { store.checkSpace(0, store.model.bytes - 1) }
        store.checkSpace(1024, store.model.bytes - 1024)
    }

    private class Fake : SpeechNative {
        val chunks = mutableListOf<Int>()
        var freed = false
        override fun init(modelPath: String) = 7L
        override fun free(handle: Long) { assertEquals(7L, handle); freed = true }
        override fun transcribe(handle: Long, pcm: FloatArray, language: String, threads: Int, callback: SpeechCallback): String {
            assertEquals("auto", language)
            assertTrue(threads in 1..4)
            assertEquals(0.25f, pcm.first(), 0.001f)
            chunks += pcm.size
            callback.update(-1)
            callback.update(50)
            return "भाग ${chunks.size}"
        }
    }

    private fun wav(): File = folder.newFile("enhanced.wav").also { file ->
        WavWriter(file, 8000, 2).use { writer ->
            val second = FloatArray(16000) { if (it % 2 == 0) 0.5f else 0f }
            repeat(62) { writer.write(second) }
        }
    }

    @Test fun streamsMonoWindowsAndReportsWeightedProgress() = runBlocking {
        val native = Fake()
        val progress = mutableListOf<Int>()
        val text = WhisperTranscriber(store.file, native).transcribe(wav(), "Hinglish") { progress += it }
        assertEquals("भाग 1 भाग 2 भाग 3", text)
        assertEquals(listOf(480000, 480000, 32000), native.chunks)
        assertEquals(listOf(0, 24, 48, 72, 96, 98, 99, 100), progress)
        assertTrue(native.freed)
        assertEquals(listOf("auto", "hi", "en", "hi", "en"), listOf("Auto", "Hindi", "English", "hi", "en").map(::speechLanguage))
    }

    @Test fun cancellationReleasesNativeContext() = runBlocking {
        val native = Fake()
        assertFailsWith<CancellationException> {
            WhisperTranscriber(store.file, native).transcribe(wav(), "auto") { if (it > 0) throw CancellationException() }
        }
        assertTrue(native.freed)
        assertEquals(1, native.chunks.size)
    }
}
