package com.callscribe.app.importing

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.Settings
import androidx.work.Configuration
import androidx.work.WorkManager
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.RecordingStore
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.core.BuiltInRecordings
import com.callscribe.app.core.ContactRule
import com.callscribe.app.core.RecordingRules
import com.callscribe.app.core.RuleMode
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
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = Application::class, shadows = [com.callscribe.app.enhance.TestAudioCrypto::class])
@ConscryptMode(ConscryptMode.Mode.OFF)
class BuiltInRecorderImportTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var provider: AudioProvider

    @Before fun isolateEncryptedPreferences() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val prefs = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        listOf("settings", "recordings", "built-in-import", "phone-audio-devices").forEach {
            prefs[it] = context.getSharedPreferences("import-test-$it", Context.MODE_PRIVATE).also { value -> value.edit().clear().commit() }
        }
        provider = AudioProvider()
        provider.attachInfo(context, ProviderInfo().apply { authority = MediaStore.AUTHORITY; exported = true })
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)
        shadowOf(context as Application).grantPermissions(BuiltInRecorderImport.permission())
        // Enable schedules periodic work; scans are driven explicitly by each test.
        if (runCatching { WorkManager.getInstance(context) }.isFailure)
            WorkManager.initialize(context, Configuration.Builder().setExecutor { }.setTaskExecutor { }.build())
    }

    @Test fun platformAudioPermissionIsRequiredAndRevocationPreservesTheCutoff() = runBlocking {
        assertEquals(Manifest.permission.READ_EXTERNAL_STORAGE, BuiltInRecorderImport.permission(32))
        assertEquals(Manifest.permission.READ_MEDIA_AUDIO, BuiltInRecorderImport.permission(33))
        val settings = AppSettings(context)
        settings.builtInImportEnabledAt = 200_000_000
        shadowOf(context as Application).denyPermissions(BuiltInRecorderImport.permission())
        assertTrue(BuiltInRecorderImport.scan(context))
        assertFalse(BuiltInRecorderImport.state.value.permission)
        assertEquals(0, provider.queries)
        assertEquals(200_000_000L, settings.builtInImportEnabledAt)
        shadowOf(context as Application).grantPermissions(BuiltInRecorderImport.permission())
        assertTrue(BuiltInRecorderImport.scan(context))
        assertEquals(200_000_000L, settings.builtInImportEnabledAt)
    }

    @Test fun aLibraryOfOldCallsIsCountedWithoutCopyingAnyAudioOrFloodingHistory() = runBlocking {
        AppSettings(context).builtInImportEnabledAt = 200_000_999
        assertTrue(BuiltInRecorderImport.scan(context))
        assertEquals(1, BuiltInRecorderImport.state.value.olderCount)
        assertTrue(BuiltInRecorderImport.state.value.recorderDetected)
        assertTrue(RecordingStore(context).all().isEmpty())
        assertEquals(0, provider.writes)
        if (Build.VERSION.SDK_INT >= 29) assertTrue(provider.filteredPending)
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

    @Test fun recentMediaStoreRowIsEligibleAutomaticallyButHistoryNeedsExplicitImport() = runBlocking {
        val enabledAt = 200_000_999L
        AppSettings(context).builtInImportEnabledAt = enabledAt
        provider.addedAt = 200_000L - 24 * 60 * 60
        // A failed read proves this boundary row reached the real copy path.
        assertFalse("The last 24 hours must be attempted automatically", BuiltInRecorderImport.scan(context))
        assertEquals(0, BuiltInRecorderImport.state.value.olderCount)
        provider.addedAt--
        assertTrue("History must wait for explicit import", BuiltInRecorderImport.scan(context))
        assertEquals(1, BuiltInRecorderImport.state.value.olderCount)
        assertFalse("Explicit import must attempt the older source", BuiltInRecorderImport.scan(context, importOlder = true))
        assertEquals(0, provider.writes)
    }

    @Test fun enablingImportsRecentRowsIncludingTheBoundaryAndLeavesOlderRowsForExplicitImport() = runBlocking {
        val now = System.currentTimeMillis() / 1_000
        provider.addedAt = now - 60 // The owner's call just before enabling.
        provider.extraRows = listOf(
            AudioRow(3, "Boundary.m4a", now - 24 * 60 * 60 + 5), // 5 s margin: enable() reads the clock after `now`.
            AudioRow(4, "Older.m4a", now - 24 * 60 * 60 - 1),
            AudioRow(5, "Unknown date.m4a", 0)
        )
        provider.audioAvailable = true
        BuiltInRecorderImport.enable(context)
        val enabledAt = AppSettings(context).builtInImportEnabledAt
        val store = RecordingStore(context)
        assertEquals(setOf("Contact 2026-12-11 15-00-00.m4a", "Boundary.m4a"), store.all().map { it.importedFileName }.toSet())
        assertEquals(2, BuiltInRecorderImport.state.value.olderCount)
        assertTrue(store.all().all { it.filePath.endsWith(".enc") && it.durationMs == 3_000L })
        assertEquals(2, provider.reads)
        BuiltInRecorderImport.enable(context)
        assertEquals(enabledAt, AppSettings(context).builtInImportEnabledAt)
        assertEquals(2, provider.reads) // Enabling/rescanning cannot duplicate recent imports.
        assertTrue(BuiltInRecorderImport.scan(context, importOlder = true))
        assertEquals(4, store.all().size)
        assertEquals(0, BuiltInRecorderImport.state.value.olderCount)
        assertEquals(0, provider.writes)
    }

    @Test fun upgradeReleasesRecentSnapshotRowsWithoutReimportingOrFloodingOlderHistory() = runBlocking {
        val enabledAt = 200_000_999L
        AppSettings(context).builtInImportEnabledAt = enabledAt
        provider.addedAt = enabledAt / 1_000 - 60
        provider.extraRows = listOf(AudioRow(3, "Older.m4a", enabledAt / 1_000 - 24 * 60 * 60 - 1))
        provider.audioAvailable = true
        val prefs = SecureStorage.preferences(context, "built-in-import")
        val recentKey = provider.key(provider.rows.first())
        val oldKey = provider.key(provider.rows.last())
        prefs.edit().putStringSet("presentWhenEnabled", setOf(recentKey, oldKey)).commit()
        assertTrue(BuiltInRecorderImport.scan(context))
        assertEquals(1, RecordingStore(context).all().size)
        assertEquals(1, BuiltInRecorderImport.state.value.olderCount)
        assertEquals(setOf(oldKey), prefs.getStringSet("presentWhenEnabled", emptySet()))
        assertTrue(BuiltInRecorderImport.scan(context))
        assertEquals(1, provider.reads)
        assertEquals(enabledAt, AppSettings(context).builtInImportEnabledAt)
    }

    @Test fun automaticImportSwitchStopsCopiesAndResumesWithoutResettingHistoryCutoff() = runBlocking {
        val settings = AppSettings(context)
        val enabledAt = 200_000_999L
        settings.builtInImportEnabledAt = enabledAt
        provider.addedAt = enabledAt / 1_000 - 60
        provider.extraRows = listOf(AudioRow(3, "Older.m4a", enabledAt / 1_000 - 24 * 60 * 60 - 1))
        provider.audioAvailable = true
        settings.selectedApps = settings.selectedApps - com.callscribe.app.core.CallApp.PHONE
        assertTrue(BuiltInRecorderImport.scan(context))
        assertEquals("Off must never copy new phone recordings", 0, provider.reads)
        assertTrue(RecordingStore(context).all().isEmpty())
        assertEquals(enabledAt, settings.builtInImportEnabledAt)
        settings.selectedApps = settings.selectedApps + com.callscribe.app.core.CallApp.PHONE
        BuiltInRecorderImport.enable(context)
        assertEquals("Resuming must keep the original cutoff", enabledAt, settings.builtInImportEnabledAt)
        assertEquals(1, provider.reads)
        assertEquals(1, RecordingStore(context).all().size)
        assertEquals("History still needs the separate explicit action", 1, BuiltInRecorderImport.state.value.olderCount)
    }

    @Test fun recorderIsDetectedWithoutAudioPermissionFromEitherVivoSignal() = runBlocking {
        shadowOf(context as Application).denyPermissions(BuiltInRecorderImport.permission())
        Settings.Global.putInt(context.contentResolver, "call_record_state_global", 1)
        assertTrue(BuiltInRecorderImport.scan(context))
        assertTrue(BuiltInRecorderImport.state.value.recorderDetected)
        Settings.Global.putInt(context.contentResolver, "call_record_state_global", 0)
        val folder = File(Environment.getExternalStorageDirectory(), BuiltInRecordings.folders.first())
        folder.mkdirs()
        assertTrue(BuiltInRecorderImport.scan(context))
        assertTrue(BuiltInRecorderImport.state.value.recorderDetected)
        assertEquals(0, provider.queries)
        assertFalse(BuiltInRecorderImport.state.value.enabled)
        assertFalse(BuiltInRecorderImport.state.value.permission)
    }

    @Test fun excludedNamesAndFormattedNumbersNeverOpenOemAudioOrEnterTheLedger() = runBlocking {
        val settings = AppSettings(context)
        settings.builtInImportEnabledAt = 1_000
        provider.audioAvailable = true
        provider.extraRows = listOf(AudioRow(3, "09876543210 2026-12-11 15-01-00.m4a", 10),
            AudioRow(4, "Alice 2026-12-11 15-02-00.m4a", 10))
        settings.rules = RecordingRules(neverRecord = listOf(ContactRule("name", name = " contact "), ContactRule("number", number = "+91 98765 43210")))
        assertTrue(BuiltInRecorderImport.scan(context, importOlder = true))
        assertEquals(listOf("Alice 2026-12-11 15-02-00.m4a"), RecordingStore(context).all().map { it.importedFileName })
        assertEquals(1, provider.reads)
        assertEquals(1, SecureStorage.preferences(context, "built-in-import").getStringSet("imported", emptySet())?.size)
        assertEquals(0, BuiltInRecorderImport.state.value.olderCount)
        assertEquals(0, provider.writes)
    }

    @Test fun selectedModeImportsOnlyChosenContactAndRetainsExcludedSourcesForLaterRuleChanges() = runBlocking {
        val settings = AppSettings(context)
        settings.builtInImportEnabledAt = 1_000
        provider.audioAvailable = true
        settings.rules = RecordingRules(mode = RuleMode.ALLOWLIST, alwaysRecord = listOf(ContactRule("chosen", name = "Someone else")))
        assertTrue(BuiltInRecorderImport.scan(context, importOlder = true))
        assertEquals(0, provider.reads)
        assertTrue(RecordingStore(context).all().isEmpty())
        settings.rules = settings.rules.copy(alwaysRecord = listOf(ContactRule("chosen", name = "Contact")))
        assertTrue(BuiltInRecorderImport.scan(context, importOlder = true))
        assertEquals(1, provider.reads)
        assertEquals(1, RecordingStore(context).all().size)
        assertEquals(0, provider.writes)
    }

    @Test fun exclusionAddedWhileCopyingDiscardsStagingWithoutSavingOrCommittingLedger() = runBlocking {
        val settings = AppSettings(context)
        settings.builtInImportEnabledAt = 1_000
        provider.audioAvailable = true
        provider.onRead = { settings.rules = RecordingRules(neverRecord = listOf(ContactRule("late", name = "Contact"))) }
        assertTrue(BuiltInRecorderImport.scan(context))
        assertEquals(1, provider.reads)
        assertTrue(RecordingStore(context).all().isEmpty())
        assertTrue(File(context.noBackupFilesDir, "import-staging").listFiles().orEmpty().isEmpty())
        assertTrue(SecureStorage.preferences(context, "built-in-import").getStringSet("imported", emptySet()).isNullOrEmpty())
    }

    private data class AudioRow(val id: Long, val name: String, val addedAt: Long, val folder: String = "Recordings/Record/Call/")

    /** Rejects writes; returns both a known OEM row and an unrelated audio row. */
    private class AudioProvider : ContentProvider() {
        var queries = 0
        var writes = 0
        var selection: String? = null
        var filteredPending = false
        var rowId = 1L
        var addedAt = 10L
        var extraRows = emptyList<AudioRow>()
        var audioAvailable = false
        var reads = 0
        var onRead: (() -> Unit)? = null
        val rows get() = listOf(AudioRow(rowId, "Contact 2026-12-11 15-00-00.m4a", addedAt)) + extraRows
        fun key(row: AudioRow) = BuiltInRecordings.sourceKey(if (Build.VERSION.SDK_INT >= 29) "" else "external", row.folder, row.name)
        override fun onCreate() = true
        @Suppress("DEPRECATION")
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
            queries++
            this.selection = selection
            filteredPending = filteredPending || selection.orEmpty().contains("is_pending = 0")
            return MatrixCursor(projection).apply {
                val selected = if (uri.lastPathSegment?.toLongOrNull() != null) rows.filter { it.id == uri.lastPathSegment?.toLongOrNull() }
                    else rows + AudioRow(2, "Music.m4a", addedAt, "Music/")
                for (row in selected) {
                    addRow(projection!!.map { column -> when (column) {
                        MediaStore.Audio.Media._ID -> row.id
                        MediaStore.Audio.Media.DISPLAY_NAME -> row.name
                        MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DATE_MODIFIED -> row.addedAt
                        MediaStore.Audio.Media.SIZE -> 500L
                        MediaStore.Audio.Media.RELATIVE_PATH -> row.folder
                        MediaStore.Audio.Media.DATA -> "/sdcard/${row.folder}/${row.name}".replace("//", "/")
                        else -> null
                    } })
                }
            }
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            check(mode == "r")
            check(audioAvailable)
            reads++
            onRead?.invoke()
            val row = rows.single { it.id == uri.lastPathSegment!!.toLong() }
            val context = RuntimeEnvironment.getApplication()
            val id = UUID.nameUUIDFromBytes(key(row).toByteArray(Charsets.UTF_8)).toString()
            val staging = File(context.noBackupFilesDir, "import-staging/$id.m4a")
            ShadowMediaMetadataRetriever.addMetadata(staging.absolutePath, MediaMetadataRetriever.METADATA_KEY_DURATION, "3000")
            val audio = File(context.cacheDir, "fake-${row.id}.m4a").apply { writeBytes(ByteArray(500) { 7 }) }
            return ParcelFileDescriptor.open(audio, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri? { writes++; error("OEM writes forbidden") }
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int { writes++; error("OEM writes forbidden") }
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int { writes++; error("OEM writes forbidden") }
        override fun getType(uri: Uri) = "audio/mp4"
    }
}
