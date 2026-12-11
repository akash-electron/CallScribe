package com.callscribe.app.accessibility

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallNotificationDetection
import com.callscribe.app.core.DetectedCall

/** Optional ownership evidence. Recording always starts inside the connected accessibility service. */
class CallNotificationService : NotificationListenerService() {
    override fun onListenerConnected() {
        CallNotifications.calls.clear()
        runCatching { activeNotifications?.forEach(::onNotificationPosted) }
        CallAccessibilityService.refreshSignals()
    }
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val app = CallPackageResolver.fromPackage(sbn.packageName) ?: return
        if (app == CallApp.PHONE) return
        val notification = sbn.notification
        val extras = notification.extras
        val call = CallNotificationDetection.detect(app, notification.category == Notification.CATEGORY_CALL,
            extras.getString(Notification.EXTRA_TEMPLATE)?.endsWith("CallStyle") == true,
            notification.flags and Notification.FLAG_ONGOING_EVENT != 0,
            listOf(Notification.EXTRA_TITLE, "title", Notification.EXTRA_TITLE_BIG, Notification.EXTRA_TEXT).mapNotNull {
                extras.getCharSequence(it)?.toString()
            })
        if (call != null) {
            val previous = CallNotifications.calls.put(sbn.key, call.copy(caller =
                (CallNotifications.calls[sbn.key]?.caller ?: com.callscribe.app.core.CallerIdentity()).keepFirstGood(call.caller)))
            if (previous == null) DetectionDiagnostics.record(DetectionEvent.CALL_NOTIFICATION, app)
        } else CallNotifications.calls.remove(sbn.key)
        CallAccessibilityService.refreshSignals()
    }
    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        CallNotifications.calls.remove(sbn.key)?.let { DetectionDiagnostics.record(DetectionEvent.NOTIFICATION_REMOVED, it.app) }
        CallAccessibilityService.refreshSignals()
    }
    override fun onListenerDisconnected() { CallNotifications.calls.clear(); CallAccessibilityService.refreshSignals() }
}
internal object CallNotifications {
    val calls = java.util.concurrent.ConcurrentHashMap<String, DetectedCall>()
}
