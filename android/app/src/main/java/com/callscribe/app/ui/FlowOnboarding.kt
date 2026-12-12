package com.callscribe.app.ui

import com.callscribe.app.ui.theme.MotionOutlinedButton as OutlinedButton
import com.callscribe.app.ui.theme.MotionTextButton as TextButton

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BluetoothAudio
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.callscribe.app.R
import com.callscribe.app.core.FlowPermission
import com.callscribe.app.core.PermissionDestination
import com.callscribe.app.core.PermissionStepState
import com.callscribe.app.core.ShizukuStatus
import com.callscribe.app.core.permissionDestination
import com.callscribe.app.data.AppSettings
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppMotion
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.LocalBrandColors
import com.callscribe.app.ui.theme.LocalMotionEnabled
import com.callscribe.app.ui.theme.ListEntrance
import androidx.compose.animation.core.tween

@Composable
internal fun FlowOnboarding(settings: AppSettings, onDone: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val motion = LocalMotionEnabled.current
    val pageState = rememberSaveable { mutableIntStateOf(settings.setupStep) }
    val step = pageState.intValue
    var revision by remember { mutableIntStateOf(0) }
    val status = rememberOnboardingStatus(settings, ShizukuStatus.NOT_INSTALLED, revision) { }
    val permissions = remember(context, revision) {
        PermissionStepState(Build.VERSION.SDK_INT, FlowPermission.entries.filter { item ->
            val permission = item.permission(Build.VERSION.SDK_INT)
            (permission == null || ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) &&
                (item != FlowPermission.NOTIFICATIONS || NotificationManagerCompat.from(context).areNotificationsEnabled())
        }.toSet())
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    fun move(page: Int) {
        val target = page.coerceIn(0, 5)
        pageState.intValue = target
        settings.setupStep = target
    }
    fun next() { if (step == 5) onDone() else move(step + 1) }
    BackHandler(step > 0) { move(step - 1) }
    val importAction = rememberBuiltInImportAction(settings)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        revision++
        com.callscribe.app.data.CallerResolution.enqueue(context)
    }
    fun request(item: FlowPermission) {
        val permission = item.permission(Build.VERSION.SDK_INT)
        val navigationContext = activity ?: context
        if (item == FlowPermission.AUDIO) { importAction.request(); return }
        if (item == FlowPermission.NOTIFICATIONS && (permission == null ||
                ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED)) {
            openSetupSettings(navigationContext, android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName), appInfoIntent(context))
            return
        }
        if (permission == null || permissions.allowed(item)) {
            if (item == FlowPermission.NOTIFICATIONS) openSetupSettings(navigationContext,
                android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName), appInfoIntent(context))
            else openSetupSettings(navigationContext, appInfoIntent(context))
            return
        }
        val blocked = permissionDestination(false, settings.permissionRequested(permission),
            activity?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, permission) } == true) == PermissionDestination.APP_INFO
        if (blocked) openSetupSettings(navigationContext, appInfoIntent(context))
        else {
            settings.markPermissionRequested(permission)
            try { launcher.launch(permission) }
            catch (_: RuntimeException) { openSetupSettings(navigationContext, appInfoIntent(context)) }
        }
    }
    Scaffold(topBar = { AppBar(onBack = if (step > 0) ({ move(step - 1) }) else null,
        actions = { SetupOverflowMenu() }) }, bottomBar = {
        key(step) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxWidth().navigationBarsPadding(), contentAlignment = Alignment.Center) {
                Row(Modifier.widthIn(max = AppSpacing.contentWidth).fillMaxWidth().padding(AppSpacing.page),
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = ::next, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) {
                        Text(stringResource(R.string.flow_later))
                    }
                    PrimaryButton(stringResource(if (step == 5) R.string.flow_home else R.string.continue_setup),
                        ::next, Modifier.weight(1f))
                }
            }
        }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = AppSpacing.contentWidth).fillMaxWidth().padding(horizontal = AppSpacing.page),
                verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                Text(stringResource(R.string.flow_progress, step + 1, 6), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                LinearProgressIndicator(progress = { (step + 1) / 6f }, modifier = Modifier.fillMaxWidth(),
                    gapSize = 0.dp, drawStopIndicator = {})
            }
            AnimatedContent(step, Modifier.fillMaxWidth().weight(1f).pointerInput(step) {
                var distance = 0f
                detectHorizontalDragGestures(onDragStart = { distance = 0f }, onHorizontalDrag = { change, drag ->
                    distance += drag
                    change.consume()
                }, onDragEnd = {
                    if (kotlin.math.abs(distance) > size.width / 5) move(step + if (distance < 0) 1 else -1)
                })
            }, transitionSpec = {
                if (!motion) EnterTransition.None togetherWith ExitTransition.None
                else {
                    val direction = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(tween(AppMotion.standard, easing = AppMotion.emphasized)) { direction * it / 8 } +
                        fadeIn(tween(AppMotion.standard, easing = AppMotion.emphasized))) togetherWith
                        (slideOutHorizontally(tween(AppMotion.standard, easing = AppMotion.emphasized)) { -direction * it / 8 } +
                            fadeOut(tween(AppMotion.standard, easing = AppMotion.emphasized)))
                }
            }, label = "setup page") { page ->
                key(page) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    ListEntrance { LazyColumn(Modifier.widthIn(max = AppSpacing.contentWidth).fillMaxSize(),
                        contentPadding = PaddingValues(AppSpacing.page), verticalArrangement = Arrangement.spacedBy(AppSpacing.medium)) {
                        item(key = "heading-$page") { Text(stringResource(flowTitle(page)), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() }) }
                        when (page) {
                            0 -> {
                                item { Text(stringResource(R.string.flow_language_help)); LanguagePicker() }
                            }
                            1 -> {
                                item { FlowPoint(AppIcons.Call, R.string.flow_welcome_record) }
                                item { FlowPoint(AppIcons.Notes, R.string.flow_welcome_notes) }
                                item { FlowPoint(AppIcons.Shield, R.string.flow_welcome_privacy) }
                            }
                            2 -> {
                                item { Text(stringResource(R.string.flow_permission_help), style = MaterialTheme.typography.bodyMedium) }
                                permissions.cards.forEach { permission -> item(key = permission) {
                                    PermissionCard(permission, permissions.allowed(permission)) { request(permission) }
                                } }
                                if (importAction.failed) item { Text(stringResource(R.string.builtin_import_failed), color = MaterialTheme.colorScheme.error) }
                            }
                            3 -> {
                                item { AppCard {
                                    SectionTitle(stringResource(R.string.setup_battery), AppIcons.Battery)
                                    Text(stringResource(R.string.setup_why_battery))
                                     PermissionSetting(status.batteryUnrestricted, stringResource(R.string.allow_background)) {
                                         requestUnrestrictedBattery(activity ?: context)
                                     }
                                } }
                                item { AppCard {
                                    SectionTitle(stringResource(R.string.setup_autostart), AppIcons.Power)
                                    Text(stringResource(autostartHint()))
                                    TextButton(onClick = { openAutostartSettings(activity ?: context) }, Modifier.heightIn(min = AppSpacing.touchTarget)) {
                                        Text(stringResource(R.string.setup_open_settings))
                                    }
                                    SettingsToggle(stringResource(R.string.flow_background_confirm), stringResource(R.string.flow_background_manual),
                                        status.autostartConfirmed) { settings.autostartConfirmed = it; revision++ }
                                } }
                            }
                            4 -> {
                                 item { Text(stringResource(R.string.flow_whatsapp_help)) }
                                item { Text(stringResource(R.string.payment_setup_warning)) }
                                item { GuideIllustration(1, AppIcons.Accessibility, R.string.flow_accessibility_step, R.string.flow_accessibility_picture) }
                                item { GuideIllustration(2, AppIcons.Settings, R.string.flow_restricted_step, R.string.flow_restricted_picture) }
                                item { GuideIllustration(3, AppIcons.CheckCircle, R.string.flow_enable_step, R.string.flow_enable_picture) }
                                 item { PermissionSetting(status.callDetection, stringResource(R.string.flow_open_detection)) {
                                     openCallDetectionSettings(activity ?: context)
                                 } }
                                item { TextButton(onClick = { openSetupSettings(activity ?: context, appInfoIntent(context)) }, Modifier.heightIn(min = AppSpacing.touchTarget)) {
                                    Text(stringResource(R.string.open_app_settings))
                                } }
                            }
                            5 -> item { AppCard { IconTile(AppIcons.CheckCircle); Text(stringResource(R.string.flow_done_help)) } }
                         }
                     } }
                }
                }
            }
        }
    }
}

private fun flowTitle(page: Int): Int = when (page) {
    0 -> R.string.flow_language
    1 -> R.string.flow_welcome
    2 -> R.string.flow_permissions
    3 -> R.string.flow_running
    4 -> R.string.flow_whatsapp
    else -> R.string.flow_done
}

@Composable
private fun FlowPoint(icon: ImageVector, text: Int) = AppCard {
    Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium), verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon); Text(stringResource(text), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun LiveSetupStatus(granted: Boolean) {
    Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.small), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (granted) AppIcons.CheckCircle else AppIcons.Info, null, Modifier.size(AppSpacing.iconSmall),
            tint = if (granted) LocalBrandColors.current.success else MaterialTheme.colorScheme.onSurfaceVariant)
         Text(stringResource(if (granted) R.string.polish_allowed else R.string.flow_not_enabled), style = MaterialTheme.typography.labelLarge)
    }
}

/** A granted step remains inspectable, without repeating its Allow action. */
@Composable
internal fun PermissionSetting(granted: Boolean, action: String, onOpen: () -> Unit) {
    if (granted) SettingsToggle(stringResource(R.string.polish_allowed), stringResource(R.string.polish_manage_permission), true) { onOpen() }
    else OutlinedButton(onClick = onOpen, modifier = Modifier.fillMaxWidth().heightIn(min = AppSpacing.touchTarget)) { Text(action) }
}

@Composable
private fun PermissionCard(permission: FlowPermission, granted: Boolean, onRequest: () -> Unit) {
    val title = when (permission) {
        FlowPermission.MICROPHONE -> R.string.permission_microphone
        FlowPermission.NOTIFICATIONS -> R.string.permission_notifications
        FlowPermission.PHONE -> R.string.flow_phone
        FlowPermission.AUDIO -> R.string.flow_audio
        FlowPermission.CONTACTS -> R.string.setup_contacts
        FlowPermission.CALL_LOG -> R.string.flow_call_log
        FlowPermission.BLUETOOTH -> R.string.flow_bluetooth
    }
    val why = when (permission) {
        FlowPermission.MICROPHONE -> R.string.setup_why_microphone
        FlowPermission.NOTIFICATIONS -> R.string.setup_why_notifications
        FlowPermission.PHONE -> R.string.flow_phone_why
        FlowPermission.AUDIO -> R.string.flow_audio_why
        FlowPermission.CONTACTS -> R.string.setup_why_contacts
        FlowPermission.CALL_LOG -> R.string.setup_why_caller
        FlowPermission.BLUETOOTH -> R.string.flow_bluetooth_why
    }
    val icon = when (permission) {
        FlowPermission.MICROPHONE -> AppIcons.Mic
        FlowPermission.NOTIFICATIONS -> AppIcons.Notifications
        FlowPermission.PHONE, FlowPermission.CALL_LOG -> AppIcons.Call
        FlowPermission.AUDIO -> AppIcons.GraphicEq
        FlowPermission.CONTACTS -> AppIcons.Contacts
        FlowPermission.BLUETOOTH -> Icons.Outlined.BluetoothAudio
    }
    val actionLabel = contextActionLabel(permission)
    AppCard {
        SectionTitle(stringResource(title), icon)
        Text(stringResource(why), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (permission.optional) Text(stringResource(R.string.setup_optional), style = MaterialTheme.typography.labelSmall)
        if (granted) LiveSetupStatus(true)
        else OutlinedButton(onClick = onRequest, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)
            .semantics { contentDescription = actionLabel }) { Text(stringResource(R.string.allow)) }
    }
}

// Descriptions come from the same localized resources as each visible card.
@Composable
private fun contextActionLabel(permission: FlowPermission): String = stringResource(R.string.flow_allow_permission,
    stringResource(when (permission) {
        FlowPermission.MICROPHONE -> R.string.permission_microphone
        FlowPermission.NOTIFICATIONS -> R.string.permission_notifications
        FlowPermission.PHONE -> R.string.flow_phone
        FlowPermission.AUDIO -> R.string.flow_audio
        FlowPermission.CONTACTS -> R.string.setup_contacts
        FlowPermission.CALL_LOG -> R.string.flow_call_log
        FlowPermission.BLUETOOTH -> R.string.flow_bluetooth
    }))

@Composable
private fun GuideIllustration(number: Int, icon: ImageVector, instruction: Int, picture: Int) = AppCard {
    Text(stringResource(R.string.flow_guide_step, number), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    Text(stringResource(instruction), style = MaterialTheme.typography.bodyLarge)
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(AppSpacing.medium), horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(picture), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        }
    }
}
