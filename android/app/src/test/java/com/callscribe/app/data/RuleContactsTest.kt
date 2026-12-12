package com.callscribe.app.data

import android.Manifest
import org.robolectric.annotation.ConscryptMode
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RuleContactsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun pickerReadsOnlyReturnedRowWithoutRequestingContactsPermission() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.READ_CONTACTS)
        val provider = ContactProvider()
        provider.attachInfo(context, ProviderInfo().apply { authority = ContactsContract.AUTHORITY; exported = true })
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider)
        val intent = RuleContacts.pickerIntent()
        assertEquals(Intent.ACTION_PICK, intent.action)
        assertEquals(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, intent.data)
        val chosenUri = Uri.parse("content://${ContactsContract.AUTHORITY}/data/42")
        val contact = RuleContacts.chosen(context, chosenUri)
        assertEquals("Priya", contact?.name)
        assertEquals("+919876543210", contact?.number)
        assertEquals(listOf(chosenUri), provider.reads)
        assertFalse(RuleContacts.canBrowse(context))
        assertThrows(IllegalStateException::class.java) { RuleContacts.search(context, "Priya") }
        assertThrows(IllegalArgumentException::class.java) { RuleContacts.chosen(context, ContactsContract.CommonDataKinds.Phone.CONTENT_URI) }
        assertEquals(1, provider.reads.size)
    }

    @Test fun broadSearchRequiresExistingPermissionAndBindsSearchAsData() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.READ_CONTACTS)
        val provider = ContactProvider()
        provider.attachInfo(context, ProviderInfo().apply { authority = ContactsContract.AUTHORITY; exported = true })
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, provider)
        assertEquals(1, RuleContacts.search(context, "Priya' OR 1=1").size)
        assertEquals("%Priya' OR 1=1%", provider.args?.first())
        assertEquals(listOf(ContactsContract.CommonDataKinds.Phone.CONTENT_URI), provider.reads)
    }

    private class ContactProvider : ContentProvider() {
        val reads = mutableListOf<Uri>()
        var args: Array<out String>? = null
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?) =
            MatrixCursor(projection).apply { reads += uri; args = selectionArgs; addRow(arrayOf("Priya", "09876543210")) }
        override fun getType(uri: Uri) = ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("No writes")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = error("No writes")
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = error("No writes")
    }
}
