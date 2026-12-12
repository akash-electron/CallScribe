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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.callscribe.app.BuildConfig
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppMotion
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.LocalMotionEnabled
import com.callscribe.app.ui.theme.MotionIconButton as IconButton
import com.callscribe.app.ui.theme.MotionTextButton as TextButton
import androidx.navigation.NavBackStackEntry
import kotlinx.coroutines.launch

internal val LocalOpenSettingsDrawer = staticCompositionLocalOf<(() -> Unit)?> { null }
private const val DRAWER_OPEN = "settingsDrawer.open"
private const val DRAWER_SCROLL = "settingsDrawer.scroll"

internal fun NavBackStackEntry.hasOpenSettingsDrawer(): Boolean = savedStateHandle.get<Boolean>(DRAWER_OPEN) == true

/** A modal end drawer; reserve only the middle 200dp of the right edge from system Back. */
@Composable
internal fun SettingsDrawer(settings: AppSettings, enabled: Boolean, backStackEntry: NavBackStackEntry?, onOpen: (SettingsDestination) -> Unit,
                             content: @Composable () -> Unit) {
    // The originating entry keeps its open drawer while its destination is on top.
    // Reading it synchronously on pop avoids a closed frame and a second slide-in.
    var open by remember(backStackEntry) { mutableStateOf(backStackEntry?.hasOpenSettingsDrawer() == true) }
    var animateOpen by remember(backStackEntry) { mutableStateOf(!open) }
    val scroll = remember(backStackEntry) { ScrollState(backStackEntry?.savedStateHandle?.get<Int>(DRAWER_SCROLL) ?: 0) }
    fun setOpen(value: Boolean) {
        open = value
        backStackEntry?.savedStateHandle?.set(DRAWER_OPEN, value)
    }
    fun openDrawer() { animateOpen = true; setOpen(true) }
    val requestOpen = remember(backStackEntry) { { openDrawer() } }
    LaunchedEffect(enabled) { if (!enabled) setOpen(false) }
    LaunchedEffect(backStackEntry, scroll) {
        snapshotFlow { scroll.value }.collect { backStackEntry?.savedStateHandle?.set(DRAWER_SCROLL, it) }
    }
    val density = LocalDensity.current
    val threshold = with(density) { 32.dp.toPx() }
    val edge = with(density) { 24.dp.toPx() }
    val halfGestureHeight = with(density) { 100.dp.toPx() }
    CompositionLocalProvider(LocalOpenSettingsDrawer provides if (enabled) requestOpen else null) {
        Box(Modifier.fillMaxSize().then(if (enabled && !open) Modifier.systemGestureExclusion { coordinates ->
            val middle = coordinates.size.height / 2f
            Rect(coordinates.size.width - edge, middle - halfGestureHeight, coordinates.size.width.toFloat(), middle + halfGestureHeight)
        } else Modifier).pointerInput(backStackEntry, enabled, open, threshold, edge) {
            if (enabled && !open) awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.position.x >= size.width - edge) {
                    var distance = 0f
                    val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, overSlop ->
                        if (overSlop < 0) { distance = overSlop; change.consume() }
                    }
                    if (start != null) {
                        horizontalDrag(start.id) { change -> distance += change.positionChange().x; change.consume() }
                        if (distance < -threshold) openDrawer()
                    }
                }
            }
        }) {
            content()
        }
        if (open && enabled) key(backStackEntry) {
            SettingsDrawerDialog(settings, scroll, animateOpen, onDismiss = { setOpen(false) }, onOpen = {
                backStackEntry?.savedStateHandle?.set(DRAWER_SCROLL, scroll.value)
                onOpen(it)
            })
        }
    }
}

@Composable
private fun SettingsDrawerDialog(settings: AppSettings, scroll: ScrollState, animateOpen: Boolean,
                                 onDismiss: () -> Unit, onOpen: (SettingsDestination) -> Unit) {
    val scope = rememberCoroutineScope()
    val motion = LocalMotionEnabled.current
    val progress = remember { Animatable(if (motion && animateOpen) 0f else 1f) }
    var closing by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val title = stringResource(R.string.drawer_title)
    val dismissLabel = stringResource(R.string.drawer_close)
    val summaries = rememberSettingsSummaries(settings)
    fun close(after: () -> Unit = onDismiss) {
        if (closing) return
        closing = true
        scope.launch {
            if (motion) progress.animateTo(0f, tween(AppMotion.quick, easing = AppMotion.emphasized))
            after()
        }
    }
    LaunchedEffect(Unit) { if (motion && animateOpen) progress.animateTo(1f, tween(AppMotion.standard, easing = AppMotion.emphasized)) }
    Dialog(onDismissRequest = { close() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // This drawer owns its animation. Android's dialog window animation adds
        // a vertical movement even when our restored progress already equals 1.
        val window = (LocalView.current.parent as DialogWindowProvider).window
        SideEffect { window.setWindowAnimations(0) }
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
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(scroll)
                    .padding(horizontal = AppSpacing.page).padding(bottom = AppSpacing.large)) {
                    DrawerProfile { close() }
                    GroupDivider()
                    drawerDestinations.forEach { destination ->
                        SettingsRow(stringResource(destination.title), summaries[destination], destination.icon(),
                            singleLineTitle = destination == SettingsDestination.NEWS) {
                            close { onOpen(destination) }
                        }
                    }
                    GroupDivider()
                    DrawerFooter()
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
            else BrandText(stringResource(R.string.brand_name), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            IconButton(onClick = onClose, modifier = Modifier.size(AppSpacing.touchTarget)) {
                Icon(AppIcons.Close, stringResource(R.string.drawer_close))
            }
        }
        if (largeText) BrandText(stringResource(R.string.brand_name), Modifier.fillMaxWidth().semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        PrimaryButton(stringResource(R.string.drawer_follow), { openAboutLink(context, AboutLink.GITHUB) }, compact = true,
            icon = ImageVector.vectorResource(R.drawable.ic_github))
        DrawerProfileLinks()
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
        BrandText(stringResource(R.string.drawer_maker), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.drawer_about_me), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.app_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DrawerFooter() {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(top = AppSpacing.medium), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(AppSpacing.rowGap)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            listOf(
                Triple(AboutLink.GITHUB, ImageVector.vectorResource(R.drawable.ic_github), stringResource(R.string.drawer_github)),
                Triple(AboutLink.RELEASES, AppIcons.Star, stringResource(R.string.about_star)),
                Triple(AboutLink.INSTAGRAM, ImageVector.vectorResource(R.drawable.ic_instagram), stringResource(R.string.about_instagram))
            ).forEach { (link, icon, label) ->
                FilledTonalIconButton(onClick = { openAboutLink(context, link) }, modifier = Modifier.size(AppSpacing.touchTarget),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) {
                    Icon(icon, label, Modifier.size(AppSpacing.icon))
                }
            }
        }
        BrandText(stringResource(R.string.drawer_credit), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun DrawerProfileLinks() {
    val context = LocalContext.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
        TextButton(onClick = { openAboutLink(context, AboutLink.RELEASES) }, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) {
            Icon(AppIcons.Star, null, Modifier.size(AppSpacing.iconSmall))
            Spacer(Modifier.width(AppSpacing.tiny))
            Text(stringResource(R.string.drawer_star))
        }
        TextButton(onClick = { openAboutLink(context, AboutLink.INSTAGRAM) }, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) {
            Icon(ImageVector.vectorResource(R.drawable.ic_instagram), null, Modifier.size(AppSpacing.iconSmall))
            Spacer(Modifier.width(AppSpacing.tiny))
            Text("@dev_electron")
        }
    }
}
