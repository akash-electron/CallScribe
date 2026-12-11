package com.callscribe.app.data

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.MediaStore
import com.callscribe.app.core.BuiltInRecordings
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallerIdentity
import com.callscribe.app.importing.BuiltInRecorderImport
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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class CallerResolutionTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var calls: LookupProvider
    private lateinit var contacts: LookupProvider
    private val start = 1_797_000_000_000L
    private val number = "+919876543210"
    private fun recording(id: String = "test") = Recording(id, "unused.m4a.enc", start, durationMs = 30_000, callApp = CallApp.PHONE.name)

    @Before fun setUp() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val prefs = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        listOf("settings", "recordings", "caller-backfill").forEach { prefs[it] = context.getSharedPreferences("caller-$it", Context.MODE_PRIVATE) }
        calls = LookupProvider()
        contacts = LookupProvider()
        ShadowContentResolver.registerProviderInternal(CallLog.AUTHORITY, calls)
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, contacts)
        shadowOf(context as Application).denyPermissions(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS,
            BuiltInRecorderImport.permission())
    }

    @Test fun noOptionalPermissionsMeansNoProviderQueryAndRecordingStillWorks() {
        assertEquals("Unknown caller", CallerResolution.resolve(context, recording()).displayCaller)
        assertEquals(0, calls.queries)
        assertEquals(0, contacts.queries)
        val statusOnly = recording().copy(callerLabel = "घंटी बज रही है")
        assertEquals("Unknown caller", statusOnly.displayCaller)
    }

    @Test fun callLogIsMatchedByTimeAndContactsRequireTheirOwnPermission() {
        grant(Manifest.permission.READ_CALL_LOG)
        calls.rows = listOf(call(start - 100_000, "+14155552671", 10), call(start - 8_000, number, 40),
            call(start + 60_000, "+14155552671", 30), call(start, "+14155552671", 0, CallLog.Calls.MISSED_TYPE))
        val resolved = CallerResolution.resolve(context, recording())
        assertEquals(number, resolved.callerNumber)
        assertEquals(number, resolved.displayCaller)
        assertNull(resolved.callerName)
        assertEquals(0, contacts.queries)
        assertTrue(calls.lastSelection!!.contains(CallLog.Calls.DATE))
        assertEquals(listOf((start - 120_000).toString(), (start + 5_000).toString()), calls.lastArgs)
        grant(Manifest.permission.READ_CONTACTS)
        contacts.rows = listOf(mapOf(ContactsContract.PhoneLookup.DISPLAY_NAME to "प्रिया शर्मा"))
        val named = CallerResolution.resolve(context, resolved)
        assertEquals("प्रिया शर्मा", named.displayCaller)
        assertEquals(number, named.secondaryCallerNumber)
        assertTrue(contacts.lastUri.toString().contains(Uri.encode(number)))
    }

    @Test fun cachedCallLogNamesAreNotUsedWithoutContactsAccessAndAmbiguousRowsStayUnknown() {
        grant(Manifest.permission.READ_CALL_LOG)
        calls.rows = listOf(call(start, number, 30) + (CallLog.Calls.CACHED_NAME to "Cached private name"))
        assertNull(CallerResolution.resolve(context, recording()).callerName)
        calls.rows = listOf(call(start, number, 30), call(start, "+14155552671", 30))
        assertEquals("Unknown caller", CallerResolution.resolve(context, recording()).displayCaller)
    }

    @Test fun vivoFilenameNamesAndNumbersWinOverCallLogAndExistingMetadata() {
        grant(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS)
        calls.rows = listOf(call(start, "+14155552671", 30))
        contacts.rows = listOf(mapOf(ContactsContract.PhoneLookup.DISPLAY_NAME to "Contact from address book"))
        val stale = recording().withCaller(CallerIdentity(number = "+14155552671", name = "Wrong old label"))
        for (name in listOf("Priya Sharma", "प्रिया शर्मा")) {
            val resolved = CallerResolution.resolve(context, stale, "$name 2026-12-11 15-00-00.m4a")
            assertEquals(name, resolved.displayCaller)
            assertNull(resolved.callerNumber)
        }
        val resolved = CallerResolution.resolve(context, stale, "$number 2026-12-11 15-00-00.m4a")
        assertEquals(number, resolved.callerNumber)
        assertEquals("Contact from address book", resolved.callerName)
        assertEquals(0, calls.queries)
        assertEquals(1, contacts.queries)
    }

    @Test fun permissionsRevokedOrProvidersUnavailableDoNotBreakAudioFinalization() {
        grant(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS)
        calls.failure = SecurityException()
        assertTrue(CallerResolution.resolve(context, recording()).caller.isUnknown)
        calls.failure = IllegalStateException()
        assertTrue(CallerResolution.resolve(context, recording()).caller.isUnknown)
        contacts.failure = SecurityException()
        assertEquals(number, CallerResolution.resolve(context, recording().withCaller(CallerIdentity(number))).displayCaller)
    }

    @Test fun unknownBackfillRunsOnceAndRetriesWhenOptionalPermissionBecomesAvailable() {
        val store = RecordingStore(context)
        store.save(recording())
        val known = recording("known").withCaller(CallerIdentity(number, "Original name"))
        store.save(known)
        val voip = recording("voip").copy(callApp = CallApp.WHATSAPP.name)
        store.save(voip)
        CallerResolution.backfill(context)
        assertTrue(store.all().first { it.id == "test" }.caller.isUnknown)
        grant(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS)
        calls.rows = listOf(call(start, number, 30))
        contacts.rows = listOf(mapOf(ContactsContract.PhoneLookup.DISPLAY_NAME to "Priya"))
        CallerResolution.backfill(context)
        assertEquals("Priya", store.all().first { it.id == "test" }.displayCaller)
        assertEquals(known, store.all().first { it.id == "known" })
        assertEquals(voip, store.all().first { it.id == "voip" })
        val queries = calls.queries + contacts.queries
        CallerResolution.backfill(context)
        assertEquals(queries, calls.queries + contacts.queries)
    }

    @Test fun preUpgradeImportedUnknownCanBeResolvedByItsDeterministicMediaStoreIdentity() {
        grant(BuiltInRecorderImport.permission())
        val filename = "Priya Sharma 2026-12-11 15-00-00.m4a"
        val media = LookupProvider().apply { rows = listOf(mapOf(
            MediaStore.Audio.Media._ID to 12L, MediaStore.Audio.Media.DISPLAY_NAME to filename,
            MediaStore.Audio.Media.DATE_ADDED to 100L, MediaStore.Audio.Media.DATE_MODIFIED to 100L,
            MediaStore.Audio.Media.SIZE to 500L, MediaStore.Audio.Media.VOLUME_NAME to "external",
            MediaStore.Audio.Media.RELATIVE_PATH to "Recordings/Record/Call/",
            MediaStore.Audio.Media.DATA to "/sdcard/Recordings/Record/Call/$filename")) }
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, media)
        val key = BuiltInRecordings.sourceKey("external", "Recordings/Record/Call/", filename)
        val id = UUID.nameUUIDFromBytes(key.toByteArray(Charsets.UTF_8)).toString()
        val store = RecordingStore(context)
        store.save(recording(id).copy(source = BuiltInRecorderImport.BUILT_IN_SOURCE))
        CallerResolution.backfill(context)
        assertEquals("Priya Sharma", store.all().single().displayCaller)
        assertEquals(filename, store.all().single().importedFileName)
        assertEquals(1, media.queries)
        assertEquals(0, media.writes)
    }

    @Test fun metadataRoundTripPreservesBothFieldsAndOldLabelOnlyMetadataStillDisplays() {
        val store = RecordingStore(context)
        val sample = recording().withCaller(CallerIdentity(number, "Priya"))
            .copy(importedFileName = "Priya 2026-12-11 15-00-00.m4a")
        store.save(sample)
        assertEquals(sample, RecordingStore(context).all().single())
        assertEquals("Priya", sample.displayCaller)
        assertEquals(number, sample.secondaryCallerNumber)
        assertEquals(number, recording().copy(callerLabel = "9876543210").displayCaller)
        assertEquals("Old Contact", recording().copy(callerLabel = "Old Contact").displayCaller)
        SecureStorage.preferences(context, "recordings").edit().putString("items", """
            [{"id":"legacy","filePath":"old.enc","createdAt":1000,"callerLabel":"9876543210","callApp":"PHONE"}]
        """.trimIndent()).commit()
        assertEquals(number, RecordingStore(context).all().single().displayCaller)
    }

    private fun grant(vararg permissions: String) { shadowOf(context as Application).grantPermissions(*permissions) }
    private fun call(date: Long, number: String, durationSeconds: Long, type: Int = CallLog.Calls.INCOMING_TYPE): Map<String, Any> =
        mapOf(CallLog.Calls.DATE to date, CallLog.Calls.NUMBER to number, CallLog.Calls.DURATION to durationSeconds, CallLog.Calls.TYPE to type)

    private class LookupProvider : ContentProvider() {
        var rows = emptyList<Map<String, Any>>()
        var queries = 0
        var writes = 0
        var failure: RuntimeException? = null
        var lastSelection: String? = null
        var lastArgs: List<String>? = null
        var lastUri: Uri? = null
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): MatrixCursor {
            queries++
            lastSelection = selection; lastArgs = args?.toList(); lastUri = uri
            failure?.let { throw it }
            return MatrixCursor(projection).apply { rows.forEach { row -> addRow(projection!!.map { row[it] }) } }
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri? { writes++; error("read only") }
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int { writes++; error("read only") }
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int { writes++; error("read only") }
        override fun getType(uri: Uri) = "vnd.android.cursor.dir/calls"
    }
}
