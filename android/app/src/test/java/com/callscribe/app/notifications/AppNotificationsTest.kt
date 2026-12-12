package com.callscribe.app.notifications

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.Recording
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.news.NewsNotifications
import com.callscribe.app.news.NewsPolicy
import com.callscribe.app.news.NewsPolicyTest
import com.callscribe.app.updates.AndroidRelease
import com.callscribe.app.updates.UpdateDeferred
import com.callscribe.app.updates.UpdateNotifications
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class AppNotificationsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val manager: NotificationManager get() = context.getSystemService(NotificationManager::class.java)

    @Before fun isolate() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val prefs = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        prefs["settings"] = context.getSharedPreferences("notification-test-settings", Context.MODE_PRIVATE).also { it.edit().clear().commit() }
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_NORMAL
        AppNotifications.channels(context)
    }

    @Test fun createsDistinctChannelsAndSavedCallOpensTheMatchingDetailWithAnImmutableIntent() {
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(AppNotifications.RECORDING).importance)
        assertEquals("Recording in progress", manager.getNotificationChannel(AppNotifications.RECORDING).name.toString())
        assertEquals(setOf(AppNotifications.RECORDING, AppNotifications.SAVED, AppNotifications.UPDATES, AppNotifications.NEWS),
            manager.notificationChannels.map { it.id }.toSet())
        AppNotifications.saved(context, Recording("call-id", "", 1, callerLabel = "Private caller"))
        val notification = manager.activeNotifications.single().notification
        assertEquals(AppNotifications.SAVED, notification.channelId)
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
        assertTrue(notification.contentIntent.isImmutable)
        val intent = shadowOf(notification.contentIntent).savedIntent
        assertEquals(AppNotifications.DEST_DETAIL, intent.getStringExtra(AppNotifications.EXTRA_DESTINATION))
        assertEquals("call-id", intent.getStringExtra(AppNotifications.EXTRA_RECORDING))
    }

    @Test fun notificationPermissionChannelAndGlobalOptOutSuppressSavedAndNewsAlerts() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AppNotifications.saved(context, Recording("one", "", 1))
        assertTrue(manager.activeNotifications.isEmpty())
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(AppNotifications.allowed(context, AppNotifications.SAVED))
        shadowOf(manager).setNotificationsEnabled(true)
        val channel = manager.getNotificationChannel(AppNotifications.NEWS)
        manager.deleteNotificationChannel(AppNotifications.NEWS)
        manager.createNotificationChannel(android.app.NotificationChannel(AppNotifications.NEWS, channel.name, NotificationManager.IMPORTANCE_NONE))
        assertFalse(NewsNotifications.post(context, NewsPolicy.parse(NewsPolicyTest.feed())!!.single()))
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun newsLanguageAndSwitchAreRespectedAndUpdateNeverPostsDuringACall() {
        AppSettings(context).uiLanguage = "hi"
        val item = NewsPolicy.parse(NewsPolicyTest.feed())!!.single()
        assertTrue(NewsNotifications.post(context, item))
        assertEquals("स्वागत है", manager.activeNotifications.single().notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        manager.cancelAll()
        AppSettings(context).newsNotifications = false
        assertTrue(NewsNotifications.post(context, item))
        assertTrue(manager.activeNotifications.isEmpty())
        context.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_IN_COMMUNICATION
        assertThrows(UpdateDeferred::class.java) { UpdateNotifications.available(context, AndroidRelease("v1.2.3", "Changes", 3)) }
        assertTrue(manager.activeNotifications.isEmpty())
        context.getSystemService(AudioManager::class.java).mode = AudioManager.MODE_NORMAL
        assertTrue(UpdateNotifications.available(context, AndroidRelease("v1.2.3", "Changes", 3)))
        val intent = shadowOf(manager.activeNotifications.single().notification.contentIntent).savedIntent
        assertEquals(AppNotifications.DEST_UPDATE, intent.getStringExtra(AppNotifications.EXTRA_DESTINATION))
    }

    @Test fun savedAndUpdateSwitchesPersistAndSuppressOnlyTheirOptionalAlerts() {
        val settings = AppSettings(context)
        assertTrue(settings.savedNotifications)
        assertTrue(settings.updateNotifications)
        settings.savedNotifications = false
        settings.updateNotifications = false
        assertFalse(AppSettings(context).savedNotifications)
        assertFalse(AppSettings(context).updateNotifications)
        AppNotifications.saved(context, Recording("muted", "", 1))
        assertTrue(UpdateNotifications.available(context, AndroidRelease("v1.2.3", "Changes", 3)))
        UpdateNotifications.ready(context)
        assertTrue(manager.activeNotifications.isEmpty())
        assertTrue(settings.autoUpdateCheck)
        assertTrue(settings.newsNotifications)
        assertTrue(AppNotifications.allowed(context, AppNotifications.RECORDING))
        settings.savedNotifications = true
        settings.updateNotifications = true
        AppNotifications.saved(context, Recording("restored", "", 1))
        assertTrue(UpdateNotifications.available(context, AndroidRelease("v1.2.3", "Changes", 3)))
        assertEquals(setOf(AppNotifications.SAVED, AppNotifications.UPDATES), manager.activeNotifications.map { it.notification.channelId }.toSet())
    }
}
