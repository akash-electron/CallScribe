package com.callscribe.app.importing

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.core.BuiltInRecordings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class BuiltInRecorderImportTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var provider: AudioProvider

    @Before fun isolateEncryptedPreferences() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val prefs = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        listOf("settings", "recordings", "built-in-import").forEach {
            prefs[it] = context.getSharedPreferences("import-test-$it", Context.MODE_PRIVATE)
        }
        provider = AudioProvider()
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)
        shadowOf(context as Application).grantPermissions(BuiltInRecorderImport.permission())
    }

    @Test fun platformAudioPermissionIsRequiredAndRevocationPreservesTheCutoff() = runBlocking {
        assertEquals(Manifest.permission.READ_EXTERNAL_STORAGE, BuiltInRecorderImport.permission(32))
        assertEquals(Manifest.permission.READ_MEDIA_AUDIO, BuiltInRecorderImport.permission(33))
        val settings = AppSettings(context)
        settings.builtInImportEnabledAt = 20_000
        shadowOf(context as Application).denyPermissions(BuiltInRecorderImport.permission())
        assertTrue(BuiltInRecorderImport.scan(context))
        assertFalse(BuiltInRecorderImport.state.value.permission)
        assertEquals(0, provider.queries)
        assertEquals(20_000L, settings.builtInImportEnabledAt)
        shadowOf(context as Application).grantPermissions(BuiltInRecorderImport.permission())
        assertTrue(BuiltInRecorderImport.scan(context))
        assertEquals(20_000L, settings.builtInImportEnabledAt)
    }

    @Test fun aLibraryOfOldCallsIsCountedWithoutCopyingAnyAudioOrFloodingHistory() = runBlocking {
        AppSettings(context).builtInImportEnabledAt = 20_999
        assertTrue(BuiltInRecorderImport.scan(context))
        assertEquals(1, BuiltInRecorderImport.state.value.olderCount)
        assertTrue(BuiltInRecorderImport.state.value.recorderDetected)
        assertTrue(RecordingStore(context).all().isEmpty())
        assertEquals(0, provider.writes)
        if (Build.VERSION.SDK_INT >= 29) assertTrue(provider.selection.orEmpty().contains("is_pending = 0"))
    }

    @Test fun failedCopyKeepsSourceEligibleAndRemovesPartialStagingAudio() = runBlocking {
        AppSettings(context).builtInImportEnabledAt = 1_000
        assertFalse(BuiltInRecorderImport.scan(context)) // The read-only provider has no audio descriptor.
        assertTrue(BuiltInRecorderImport.state.value.failed)
        assertTrue(RecordingStore(context).all().isEmpty())
        assertTrue(java.io.File(context.noBackupFilesDir, "import-staging").listFiles().orEmpty().isEmpty())
        assertEquals(0, provider.writes)
        assertFalse(BuiltInRecorderImport.scan(context)) // No ledger entry hides the failed source.
    }

    @Test fun reindexedSourceStaysImportedEvenAfterItsAppCopyWasRemovedByRetention() = runBlocking {
        AppSettings(context).builtInImportEnabledAt = 1_000
        val volume = if (Build.VERSION.SDK_INT >= 29) "" else "external"
        val key = BuiltInRecordings.sourceKey(volume, "Recordings/Record/Call/", "Contact 2026-12-11 15-00-00.m4a")
        SecureStorage.preferences(context, "built-in-import").edit().putStringSet("imported", setOf(key)).commit()
        assertTrue(BuiltInRecorderImport.scan(context))
        provider.rowId = 99L
        provider.addedAt = 50L
        assertTrue(BuiltInRecorderImport.scan(context))
        assertTrue(RecordingStore(context).all().isEmpty())
        assertEquals(0, provider.writes)
    }

    /** Rejects writes; returns both a known OEM row and an unrelated audio row. */
    private class AudioProvider : ContentProvider() {
        var queries = 0
        var writes = 0
        var selection: String? = null
        var rowId = 1L
        var addedAt = 10L
        override fun onCreate() = true
        @Suppress("DEPRECATION")
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
            queries++
            this.selection = selection
            return MatrixCursor(projection).apply {
                for ((id, folder) in listOf(rowId to "Recordings/Record/Call/", 2L to "Music/")) {
                    addRow(projection!!.map { column -> when (column) {
                        MediaStore.Audio.Media._ID -> id
                        MediaStore.Audio.Media.DISPLAY_NAME -> "Contact 2026-12-11 15-00-00.m4a"
                        MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DATE_MODIFIED -> addedAt
                        MediaStore.Audio.Media.SIZE -> 500L
                        MediaStore.Audio.Media.RELATIVE_PATH -> folder
                        MediaStore.Audio.Media.DATA -> "/sdcard/$folder/recording.m4a".replace("//", "/")
                        else -> null
                    } })
                }
            }
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri? { writes++; error("OEM writes forbidden") }
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int { writes++; error("OEM writes forbidden") }
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int { writes++; error("OEM writes forbidden") }
        override fun getType(uri: Uri) = "audio/mp4"
    }
}
