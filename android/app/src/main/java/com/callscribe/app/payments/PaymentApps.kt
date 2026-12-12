package com.callscribe.app.payments

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import com.callscribe.app.notifications.AppNotifications

data class PaymentApp(val packageName: String, val label: String)

/** Installed launchers only. No usage access, broad Accessibility subscription, or app force-stop. */
object PaymentApps {
    const val EXTRA_PACKAGE = "paymentPackage"
    val knownPackages = setOf("com.google.android.apps.nbu.paisa.user", "com.phonepe.app", "net.one97.paytm", "com.snapmint.customer.app")
    private var foregroundPayment: String? = null

    fun foreground(context: Context, packageName: String?) {
        val settings = AppSettings(context)
        foregroundPayment = packageName?.takeIf { it in knownPackages || it in settings.paymentAppPicks }
    }

    fun rememberPausedApp(context: Context, packageName: String? = null) {
        val settings = AppSettings(context)
        val candidate = packageName ?: foregroundPayment
        settings.lastPaymentPackage = candidate?.takeIf { it in knownPackages || it in settings.paymentAppPicks }
            ?.takeIf { app(context, it) != null }
        foregroundPayment = null
    }

    fun installed(context: Context): List<PaymentApp> = (knownPackages + AppSettings(context).paymentAppPicks)
        .mapNotNull { app(context, it) }.sortedBy { it.label.lowercase(java.util.Locale.ROOT) }

    fun selected(context: Context): PaymentApp? = AppSettings(context).let { settings ->
        settings.lastPaymentPackage?.takeIf { it in knownPackages || it in settings.paymentAppPicks }?.let { app(context, it) }
    }

    private fun app(context: Context, packageName: String): PaymentApp? = try {
        val manager = context.packageManager
        manager.getLaunchIntentForPackage(packageName)?.let {
            PaymentApp(packageName, manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString())
        }
    } catch (_: android.content.pm.PackageManager.NameNotFoundException) { null }
    catch (_: RuntimeException) { null }

    /** A user-selected launcher can extend the small known-package list. */
    fun pick(context: Context, packageName: String): Boolean {
        if (packageName == context.packageName || app(context, packageName) == null) return false
        val settings = AppSettings(context)
        if (packageName !in knownPackages) settings.paymentAppPicks = settings.paymentAppPicks + packageName
        settings.lastPaymentPackage = packageName
        WhatsAppPaymentSafety.showPaused(context)
        return true
    }

    fun restartIntent(launcher: Intent): Intent = Intent(launcher)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

    fun reopen(context: Context, packageName: String): Boolean {
        val settings = AppSettings(context)
        if (!settings.whatsAppPaymentPaused || (packageName !in knownPackages && packageName !in settings.paymentAppPicks)) return false
        return try {
            val launcher = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
            context.startActivity(restartIntent(launcher))
            Toast.makeText(AppNotifications.localized(context), R.string.payment_reopen_tip, Toast.LENGTH_LONG).show()
            true
        } catch (_: RuntimeException) { false }
    }

    fun reopenLabel(context: Context): String {
        val strings = AppNotifications.localized(context)
        return selected(context)?.let { strings.getString(R.string.payment_open_again, it.label) }
            ?: strings.getString(R.string.payment_choose_app)
    }

    fun reopenIntent(context: Context, choose: Boolean = false): Intent = Intent(context, PaymentReopenActivity::class.java)
        .setData(Uri.parse("callscribe://payments/${if (choose) "choose" else "reopen"}"))
        .putExtra(EXTRA_PACKAGE, if (choose) null else selected(context)?.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun reopenPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(context, 916,
        reopenIntent(context), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}
