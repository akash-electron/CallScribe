package com.callscribe.app.ui

import android.Manifest
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessibilityNew
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.accessibility.DetectionDiagnostics
import com.callscribe.app.R
import com.callscribe.app.core.OnboardingStatus
import com.callscribe.app.core.PermissionDestination
import com.callscribe.app.core.SetupChip
import com.callscribe.app.core.SetupItem
import com.callscribe.app.core.SetupItemId
import com.callscribe.app.core.ShizukuStatus
import com.callscribe.app.core.permissionDestination
import com.callscribe.app.data.AppSettings
import com.callscribe.app.shizuku.ShizukuController
import com.callscribe.app.ui.theme.LocalSetupStatusColors
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.LocalBrandColors

@Composable
fun rememberOnboardingStatus(
    settings: AppSettings,
    shizuku: ShizukuStatus,
    refreshKey: Int,
    onGranted: (SetupItemId) -> Unit
): OnboardingStatus {
    val context = LocalContext.current
    val detectionHealth by DetectionDiagnostics.health.collectAsStateWithLifecycle()
    val builtInStatus by com.callscribe.app.selfadb.SelfAdbController.status.collectAsStateWithLifecycle()
    var status by remember(settings) { mutableStateOf(readOnboardingStatus(context, settings, shizuku)) }
    val notify by rememberUpdatedState(onGranted)
    val refresh by rememberUpdatedState {
        val next = readOnboardingStatus(context, settings, ShizukuController.status(context))
        val newlyGranted = next.newlyGrantedSince(status)
        status = next
        newlyGranted.forEach(notify)
    }
    LaunchedEffect(shizuku, refreshKey, detectionHealth, builtInStatus) { refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    DisposableEffect(context, settings) {
        val handler = Handler(Looper.getMainLooper())
        val manager = context.getSystemService(AccessibilityManager::class.java)
        val listener = AccessibilityManager.AccessibilityStateChangeListener { refresh() }
        manager.addAccessibilityStateChangeListener(listener, handler)
        // The overall Accessibility state can stay enabled while this specific service changes.
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) { refresh() }
        }
        try {
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, observer)
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED), false, observer)
        } catch (_: SecurityException) { /* ON_RESUME and AccessibilityManager still refresh status. */ }
        val preferences = settings.observeSetupStatus { refresh() }
        onDispose {
            manager.removeAccessibilityStateChangeListener(listener)
            context.contentResolver.unregisterContentObserver(observer)
            preferences.close()
        }
    }
    return status
}

fun setupItemTitle(id: SetupItemId): Int = when (id) {
    SetupItemId.MICROPHONE -> R.string.permission_microphone
    SetupItemId.PHONE_STATE -> R.string.permission_phone
    SetupItemId.NOTIFICATIONS -> R.string.permission_notifications
    SetupItemId.CALL_DETECTION -> R.string.setup_call_detection
    SetupItemId.BATTERY -> R.string.setup_battery
    SetupItemId.CALLER_ID -> R.string.setup_caller_id
    SetupItemId.CONTACTS -> R.string.setup_contacts
    SetupItemId.AUTOSTART -> R.string.setup_autostart
    SetupItemId.SELF_ADB -> R.string.better_call_audio
    SetupItemId.SHIZUKU -> R.string.setup_shizuku
    SetupItemId.DESKTOP -> R.string.setup_desktop
}

private fun runtimePermission(id: SetupItemId): String? = when (id) {
    SetupItemId.MICROPHONE -> Manifest.permission.RECORD_AUDIO
    SetupItemId.PHONE_STATE -> Manifest.permission.READ_PHONE_STATE
    SetupItemId.NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null
    SetupItemId.CALLER_ID -> Manifest.permission.READ_CALL_LOG
    SetupItemId.CONTACTS -> Manifest.permission.READ_CONTACTS
    else -> null
}

fun LazyListScope.setupChecklist(
    status: OnboardingStatus,
    settings: AppSettings,
    shizuku: ShizukuController,
    onRefresh: () -> Unit,
    onShizukuGuide: () -> Unit,
    onDesktop: () -> Unit,
    onSelfAdbGuide: () -> Unit = {}
) {
    setupChecklistGroups(status) { item ->
        SetupChecklistCard(item, status, settings, shizuku, onRefresh, onShizukuGuide, onDesktop, onSelfAdbGuide)
    }
}

internal fun LazyListScope.setupChecklistGroups(status: OnboardingStatus, row: @Composable (SetupItem) -> Unit) {
    item(key = "required checklist") {
        Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
            SectionTitle(stringResource(R.string.setup_required))
            GroupCard {
                status.items.filter { it.required }.forEachIndexed { index, item ->
                    if (index > 0) GroupDivider()
                    androidx.compose.runtime.key(item.id) {
                        row(item)
                    }
                }
            }
        }
    }
    item(key = "optional checklist") {
        Column(Modifier.padding(top = AppSpacing.tiny), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
            SectionTitle(stringResource(R.string.setup_optional))
            GroupCard {
                // Keep every optional status and action; the two common choices lead the group.
                val order = listOf(SetupItemId.SELF_ADB, SetupItemId.CONTACTS, SetupItemId.SHIZUKU)
                order.mapNotNull { id -> status.items.find { it.id == id } }.forEachIndexed { index, item ->
                    if (index > 0) GroupDivider()
                    androidx.compose.runtime.key(item.id) {
                        row(item)
                    }
                }
            }
        }
    }
    item(key = "other optional checklist") {
        GroupCard {
            listOf(SetupItemId.CALLER_ID, SetupItemId.AUTOSTART, SetupItemId.DESKTOP).forEachIndexed { index, id ->
                if (index > 0) GroupDivider()
                androidx.compose.runtime.key(id) {
                    row(status.items.single { it.id == id })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SetupChecklistCard(
    item: SetupItem,
    status: OnboardingStatus,
    settings: AppSettings,
    shizuku: ShizukuController,
    onRefresh: () -> Unit,
    onShizukuGuide: () -> Unit,
    onDesktop: () -> Unit,
    onSelfAdbGuide: () -> Unit
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val navigationContext = activity ?: context
    val permission = runtimePermission(item.id)
    var permissionRevision by remember { mutableIntStateOf(0) }
    val blocked = remember(permission, item.granted, permissionRevision) {
        permission != null && permissionDestination(item.granted,
            settings.permissionRequested(permission), activity?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, permission) } == true) == PermissionDestination.APP_INFO
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permission?.let(settings::markPermissionRequested)
        permissionRevision++
        onRefresh()
    }
    var awaitingAutostart by rememberSaveable { mutableStateOf(false) }
    var confirmAutostart by rememberSaveable { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        permissionRevision++
        if (awaitingAutostart) { awaitingAutostart = false; confirmAutostart = true }
    }
    if (confirmAutostart) AlertDialog(
        onDismissRequest = { confirmAutostart = false },
        title = { Text(stringResource(R.string.setup_autostart_confirm_title)) },
        text = { Text(stringResource(R.string.setup_autostart_confirm_help)) },
        confirmButton = {
            TextButton(onClick = { settings.autostartConfirmed = true; confirmAutostart = false; onRefresh() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.setup_mark_done))
            }
        },
        dismissButton = { TextButton(onClick = { confirmAutostart = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.setup_not_yet)) } }
    )
    var showHelp by rememberSaveable { mutableStateOf(false) }
    val button = when {
        permission != null && !blocked -> R.string.setup_grant
        item.id == SetupItemId.DESKTOP -> R.string.setup_pair_desktop
        item.id == SetupItemId.SHIZUKU -> when (status.shizuku) {
            ShizukuStatus.NOT_INSTALLED -> R.string.shizuku_guide
            ShizukuStatus.NOT_RUNNING -> R.string.shizuku_open
            ShizukuStatus.PERMISSION_NEEDED -> R.string.setup_grant
            ShizukuStatus.READY -> R.string.setup_open_settings
        }
        else -> R.string.setup_open_settings
    }
    val hint = when {
        permission != null && blocked -> R.string.setup_hint_app_permissions
        permission != null -> R.string.setup_hint_permission
        item.id == SetupItemId.CALL_DETECTION -> R.string.setup_hint_accessibility
        item.id == SetupItemId.BATTERY -> R.string.setup_hint_battery
        item.id == SetupItemId.AUTOSTART -> autostartHint()
        item.id == SetupItemId.DESKTOP -> R.string.setup_hint_pairing
        item.id == SetupItemId.SELF_ADB -> R.string.adb_step2_help
        else -> when (status.shizuku) {
            ShizukuStatus.NOT_INSTALLED -> R.string.setup_hint_shizuku_install
            ShizukuStatus.NOT_RUNNING -> R.string.setup_hint_shizuku_start
            ShizukuStatus.PERMISSION_NEEDED -> R.string.setup_hint_shizuku_permission
            ShizukuStatus.READY -> R.string.setup_hint_shizuku_ready
        }
    }
    SetupChecklistRow(item, onAction = { showHelp = true })
    if (showHelp) ModalBottomSheet(onDismissRequest = { showHelp = false }, containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = AppSpacing.large).padding(bottom = AppSpacing.large),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.medium)) {
            Text(stringResource(setupItemTitle(item.id)), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text(stringResource(setupItemReason(item.id)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(hint), style = MaterialTheme.typography.bodyLarge)
            if (item.id == SetupItemId.SHIZUKU) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        R.string.setup_shizuku_installed to (status.shizuku != ShizukuStatus.NOT_INSTALLED),
                        R.string.setup_shizuku_running to (status.shizuku == ShizukuStatus.PERMISSION_NEEDED || status.shizuku == ShizukuStatus.READY),
                        R.string.setup_shizuku_permission to (status.shizuku == ShizukuStatus.READY)
                    ).forEach { (label, ready) ->
                        Text(stringResource(R.string.setup_shizuku_fact, stringResource(label), stringResource(if (ready) R.string.setup_yes else R.string.setup_no)),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (item.id == SetupItemId.CALL_DETECTION && Build.VERSION.SDK_INT >= 33 && !item.granted) {
                AppCard {
                    Text(stringResource(R.string.setup_restricted_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.setup_restricted_steps), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { showHelp = false; openSetupSettings(navigationContext, appInfoIntent(context)) }, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) {
                        Text(stringResource(R.string.open_app_info))
                    }
                }
            }
            PrimaryButton(stringResource(button), onClick = {
                    showHelp = false
                    when {
                        permission != null -> {
                            if (blocked) openSetupSettings(navigationContext, appInfoIntent(context))
                            else try { launcher.launch(permission) }
                            catch (_: RuntimeException) { openSetupSettings(navigationContext, appInfoIntent(context)) }
                        }
                        item.id == SetupItemId.CALL_DETECTION -> openCallDetectionSettings(navigationContext)
                        item.id == SetupItemId.BATTERY -> requestUnrestrictedBattery(navigationContext)
                        item.id == SetupItemId.AUTOSTART -> { awaitingAutostart = openAutostartSettings(navigationContext) }
                        item.id == SetupItemId.DESKTOP -> onDesktop()
                        item.id == SetupItemId.SELF_ADB -> onSelfAdbGuide()
                        item.id == SetupItemId.SHIZUKU -> when (status.shizuku) {
                            ShizukuStatus.NOT_INSTALLED -> onShizukuGuide()
                            ShizukuStatus.PERMISSION_NEEDED -> {
                                if (shizuku.requestPermission() != null) {
                                    shizuku.openApp()
                                    Toast.makeText(context, R.string.setup_hint_shizuku_permission, Toast.LENGTH_LONG).show()
                                }
                            }
                            else -> if (shizuku.openApp() != null) Toast.makeText(context, R.string.shizuku_action_failed, Toast.LENGTH_LONG).show()
                        }
                    }
                }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun SetupChecklistRow(item: SetupItem, onAction: () -> Unit = {}) {
    val foreground by animateColorAsState(if (item.granted) LocalBrandColors.current.success else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "permission status")
    Row(Modifier.fillMaxWidth().animateContentSize().padding(horizontal = AppSpacing.rowInset, vertical = AppSpacing.small),
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.rowGap), verticalAlignment = Alignment.CenterVertically) {
        IconTile(when (item.id) {
            SetupItemId.MICROPHONE -> AppIcons.Mic
            SetupItemId.PHONE_STATE, SetupItemId.CALLER_ID -> AppIcons.Call
            SetupItemId.NOTIFICATIONS -> AppIcons.Notifications
            SetupItemId.CALL_DETECTION -> AppIcons.Accessibility
            SetupItemId.BATTERY -> AppIcons.Battery
            SetupItemId.CONTACTS -> AppIcons.Contacts
            SetupItemId.AUTOSTART -> AppIcons.Power
            SetupItemId.SHIZUKU, SetupItemId.SELF_ADB -> AppIcons.GraphicEq
            SetupItemId.DESKTOP -> AppIcons.Desktop
        })
        Column(Modifier.weight(1f)) {
            Text(stringResource(setupItemTitle(item.id)), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(setupItemReason(item.id)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (item.granted) {
            val statusLabel = stringResource(if (item.chip == SetupChip.DONE) R.string.setup_status_done else R.string.setup_status_granted)
            Row(Modifier.heightIn(min = AppSpacing.touchTarget).semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite; contentDescription = statusLabel
            }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpacing.tiny)) {
                Icon(AppIcons.Check, null, Modifier.size(AppSpacing.iconSmall), tint = foreground)
                Text(stringResource(R.string.setup_status_done), color = foreground, style = MaterialTheme.typography.labelLarge)
            }
        } else {
            val label = stringResource(when (item.id) {
                SetupItemId.CALL_DETECTION -> R.string.turn_on
                SetupItemId.SHIZUKU, SetupItemId.SELF_ADB, SetupItemId.DESKTOP, SetupItemId.AUTOSTART -> R.string.set_up
                else -> R.string.allow
            })
            ActionPill(label, onAction, outlined = !item.required,
                description = stringResource(R.string.setup_item_action, label, stringResource(setupItemTitle(item.id))))
        }
    }
}

private fun setupItemReason(id: SetupItemId): Int = when (id) {
    SetupItemId.MICROPHONE -> R.string.setup_why_microphone
    SetupItemId.PHONE_STATE -> R.string.setup_why_phone
    SetupItemId.NOTIFICATIONS -> R.string.setup_why_notifications
    SetupItemId.CALL_DETECTION -> R.string.setup_why_detection
    SetupItemId.BATTERY -> R.string.setup_why_battery
    SetupItemId.CALLER_ID -> R.string.setup_why_caller
    SetupItemId.CONTACTS -> R.string.setup_why_contacts
    SetupItemId.AUTOSTART -> R.string.setup_why_autostart
    SetupItemId.SELF_ADB -> R.string.setup_self_adb_reason
    SetupItemId.SHIZUKU -> R.string.setup_why_shizuku
    SetupItemId.DESKTOP -> R.string.setup_why_desktop
}
