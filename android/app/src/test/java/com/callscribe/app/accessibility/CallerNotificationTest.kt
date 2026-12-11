package com.callscribe.app.accessibility

import android.app.Application
import android.app.Notification
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import com.callscribe.app.core.CallApp
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class CallerNotificationTest {
    @After fun clear() { CallNotifications.calls.clear() }

    @Test fun incomingAndOngoingNotificationExtrasSupplyCallerInEnglishAndHindi() {
        val service = Robolectric.buildService(CallNotificationService::class.java).create().get()
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) for (titleKey in listOf("title", Notification.EXTRA_TITLE, Notification.EXTRA_TEXT)) {
            for ((name, status) in listOf("Priya Sharma" to "Incoming voice call", "प्रिया शर्मा" to "आने वाली वॉइस कॉल")) {
                val notification = Notification.Builder(RuntimeEnvironment.getApplication(), "calls")
                    .setCategory(Notification.CATEGORY_CALL).setSmallIcon(android.R.drawable.sym_call_incoming).build()
                notification.extras.putCharSequence(titleKey, name)
                notification.extras.putCharSequence(if (titleKey == Notification.EXTRA_TEXT) Notification.EXTRA_TITLE else Notification.EXTRA_TEXT, status)
                val sbn = sbn(pkg, notification)
                service.onNotificationPosted(sbn) // Incoming notifications need not have FLAG_ONGOING_EVENT.
                assertEquals("$pkg/$titleKey", name, CallNotifications.calls[sbn.key]?.caller?.name)
                notification.flags = notification.flags or Notification.FLAG_ONGOING_EVENT
                notification.extras.putCharSequence(titleKey, "Ringing")
                service.onNotificationPosted(sbn)
                assertEquals(name, CallNotifications.calls[sbn.key]?.caller?.name)
                service.onNotificationRemoved(sbn)
                assertTrue(CallNotifications.calls.isEmpty())
            }
        }
    }

    @Test fun messagesMissedCallsAndUnsupportedPackagesAreNotIdentityEvidence() {
        val service = Robolectric.buildService(CallNotificationService::class.java).create().get()
        val message = Notification.Builder(RuntimeEnvironment.getApplication(), "calls").setContentTitle("Chat Contact")
            .setContentText("Hi there").setSmallIcon(android.R.drawable.sym_call_incoming).build()
        service.onNotificationPosted(sbn("com.whatsapp", message))
        assertTrue(CallNotifications.calls.isEmpty())
        message.category = Notification.CATEGORY_CALL
        message.extras.putCharSequence(Notification.EXTRA_TEXT, "Missed call")
        service.onNotificationPosted(sbn("com.whatsapp", message))
        service.onNotificationPosted(sbn("com.example.chat", message))
        assertTrue(CallNotifications.calls.isEmpty())
    }

    @Test fun statusTitleAndNumberTextDoNotSaveStatusAsNameAndDisconnectClearsData() {
        val service = Robolectric.buildService(CallNotificationService::class.java).create().get()
        val notification = Notification.Builder(RuntimeEnvironment.getApplication(), "calls").setCategory(Notification.CATEGORY_CALL)
            .setContentTitle("WhatsApp voice call").setContentText("9876543210").build()
        val sbn = sbn("com.whatsapp", notification)
        service.onNotificationPosted(sbn)
        assertEquals(CallApp.WHATSAPP, CallNotifications.calls[sbn.key]?.app)
        assertNull(CallNotifications.calls[sbn.key]?.caller?.name)
        assertEquals("+919876543210", CallNotifications.calls[sbn.key]?.caller?.number)
        service.onListenerDisconnected()
        assertTrue(CallNotifications.calls.isEmpty())
    }

    @Suppress("DEPRECATION")
    private fun sbn(pkg: String, notification: Notification) = StatusBarNotification(pkg, pkg, 7, null, 10001, 0, 0,
        notification, UserHandle.getUserHandleForUid(10001), 10_000)
}
