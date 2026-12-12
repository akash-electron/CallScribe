package com.callscribe.app.news

import android.content.Context
import android.content.SharedPreferences
import com.callscribe.app.data.SecureStorage
import org.json.JSONArray

class NewsStore(context: Context) {
    private val prefs = SecureStorage.preferences(context.applicationContext, "news")
    var lastAttempt: Long
        get() = prefs.getLong("lastAttempt", 0)
        set(value) { check(prefs.edit().putLong("lastAttempt", value).commit()) }
    var items: List<NewsItem>
        get() = NewsPolicy.parse(prefs.getString("items", "[]").orEmpty()).orEmpty()
        set(value) { check(prefs.edit().putString("items", JSONArray().apply { value.forEach { put(it.json()) } }.toString()).commit()) }
    var seen: Set<String>
        get() = prefs.getStringSet("seen", emptySet()).orEmpty().toSet()
        set(value) { check(prefs.edit().putStringSet("seen", value).commit()) }
    fun observe(changed: () -> Unit): AutoCloseable {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> changed() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
}
