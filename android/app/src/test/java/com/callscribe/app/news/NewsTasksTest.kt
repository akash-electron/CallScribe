package com.callscribe.app.news

import android.app.Application
import android.content.Context
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.updates.UpdateDeferred
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class NewsTasksTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private var requests = 0
    private var notifications = 0
    private var busy = false
    private var busyAfterFetch = false
    private var permitted = true
    private var now = NewsPolicy.OPEN_INTERVAL
    private var feed = NewsPolicyTest.feed()
    private lateinit var store: NewsStore

    @Before fun isolatePreferences() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val prefs = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        prefs["news"] = context.getSharedPreferences("news-test", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
        store = NewsStore(context)
    }

    private fun tasks() = NewsTasks(NewsStore(context), { busy }, {
        requests++
        if (busyAfterFetch) busy = true
        feed
    }, { if (permitted) notifications++; permitted }, { now })

    @Test fun persistsThrottleAndSeenIdsAcrossTaskAndStoreRecreation() {
        tasks().check()
        assertEquals(1, requests)
        assertEquals(1, notifications)
        assertEquals(setOf("welcome"), NewsStore(context).seen)
        now += NewsPolicy.OPEN_INTERVAL - 1
        tasks().check()
        assertEquals(1, requests)
        now++
        tasks().check()
        assertEquals(2, requests)
        assertEquals(1, notifications)
        assertEquals(1, store.items.size)
    }

    @Test fun malformedFeedKeepsTheLastGoodListAndStillConsumesTheSixHourBudget() {
        tasks().check()
        val good = store.items
        feed = "broken json"
        now += NewsPolicy.OPEN_INTERVAL
        tasks().check()
        assertEquals(good, store.items)
        tasks().check()
        assertEquals(2, requests)
        assertEquals(1, notifications)
    }

    @Test fun callBeforeFetchConsumesNothingAndCallAfterFetchDefersWithoutLosingTheAnnouncement() {
        busy = true
        assertThrows(UpdateDeferred::class.java) { tasks().check() }
        assertEquals(0, requests)
        assertEquals(0L, store.lastAttempt)
        busy = false
        busyAfterFetch = true
        assertThrows(UpdateDeferred::class.java) { tasks().check() }
        assertEquals(0, notifications)
        assertTrue(store.seen.isEmpty())
        busy = false
        busyAfterFetch = false
        tasks().check()
        assertEquals(1, requests)
        assertEquals(1, notifications)
    }

    @Test fun deniedNotificationsDoNotConsumeTheIdAndCanBeDeliveredWithoutRefetch() {
        permitted = false
        tasks().check()
        assertTrue(store.seen.isEmpty())
        permitted = true
        tasks().check()
        assertEquals(1, requests)
        assertEquals(1, notifications)
    }
}
