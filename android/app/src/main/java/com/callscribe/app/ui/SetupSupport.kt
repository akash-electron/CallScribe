package com.callscribe.app.ui

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.callscribe.app.BuildConfig
import com.callscribe.app.R
import com.callscribe.app.accessibility.CallAccessibilityService
import com.callscribe.app.core.BatteryBrand
import com.callscribe.app.core.DiagnosticStatus
import com.callscribe.app.core.OnboardingStatus
import com.callscribe.app.core.ShizukuStatus
import com.callscribe.app.data.AppSettings
import com.callscribe.app.shizuku.ShizukuController
import com.callscribe.app.ui.theme.AppIcons

fun openSetupSettings(context: Context, vararg intents: Intent): Boolean {
    intents.forEach { intent ->
        try {
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return true
        } catch (_: RuntimeException) { /* Try the next supported settings page. */ }
    }
    Toast.makeText(context, R.string.open_settings_manually, Toast.LENGTH_LONG).show()
    return false
}

fun appInfoIntent(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

fun callDetectionEnabled(context: Context): Boolean {
    val component = ComponentName(context, CallAccessibilityService::class.java)
    val listed = runCatching {
        context.getSystemService(AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { ComponentName(it.resolveInfo.serviceInfo.packageName, it.resolveInfo.serviceInfo.name) == component }
    }.getOrDefault(false)
    if (listed) return true
    return runCatching {
        Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1 &&
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component }
    }.getOrDefault(false)
}

fun readOnboardingStatus(context: Context, settings: AppSettings, shizuku: ShizukuStatus): OnboardingStatus {
    fun allowed(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    return OnboardingStatus(
        sdk = Build.VERSION.SDK_INT,
        microphone = allowed(Manifest.permission.RECORD_AUDIO),
        phoneState = allowed(Manifest.permission.READ_PHONE_STATE),
        notifications = Build.VERSION.SDK_INT < 33 || allowed(Manifest.permission.POST_NOTIFICATIONS),
        callDetection = callDetectionEnabled(context) && CallAccessibilityService.connected.value &&
            com.callscribe.app.accessibility.DetectionDiagnostics.health.value.active(),
        batteryUnrestricted = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
        callerId = allowed(Manifest.permission.READ_CALL_LOG),
        contacts = allowed(Manifest.permission.READ_CONTACTS),
        autostartConfirmed = settings.autostartConfirmed,
        shizuku = shizuku,
        paired = runCatching { settings.pairing() }.isSuccess,
        selfAdbReady = com.callscribe.app.selfadb.SelfAdbController.status.value.state == com.callscribe.app.selfadb.SelfAdbState.CONNECTED
    )
}

fun openCallDetectionSettings(context: Context) {
    val component = ComponentName(context, CallAccessibilityService::class.java)
    val highlight = Bundle().apply { putString(":settings:fragment_args_key", component.flattenToString()) }
    openSetupSettings(context,
        // This Settings action is not exposed in the public SDK; OEMs may omit it.
        Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, component),
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .putExtra(":settings:fragment_args_key", component.flattenToString())
            .putExtra(":settings:show_fragment_args", highlight),
        appInfoIntent(context)
    )
}

fun requestUnrestrictedBattery(context: Context) {
    if (context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)) {
        openSetupSettings(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appInfoIntent(context))
        return
    }
    openSetupSettings(context,
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        appInfoIntent(context)
    )
}

fun openAutostartSettings(context: Context): Boolean {
    val components = when (BatteryBrand.from(Build.MANUFACTURER)) {
        BatteryBrand.VIVO -> listOf(
            "com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
            "com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
            "com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"
        )
        BatteryBrand.XIAOMI -> listOf("com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity")
        BatteryBrand.OPPO, BatteryBrand.REALME, BatteryBrand.ONEPLUS -> listOf(
            "com.oplus.safecenter/com.oplus.safecenter.startupapp.StartupAppListActivity",
            "com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity",
            "com.coloros.safecenter/com.coloros.safecenter.startupapp.StartupAppListActivity",
            "com.oplus.battery/com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"
        )
        BatteryBrand.SAMSUNG -> listOf(
            "com.samsung.android.lool/com.samsung.android.sm.battery.ui.BatteryActivity",
            "com.samsung.android.lool/com.samsung.android.sm.ui.battery.BatteryActivity",
            "com.samsung.android.sm/com.samsung.android.sm.ui.battery.BatteryActivity"
        )
        BatteryBrand.HUAWEI -> listOf("com.huawei.systemmanager/com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
        BatteryBrand.GENERIC -> emptyList()
    }
    val intents = components.mapNotNull { ComponentName.unflattenFromString(it) }.map { component ->
        Intent().setComponent(component)
            .putExtra("package_name", context.packageName)
            .putExtra("packageName", context.packageName)
    } + appInfoIntent(context)
    return openSetupSettings(context, *intents.toTypedArray())
}

fun autostartHint(): Int = when (BatteryBrand.from(Build.MANUFACTURER)) {
    BatteryBrand.VIVO -> R.string.setup_autostart_vivo
    BatteryBrand.XIAOMI -> R.string.setup_autostart_xiaomi
    BatteryBrand.OPPO, BatteryBrand.REALME, BatteryBrand.ONEPLUS -> R.string.setup_autostart_oppo
    BatteryBrand.SAMSUNG -> R.string.setup_autostart_samsung
    BatteryBrand.HUAWEI -> R.string.setup_autostart_huawei
    BatteryBrand.GENERIC -> R.string.setup_autostart_generic
}

@Composable
fun SetupOverflowMenu() {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(AppIcons.MoreVert, stringResource(R.string.setup_more_options))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.copy_diagnostics)) }, onClick = {
                expanded = false
                copyDiagnostics(context)
            })
        }
    }
}

fun copyDiagnostics(context: Context) {
    try {
        fun allowed(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        val enabled = callDetectionEnabled(context)
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val report = DiagnosticStatus(Build.VERSION.SDK_INT, BatteryBrand.from(Build.MANUFACTURER),
            allowed(Manifest.permission.RECORD_AUDIO), allowed(Manifest.permission.READ_PHONE_STATE),
            Build.VERSION.SDK_INT < 33 || allowed(Manifest.permission.POST_NOTIFICATIONS), enabled,
            power.isIgnoringBatteryOptimizations(context.packageName), runCatching { AppSettings(context).pairing() }.isSuccess,
            ShizukuController.status(context)).report(BuildConfig.VERSION_NAME)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.diagnostics_label), report))
        Toast.makeText(context, R.string.diagnostics_copied, Toast.LENGTH_SHORT).show()
    } catch (_: RuntimeException) { Toast.makeText(context, R.string.diagnostics_failed, Toast.LENGTH_LONG).show() }
}

@Composable
fun BatteryGuidance() {
    val context = LocalContext.current
    val navigationContext = LocalActivity.current ?: context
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
        OutlinedButton(onClick = { requestUnrestrictedBattery(navigationContext) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.allow_background))
        }
        OutlinedButton(onClick = { openSetupSettings(navigationContext, appInfoIntent(context)) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.open_app_settings))
        }
    }
}
