package com.callscribe.app.news

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NewsPolicyTest {
    @Test fun detectsEachNewIdOnceAndPicksTheRequestedLanguage() {
        val item = NewsPolicy.parse(feed()).orEmpty().single()
        assertEquals("Welcome", item.title("en"))
        assertEquals("स्वागत है", item.title("hi-IN"))
        assertEquals("हिन्दी खबर", item.body("hi"))
        assertEquals("English news", item.body("fr"))
        assertEquals(listOf(item), NewsPolicy.newItems(listOf(item, item), emptySet()))
        assertTrue(NewsPolicy.newItems(listOf(item), setOf(item.id)).isEmpty())
    }

    @Test fun allowsOnlyHttpsBrowserLinks() {
        assertTrue(NewsPolicy.https("https://example.org/project?from=news#intro"))
        for (url in listOf("http://example.org", "javascript:alert(1)", "intent://app", "file:///private", "https://user@example.org", "https://example.org:444", "https:///broken")) {
            assertFalse(url, NewsPolicy.https(url))
            assertNull(NewsPolicy.parse(feed(url)))
        }
    }

    @Test fun ignoresBadJsonMissingFieldsInvalidDatesAndDuplicateIds() {
        for (value in listOf("", "[", "{}", "[true]", "[{}]", "null", "[1]")) assertNull(value, NewsPolicy.parse(value))
        assertNull(NewsPolicy.parse(JSONArray(feed()).apply { getJSONObject(0).put("date", "2026-02-30") }.toString()))
        assertNull(NewsPolicy.parse(JSONArray(feed()).apply { getJSONObject(0).put("title_en", 1) }.toString()))
        assertNull(NewsPolicy.parse(JSONArray(feed()).apply { put(getJSONObject(0)) }.toString()))
        assertEquals(emptyList<NewsItem>(), NewsPolicy.parse("[]"))
    }

    @Test fun openChecksAreThrottledAndUseThePublicReleasesRepository() {
        assertTrue(NewsPolicy.due(0, 1))
        assertFalse(NewsPolicy.due(100, 99))
        assertFalse(NewsPolicy.due(100, 100 + NewsPolicy.OPEN_INTERVAL - 1))
        assertTrue(NewsPolicy.due(100, 100 + NewsPolicy.OPEN_INTERVAL))
        assertEquals("https://raw.githubusercontent.com/akash-electron/CallScribe-releases/main/news/news.json", NewsPolicy.URL)
    }

    companion object {
        fun feed(url: String = "https://example.org/news") = JSONArray().put(JSONObject().put("id", "welcome")
            .put("date", "2026-12-12").put("title_en", "Welcome").put("title_hi", "स्वागत है")
            .put("body_en", "English news").put("body_hi", "हिन्दी खबर").put("url", url)).toString()
    }
}
