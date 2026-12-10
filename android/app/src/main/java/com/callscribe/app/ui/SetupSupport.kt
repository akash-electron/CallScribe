package com.callscribe.app.ui

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.callscribe.app.BuildConfig
import com.callscribe.app.R
import com.callscribe.app.core.BatteryBrand
import com.callscribe.app.core.DiagnosticStatus
import com.callscribe.app.data.AppSettings
import com.callscribe.app.shizuku.ShizukuController

fun openSetupSettings(context: Context, intent: Intent) {
    try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (_: RuntimeException) { Toast.makeText(context, context.getString(R.string.open_settings_manually), Toast.LENGTH_LONG).show() }
}

fun copyDiagnostics(context: Context) {
    try {
        fun allowed(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        val accessibility = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabled = accessibility.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo.serviceInfo.packageName == context.packageName }
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val report = DiagnosticStatus(Build.VERSION.SDK_INT, BatteryBrand.from(Build.MANUFACTURER),
            allowed(Manifest.permission.RECORD_AUDIO), allowed(Manifest.permission.READ_PHONE_STATE),
            Build.VERSION.SDK_INT < 33 || allowed(Manifest.permission.POST_NOTIFICATIONS), enabled,
            power.isIgnoringBatteryOptimizations(context.packageName), runCatching { AppSettings(context).pairing() }.isSuccess,
            ShizukuController.status(context)).report(BuildConfig.VERSION_NAME)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("CallScribe diagnostics", report))
        Toast.makeText(context, R.string.diagnostics_copied, Toast.LENGTH_SHORT).show()
    } catch (_: RuntimeException) { Toast.makeText(context, R.string.diagnostics_failed, Toast.LENGTH_LONG).show() }
}

@Composable
fun BatteryGuidance() {
    val context = LocalContext.current
    val advice = when (BatteryBrand.from(Build.MANUFACTURER)) {
        BatteryBrand.XIAOMI -> R.string.battery_xiaomi
        BatteryBrand.OPPO -> R.string.battery_oppo
        BatteryBrand.VIVO -> R.string.battery_vivo
        BatteryBrand.REALME -> R.string.battery_realme
        BatteryBrand.ONEPLUS -> R.string.battery_oneplus
        BatteryBrand.SAMSUNG -> R.string.battery_samsung
        BatteryBrand.HUAWEI -> R.string.battery_huawei
        BatteryBrand.GENERIC -> R.string.battery_generic
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(advice))
        Text(stringResource(R.string.battery_variation))
        OutlinedButton(onClick = { openSetupSettings(context, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.allow_background))
        }
        OutlinedButton(onClick = { openSetupSettings(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.open_app_settings))
        }
    }
}
