package com.callscribe.app.accessibility

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.callscribe.app.core.CallApp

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
        val ongoing = sbn.notification.flags and Notification.FLAG_ONGOING_EVENT != 0 &&
            (sbn.notification.category == Notification.CATEGORY_CALL ||
                sbn.notification.extras.getString(Notification.EXTRA_TEMPLATE)?.endsWith("CallStyle") == true)
        if (ongoing && CallNotifications.calls.put(sbn.key, app) == null) DetectionDiagnostics.record(DetectionEvent.CALL_NOTIFICATION, app)
        if (!ongoing) CallNotifications.calls.remove(sbn.key)
        CallAccessibilityService.refreshSignals()
    }
    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        CallNotifications.calls.remove(sbn.key)?.let { DetectionDiagnostics.record(DetectionEvent.NOTIFICATION_REMOVED, it) }
        CallAccessibilityService.refreshSignals()
    }
    override fun onListenerDisconnected() { CallNotifications.calls.clear(); CallAccessibilityService.refreshSignals() }
}
internal object CallNotifications {
    val calls = java.util.concurrent.ConcurrentHashMap<String, CallApp>()
}
