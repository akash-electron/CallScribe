package com.callscribe.app.news

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.LocalDate

data class NewsItem(val id: String, val date: String, val titleEn: String, val titleHi: String,
                    val bodyEn: String, val bodyHi: String, val url: String) {
    fun title(language: String): String = if (language.substringBefore('-') == "hi") titleHi else titleEn
    fun body(language: String): String = if (language.substringBefore('-') == "hi") bodyHi else bodyEn
    fun json(): JSONObject = JSONObject().put("id", id).put("date", date).put("title_en", titleEn)
        .put("title_hi", titleHi).put("body_en", bodyEn).put("body_hi", bodyHi).put("url", url)
}

object NewsPolicy {
    const val URL = "https://raw.githubusercontent.com/akash-electron/CallScribe-releases/main/news/news.json"
    const val OPEN_INTERVAL = 6L * 60 * 60 * 1000
    const val MAX_BYTES = 512 * 1024
    fun due(last: Long, now: Long): Boolean = last == 0L || now - last >= OPEN_INTERVAL
    fun https(value: String): Boolean = runCatching { URI(value).let {
        it.scheme == "https" && !it.host.isNullOrBlank() && it.rawUserInfo == null && it.port in setOf(-1, 443)
    } }.getOrDefault(false)

    /** Reject an invalid feed as a whole and keep the last good cache. */
    fun parse(value: String): List<NewsItem>? = runCatching {
        require(value.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        val array = JSONArray(value)
        require(array.length() <= 200)
        val ids = mutableSetOf<String>()
        (0 until array.length()).map { index ->
            val item = array.getJSONObject(index)
            fun text(key: String, limit: Int): String = (item.get(key) as? String)?.trim()?.takeIf { it.isNotEmpty() && it.length <= limit }
                ?: error("Invalid news field")
            val id = text("id", 120)
            require(ids.add(id))
            val date = text("date", 10).also { LocalDate.parse(it) }
            val url = text("url", 2048).also { require(https(it)) }
            NewsItem(id, date, text("title_en", 200), text("title_hi", 200), text("body_en", 4000), text("body_hi", 4000), url)
        }
    }.getOrNull()

    fun newItems(items: List<NewsItem>, seen: Set<String>): List<NewsItem> = items.distinctBy { it.id }.filter { it.id !in seen }
}
