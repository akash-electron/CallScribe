package com.callscribe.app.data

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.core.content.ContextCompat
import com.callscribe.app.core.ContactRule
import com.callscribe.app.core.PhoneNumbers
import java.util.UUID

/** Picker grants access to one phone row. Broad reads are only offered with existing permission. */
object RuleContacts {
    fun pickerIntent(): Intent = Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)

    fun canBrowse(context: Context): Boolean = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun chosen(context: Context, uri: Uri): ContactRule? {
        require(uri.scheme == "content" && uri.authority == ContactsContract.AUTHORITY)
        // Reject a collection URI; a successful picker must return a specific phone row.
        require(uri.lastPathSegment?.toLongOrNull() != null)
        return query(context, uri).firstOrNull()
    }

    fun search(context: Context, text: String): List<ContactRule> {
        check(canBrowse(context))
        return query(context, ContactsContract.CommonDataKinds.Phone.CONTENT_URI, text.trim())
    }

    private fun query(context: Context, uri: Uri, search: String? = null): List<ContactRule> {
        val selection = search?.takeIf(String::isNotEmpty)?.let { "${Phone.DISPLAY_NAME} LIKE ? OR ${Phone.NUMBER} LIKE ? OR ${Phone.NORMALIZED_NUMBER} LIKE ?" }
        val digits = search?.filter(Char::isDigit).orEmpty()
        val args = if (selection == null) null else arrayOf("%$search%", "%$search%", if (digits.isEmpty()) "%$search%" else "%$digits%")
        return context.contentResolver.query(uri, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), selection, args,
            if (search != null) "${Phone.DISPLAY_NAME} COLLATE LOCALIZED ASC" else null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0)?.trim()?.takeIf(String::isNotEmpty)
                    val number = PhoneNumbers.normalize(cursor.getString(1))
                    if (name != null || number != null) add(ContactRule(UUID.randomUUID().toString(), name, number))
                }
            }.distinctBy { it.name to it.number }
        } ?: error("Contacts unavailable")
    }
}
