package com.callscribe.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import com.callscribe.app.ui.theme.MotionButton as Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import com.callscribe.app.ui.theme.MotionIconButton as IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import com.callscribe.app.R
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.CallType
import com.callscribe.app.core.normalizedCallerName
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStatus
import com.callscribe.app.ui.theme.AppElevation
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppMotion
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.AppRadii
import com.callscribe.app.ui.theme.LocalBrandColors
import com.callscribe.app.ui.theme.LocalMotionEnabled
import com.callscribe.app.ui.theme.listItemFadeIn
import com.callscribe.app.ui.theme.ListEntrance
import com.callscribe.app.ui.theme.appAnimateContentSize
import com.callscribe.app.ui.theme.tapScale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppBar(title: String = stringResource(R.string.app_name), onBack: (() -> Unit)? = null,
           actions: @Composable RowScope.() -> Unit = {}) {
    val brand = stringResource(R.string.app_name)
    val openDrawer = LocalOpenSettingsDrawer.current
    val trailing: @Composable RowScope.() -> Unit = {
        actions()
        if (openDrawer != null) IconButton(onClick = openDrawer, modifier = Modifier.size(AppSpacing.touchTarget)) {
            val label = stringResource(R.string.drawer_open)
            Box(Modifier.semantics { contentDescription = label }) {
                AppBrandMark(Modifier.size(AppSpacing.logo).clearAndSetSemantics {})
            }
        }
    }
    // At large font sizes the title gets a full-width, naturally measured line below the controls.
    if (LocalDensity.current.fontScale > 1.3f) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.statusBarsPadding().padding(bottom = AppSpacing.small)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = AppSpacing.small), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                    if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.size(AppSpacing.touchTarget)) {
                        Icon(AppIcons.ArrowBack, stringResource(R.string.back))
                    }
                    AppBrandMark(Modifier.size(AppSpacing.logo))
                    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                    trailing()
                }
                Text(title, Modifier.padding(horizontal = AppSpacing.page).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            }
        }
        return
    }
    TopAppBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpacing.rowGap)) {
                AppBrandMark(Modifier.size(AppSpacing.logo))
                Column {
                    if (title != brand) Text(brand, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold), modifier = Modifier.semantics { heading() })
                }
            }
        },
        navigationIcon = {
            if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.size(AppSpacing.touchTarget)) {
                Icon(AppIcons.ArrowBack, stringResource(R.string.back))
            }
        }, actions = { Row(Modifier.padding(end = AppSpacing.small), verticalAlignment = Alignment.CenterVertically, content = trailing) },
        expandedHeight = AppSpacing.action * LocalDensity.current.fontScale.coerceAtLeast(1f),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background,
            actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
    )
}

@Composable
fun AppList(padding: PaddingValues, spacing: androidx.compose.ui.unit.Dp = AppSpacing.medium, content: LazyListScope.() -> Unit) {
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
        ListEntrance { LazyColumn(
            modifier = Modifier.widthIn(max = AppSpacing.contentWidth).fillMaxSize(),
            contentPadding = PaddingValues(horizontal = AppSpacing.page, vertical = AppSpacing.none),
            verticalArrangement = Arrangement.spacedBy(spacing), content = content
        ) }
    }
}

@Composable
fun AppCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    GroupCard(modifier) {
        Column(Modifier.padding(AppSpacing.medium), verticalArrangement = Arrangement.spacedBy(AppSpacing.medium), content = content)
    }
}

@Composable
fun GroupCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth().listItemFadeIn().appAnimateContentSize(), shape = RoundedCornerShape(AppRadii.group), color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(hairlineWidth(), MaterialTheme.colorScheme.outlineVariant), tonalElevation = AppElevation.flat) {
        Column(content = content)
    }
}

@Composable
fun hairlineWidth() = with(LocalDensity.current) { 1f.toDp() }

@Composable
fun GroupDivider() = HorizontalDivider(thickness = hairlineWidth(), color = MaterialTheme.colorScheme.outlineVariant)

@Composable
fun IconTile(icon: ImageVector, modifier: Modifier = Modifier) {
    Surface(modifier.size(AppSpacing.iconTile), color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(AppRadii.tile)) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(AppSpacing.icon), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                  icon: ImageVector? = null, compact: Boolean = false) {
    val colors = LocalBrandColors.current
    Button(onClick, modifier.heightIn(min = if (compact) AppSpacing.touchTarget else AppSpacing.action), enabled = enabled,
        shape = RoundedCornerShape(if (compact) AppSpacing.rowInset else AppRadii.medium),
        colors = ButtonDefaults.buttonColors(containerColor = colors.button, contentColor = colors.onButton,
            disabledContainerColor = colors.disabledButton, disabledContentColor = colors.onDisabledButton)) {
        if (icon != null) { Icon(icon, null, Modifier.size(AppSpacing.iconSmall)); androidx.compose.foundation.layout.Spacer(Modifier.size(AppSpacing.small)) }
        Text(text, style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

/** The visible pill is compact; its independent hit rectangle is always at least 48 dp. */
@Composable
fun ActionPill(text: String, onClick: () -> Unit, outlined: Boolean = false, description: String = text) {
    Box(Modifier.heightIn(min = AppSpacing.touchTarget).widthIn(min = AppSpacing.touchTarget).tapScale()
        .clip(RoundedCornerShape(AppRadii.pill)).clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Surface(shape = CircleShape, color = if (outlined) Color.Transparent else MaterialTheme.colorScheme.primary,
            contentColor = if (outlined) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimary,
            border = if (outlined) BorderStroke(hairlineWidth(), MaterialTheme.colorScheme.outlineVariant) else null) {
            Text(text, Modifier.padding(horizontal = AppSpacing.rowInset, vertical = AppSpacing.small), style = MaterialTheme.typography.labelLarge)
        }
    }
}

enum class AppTab { HOME, CALLS, SETTINGS }

@Composable
fun AppBottomBar(selected: AppTab, onSelect: (AppTab) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.navigationBarsPadding()) {
            GroupDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = AppSpacing.small)) {
                AppTab.entries.forEach { tab ->
                    val label = stringResource(when (tab) { AppTab.HOME -> R.string.home; AppTab.CALLS -> R.string.calls; AppTab.SETTINGS -> R.string.settings })
                    Column(Modifier.weight(1f).heightIn(min = AppSpacing.touchTarget).tapScale().selectable(tab == selected, role = Role.Tab, onClick = { onSelect(tab) })
                        .padding(AppSpacing.tiny), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(AppSpacing.tiny)) {
                        val color = if (tab == selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                        Icon(when (tab) { AppTab.HOME -> AppIcons.Home; AppTab.CALLS -> AppIcons.Calls; AppTab.SETTINGS -> AppIcons.Settings }, null,
                            Modifier.size(AppSpacing.icon), tint = color)
                        Text(label, color = color, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
fun SectionTitle(title: String, icon: ImageVector? = null) {
    Row(horizontalArrangement = Arrangement.spacedBy(AppSpacing.small), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.size(AppSpacing.iconSmall), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title.uppercase(LocalConfiguration.current.locales[0]), style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.8.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.semantics { heading() })
    }
}

@Composable
fun MessageState(icon: ImageVector, message: String, action: String? = null, onAction: () -> Unit = {}, error: Boolean = false) {
    AppCard {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AppSpacing.medium)) {
            Icon(icon, null, Modifier.size(AppSpacing.illustration),
                tint = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            Text(message, style = MaterialTheme.typography.bodyLarge)
            if (action != null) Button(onClick = onAction, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) { Text(action) }
        }
    }
}

@Composable
fun RecordingStatusChip(recording: Recording, waitingForWifi: Boolean = false) {
    val failed = recording.status == RecordingStatus.FAILED
    val complete = recording.status == RecordingStatus.SUMMARIZED
    val brand = LocalBrandColors.current
    val statusColor = when {
        complete -> brand.success
        waitingForWifi -> brand.warning
        failed -> MaterialTheme.colorScheme.error
        recording.status == RecordingStatus.UPLOADING -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val background by animateColorAsState(statusColor.copy(alpha = 0.12f), tween(AppMotion.quick), label = "recording status background")
    val foreground by animateColorAsState(
        statusColor,
        tween(AppMotion.quick), label = "recording status foreground"
    )
    Surface(color = background, contentColor = foreground, shape = CircleShape,
        modifier = Modifier.appAnimateContentSize().semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(if (waitingForWifi && !complete) stringResource(R.string.status_waiting_wifi) else recordingStatusLabel(recording),
            Modifier.padding(horizontal = AppSpacing.small, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
fun recordingStatusLabel(recording: Recording): String = stringResource(when (recording.status) {
    RecordingStatus.RECORDED -> R.string.status_recorded
    RecordingStatus.UPLOADING -> if (recording.noteId != null) R.string.status_sent else R.string.status_sending
    RecordingStatus.SUMMARIZED -> R.string.status_summarised
    RecordingStatus.FAILED -> R.string.status_failed
})

@Composable
fun callAppLabel(app: CallApp): String = stringResource(when (app) {
    CallApp.WHATSAPP -> R.string.app_whatsapp
    CallApp.WHATSAPP_BUSINESS -> R.string.app_whatsapp_business
    CallApp.PHONE -> R.string.app_phone
    CallApp.TELEGRAM -> R.string.app_telegram
    CallApp.MEET -> R.string.app_meet
    CallApp.SIGNAL -> R.string.app_signal
})

fun callAppIcon(app: String?): ImageVector = when (app) {
    CallApp.PHONE.name -> AppIcons.Call
    CallApp.MEET.name -> AppIcons.Video
    "MANUAL", null -> AppIcons.Mic
    else -> AppIcons.Chat
}

@Composable
fun recordingAppLabel(app: String?): String = CallApp.entries.find { it.name == app }?.let { callAppLabel(it) }
    ?: stringResource(R.string.app_manual)

@Composable
fun callerLabel(value: String): String = when {
    value == "Manual recording" -> stringResource(R.string.manual_recording)
    normalizedCallerName(value) == null -> stringResource(R.string.unknown_caller)
    else -> value
}

@Composable
fun callTypeLabel(type: CallType): String = stringResource(if (type == CallType.PHONE) R.string.type_phone else R.string.type_whatsapp)
