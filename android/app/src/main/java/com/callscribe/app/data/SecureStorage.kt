package com.callscribe.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File

/** Keys stay in Android Keystore. Never fall back to plaintext after a key/storage error. */
@Suppress("DEPRECATION")
object SecureStorage {
    private val preferences = mutableMapOf<String, SharedPreferences>()

    @Synchronized
    fun preferences(context: Context, name: String): SharedPreferences = preferences.getOrPut(name) {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        val encrypted = EncryptedSharedPreferences.create(context, "secure_$name", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
        val legacy = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        if (legacy.all.isNotEmpty()) {
            val editor = encrypted.edit()
            legacy.all.forEach { (keyName, value) ->
                if (!encrypted.contains(keyName)) when (value) {
                    is String -> editor.putString(keyName, value)
                    is Boolean -> editor.putBoolean(keyName, value)
                    is Int -> editor.putInt(keyName, value)
                    is Long -> editor.putLong(keyName, value)
                    is Float -> editor.putFloat(keyName, value)
                    is Set<*> -> editor.putStringSet(keyName, value.filterIsInstance<String>().toSet())
                }
            }
            check(editor.commit()) { "Could not migrate private settings" }
            check(legacy.edit().clear().commit()) { "Could not remove old private settings" }
            context.deleteSharedPreferences(name)
        }
        encrypted
    }

    private fun encryptedFile(context: Context, file: File): EncryptedFile {
        val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        return EncryptedFile.Builder(context, file, key, EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB).build()
    }

    fun encrypt(context: Context, source: File, destination: File) {
        check(source.isFile) { "Audio is unavailable" }
        destination.parentFile?.mkdirs()
        try {
            encryptedFile(context, destination).openFileOutput().use { output -> source.inputStream().use { it.copyTo(output) } }
        } catch (failure: Exception) {
            destination.delete()
            throw failure
        }
    }

    fun decrypt(context: Context, source: File, destination: File) {
        destination.parentFile?.mkdirs()
        try {
            encryptedFile(context, source).openFileInput().use { input -> destination.outputStream().use { input.copyTo(it) } }
        } catch (failure: Exception) {
            destination.delete()
            throw failure
        }
    }
}
