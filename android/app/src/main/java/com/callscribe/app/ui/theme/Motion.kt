package com.callscribe.app.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay

val LocalMotionEnabled = staticCompositionLocalOf { true }

/** Observe live changes too: accessibility's Remove animations sets these scales to zero. */
@Composable
fun AppMotionPolicy(content: @Composable () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val keys = remember { listOf(Settings.Global.ANIMATOR_DURATION_SCALE, Settings.Global.TRANSITION_ANIMATION_SCALE) }
    fun enabled() = keys.all { Settings.Global.getFloat(resolver, it, 1f) > 0f }
    var motion by remember(resolver) { mutableStateOf(enabled()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { motion = enabled() }
        }
        keys.forEach { resolver.registerContentObserver(Settings.Global.getUriFor(it), false, observer) }
        motion = enabled()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    CompositionLocalProvider(LocalMotionEnabled provides motion, content = content)
}

private class EntranceOrder { var next = 0 }
private val LocalEntranceOrder = staticCompositionLocalOf<EntranceOrder?> { null }

@Composable
fun ListEntrance(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalEntranceOrder provides remember { EntranceOrder() }, content = content)
}

/** Alpha only, so lazy rows keep their layout and remain immediately interactive. */
@Composable
fun Modifier.listItemFadeIn(index: Int = -1): Modifier {
    val enabled = LocalMotionEnabled.current
    val order = LocalEntranceOrder.current
    val position = remember { if (index >= 0) index else order?.let { it.next++ } ?: 0 }
    var shown by rememberSaveable { mutableStateOf(false) }
    val opacity = remember { Animatable(if (enabled && !shown) 0f else 1f) }
    LaunchedEffect(enabled) {
        if (enabled && !shown) {
            delay(position.coerceIn(0, 4) * 20L)
            opacity.animateTo(1f, tween(AppMotion.quick, easing = AppMotion.emphasized))
        }
        else opacity.snapTo(1f)
        shown = true
    }
    return graphicsLayer { alpha = if (enabled) opacity.value else 1f }
}

@Composable
fun Modifier.appAnimateContentSize(): Modifier = if (LocalMotionEnabled.current)
    animateContentSize(tween(AppMotion.standard, easing = AppMotion.emphasized)) else this

/** Shares the native control's interaction source, keeping its ripple and semantics. */
@Composable
fun Modifier.pressScale(source: MutableInteractionSource): Modifier {
    val enabled = LocalMotionEnabled.current
    val pressed by source.collectIsPressedAsState()
    val scale = remember { Animatable(1f) }
    LaunchedEffect(pressed, enabled) {
        if (enabled) scale.animateTo(if (pressed) 0.97f else 1f, tween(AppMotion.quick, easing = AppMotion.emphasized))
        else scale.snapTo(1f)
    }
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

/** For clickable/selectable rows: observes the gesture without consuming any input. */
@Composable
fun Modifier.tapScale(): Modifier {
    val enabled = LocalMotionEnabled.current
    val source = remember { MutableInteractionSource() }
    // Row primitives own their ripple; pointer observation only forwards press state.
    return pressScale(source).pointerInput(enabled) {
        if (enabled) awaitPointerEventScope {
            var press: androidx.compose.foundation.interaction.PressInteraction.Press? = null
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.any { it.pressed } && press == null) {
                        press = androidx.compose.foundation.interaction.PressInteraction.Press(event.changes.first().position)
                        source.tryEmit(press)
                    } else if (event.changes.none { it.pressed }) {
                        press?.let { source.tryEmit(androidx.compose.foundation.interaction.PressInteraction.Release(it)) }
                        press = null
                    }
                }
            } finally {
                press?.let { source.tryEmit(androidx.compose.foundation.interaction.PressInteraction.Cancel(it)) }
            }
        }
    }
}

@Composable
fun Modifier.modalEnter(): Modifier {
    val enabled = LocalMotionEnabled.current
    val appearance = remember { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(enabled) {
        if (enabled) appearance.animateTo(1f, tween(AppMotion.standard, easing = AppMotion.emphasized))
        else appearance.snapTo(1f)
    }
    return graphicsLayer {
        alpha = if (enabled) appearance.value else 1f
        scaleX = if (enabled) 0.94f + 0.06f * appearance.value else 1f
        scaleY = scaleX
    }
}
