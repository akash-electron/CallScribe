package com.callscribe.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.callscribe.app.BuildConfig
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppMotion
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.LocalMotionEnabled
import com.callscribe.app.ui.theme.MotionIconButton as IconButton
import com.callscribe.app.ui.theme.MotionTextButton as TextButton
import kotlinx.coroutines.launch

internal val LocalOpenSettingsDrawer = staticCompositionLocalOf<(() -> Unit)?> { null }

/** A modal end drawer; reserve only the middle 200dp of the right edge from system Back. */
@Composable
internal fun SettingsDrawer(settings: AppSettings, enabled: Boolean, onOpen: (SettingsDestination) -> Unit,
                            content: @Composable () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) open = false }
    val density = LocalDensity.current
    val threshold = with(density) { 32.dp.toPx() }
    val edge = with(density) { 24.dp.toPx() }
    val halfGestureHeight = with(density) { 100.dp.toPx() }
    CompositionLocalProvider(LocalOpenSettingsDrawer provides if (enabled) ({ open = true }) else null) {
        Box(Modifier.fillMaxSize().then(if (enabled && !open) Modifier.systemGestureExclusion { coordinates ->
            val middle = coordinates.size.height / 2f
            Rect(coordinates.size.width - edge, middle - halfGestureHeight, coordinates.size.width.toFloat(), middle + halfGestureHeight)
        } else Modifier).pointerInput(enabled, open, threshold, edge) {
            if (enabled && !open) awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.position.x >= size.width - edge) {
                    var distance = 0f
                    val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                        if (overSlop < 0) { distance = overSlop; change.consume() }
                    }
                    if (start != null) {
                        horizontalDrag(start.id) { change -> distance += change.positionChange().x; change.consume() }
                        if (distance < -threshold) open = true
                    }
                }
            }
        }) {
            content()
        }
        if (open && enabled) SettingsDrawerDialog(settings, onDismiss = { open = false }, onOpen = onOpen)
    }
}

@Composable
private fun SettingsDrawerDialog(settings: AppSettings, onDismiss: () -> Unit, onOpen: (SettingsDestination) -> Unit) {
    val scope = rememberCoroutineScope()
    val motion = LocalMotionEnabled.current
    val progress = remember { Animatable(if (motion) 0f else 1f) }
    var closing by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val title = stringResource(R.string.drawer_title)
    val dismissLabel = stringResource(R.string.drawer_close)
    val summaries = rememberSettingsSummaries(settings)
    fun close(after: () -> Unit = {}) {
        if (closing) return
        closing = true
        scope.launch {
            if (motion) progress.animateTo(0f, tween(AppMotion.quick, easing = AppMotion.emphasized))
            onDismiss()
            after()
        }
    }
    LaunchedEffect(Unit) { if (motion) progress.animateTo(1f, tween(AppMotion.standard, easing = AppMotion.emphasized)) }
    Dialog(onDismissRequest = { close() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler { close() }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val sheetWidth = minOf(380.dp, maxWidth - 32.dp)
            val widthPx = with(LocalDensity.current) { sheetWidth.toPx() }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = progress.value }
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f))
                .clickable(onClickLabel = dismissLabel) { close() }.semantics { contentDescription = dismissLabel })
            Surface(Modifier.align(Alignment.CenterEnd).width(sheetWidth).fillMaxHeight()
                .graphicsLayer { translationX = widthPx * (1f - progress.value) + drag }
                .semantics { paneTitle = title; isTraversalGroup = true; dismiss { close(); true } }
                .pointerInput(widthPx) {
                    detectHorizontalDragGestures(onDragEnd = {
                        if (drag > widthPx / 4) close() else drag = 0f
                    }, onDragCancel = { drag = 0f }, onHorizontalDrag = { change, delta ->
                        drag = (drag + delta).coerceAtLeast(0f); change.consume()
                    })
                }, color = MaterialTheme.colorScheme.background, tonalElevation = 0.dp) {
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState())
                    .padding(horizontal = AppSpacing.page).padding(bottom = AppSpacing.large)) {
                    DrawerProfile { close() }
                    GroupDivider()
                    drawerDestinations.forEach { destination ->
                        SettingsRow(stringResource(destination.title), summaries[destination], destination.icon()) {
                            close { onOpen(destination) }
                        }
                    }
                    GroupDivider()
                    DrawerSocialLinks()
                    Text(stringResource(R.string.about_credit), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun DrawerProfile(onClose: () -> Unit) {
    val context = LocalContext.current
    val largeText = LocalDensity.current.fontScale > 1.3f
    Column(Modifier.padding(vertical = AppSpacing.medium), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AppSpacing.rowGap)) {
            AppBrandMark(Modifier.size(64.dp))
            if (largeText) Spacer(Modifier.weight(1f))
            else Text("Electron", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            IconButton(onClick = onClose, modifier = Modifier.size(AppSpacing.touchTarget)) {
                Icon(AppIcons.Close, stringResource(R.string.drawer_close))
            }
        }
        if (largeText) Text("Electron", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        PrimaryButton(stringResource(R.string.drawer_follow), { openAboutLink(context, AboutLink.GITHUB) }, compact = true,
            icon = ImageVector.vectorResource(R.drawable.ic_github))
        DrawerSocialLinks(includeFollow = false)
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.drawer_maker), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.drawer_about_me), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.app_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DrawerSocialLinks(includeFollow: Boolean = true) {
    val context = LocalContext.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
        if (includeFollow) IconButton(onClick = { openAboutLink(context, AboutLink.GITHUB) }) {
            Icon(ImageVector.vectorResource(R.drawable.ic_github), stringResource(R.string.about_follow))
        }
        TextButton(onClick = { openAboutLink(context, AboutLink.RELEASES) }, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) {
            Icon(AppIcons.Star, null, Modifier.size(AppSpacing.iconSmall))
            Spacer(Modifier.width(AppSpacing.tiny))
            Text(stringResource(R.string.drawer_star))
        }
        if (includeFollow) IconButton(onClick = { openAboutLink(context, AboutLink.INSTAGRAM) }) {
            Icon(ImageVector.vectorResource(R.drawable.ic_instagram), stringResource(R.string.about_instagram))
        } else TextButton(onClick = { openAboutLink(context, AboutLink.INSTAGRAM) }, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) {
            Icon(ImageVector.vectorResource(R.drawable.ic_instagram), null, Modifier.size(AppSpacing.iconSmall))
            Spacer(Modifier.width(AppSpacing.tiny))
            Text("@dev_electron")
        }
    }
}
