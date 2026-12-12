package com.callscribe.app.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.callscribe.app.R
import com.callscribe.app.ui.theme.AppMotion
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.LocalBrandColors
import com.callscribe.app.ui.theme.LocalMotionEnabled
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

// Geometry traced in the original PNG's 512 × 512 coordinate space, not a font glyph.
private class IntroPaths {
    private fun path(data: String) = PathParser().parsePathString(data).toPath()
    val letter = path("M216,170 L342,170 L308,203 L191,203 L211,213 L211,237 L308,237 Q311,237 308,240 L279,267 L211,267 L211,297 L249,297 L175,330 L175,206 Q175,203 178,200 L209,173 Q212,170 216,170 Z")
    val foot = path("M202,330 L282,295 L342,295 L304,330 Z")
    val orbit = path("M166,244 C126,282 100,322 131,332 C168,347 271,300 338,253 C370,231 390,203 387,181 C385,162 362,155 342,159 C366,159 381,167 383,181 C386,207 357,232 330,250 C262,296 165,339 132,327 C111,318 132,279 166,244 Z")
    val orbitLine = path("M166,244 C128,282 103,321 132,329 C167,342 268,298 334,251 C366,229 386,204 385,182 C384,164 363,156 342,159")
    val orbitMeasure = PathMeasure().apply { setPath(orbitLine, false) }
    val letterPoints = PathMeasure().let { measure ->
        measure.setPath(letter, true)
        List(96) { measure.getPosition(measure.length * it / 96f) }
    }
    val roundPoints = List(96) { index ->
        val angle = (-PI / 2 + 2 * PI * index / 96).toFloat()
        IntroOrigin + Offset(cos(angle), sin(angle)) * 26f
    }
    val ringStroke = Stroke(6.5f, cap = StrokeCap.Round)
    val orbitStroke = Stroke(5f, cap = StrokeCap.Round)
    val glowStroke = Stroke(24f)
    val shineStroke = Stroke(9f)
    val morph = Path()
    val segment = Path()
}

/** The same traced mark in app chrome, including on pre-Android-12 app theme overrides. */
@Composable
internal fun AppBrandMark(modifier: Modifier = Modifier) {
    val paths = remember { IntroPaths() }
    val colors = MaterialTheme.colorScheme
    val description = stringResource(R.string.brand_logo)
    Canvas(modifier.semantics { contentDescription = description }) {
        val unit = size.minDimension / 512f
        withTransform({ scale(unit, unit, Offset.Zero) }) {
            val origin = Offset(256f, 252f)
            // No badge fill: the mark shares the actual surface, including scrolled app bars.
            drawCircle(colors.onBackground, 191f, origin, style = paths.ringStroke)
            drawPath(paths.letter, colors.onBackground)
            drawPath(paths.foot, colors.onBackground)
            drawPath(paths.orbit, colors.onBackground)
            drawCircle(colors.onBackground, 12f, Offset(382f, 198f))
        }
    }
}

/** One bounded clock, starting after the platform splash; accessibility keeps a 300 ms static mark. */
@Composable
fun IntroScreen(ready: Boolean = true, firstLaunch: Boolean = false, onReveal: (Float) -> Unit = {}, onFinished: () -> Unit) {
    val motion = LocalMotionEnabled.current
    val finish by rememberUpdatedState(onFinished)
    val reveal by rememberUpdatedState(onReveal)
    var progress by remember { mutableFloatStateOf(0f) }
    var exit by remember { mutableFloatStateOf(0f) }
    var skipped by remember { mutableStateOf(false) }
    val paths = remember { IntroPaths() }
    val duration = if (firstLaunch) AppMotion.introFirst else AppMotion.introRepeat
    LaunchedEffect(motion, ready, firstLaunch) {
        if (!ready) return@LaunchedEffect
        if (!motion) {
            delay(AppMotion.introStatic.toLong())
        } else {
            // Measure from the first Compose frame, so a slow cold start cannot eat the orbit.
            withFrameNanos { }
            val startedAt = SystemClock.uptimeMillis()
            var skipAt: Long? = null
            do {
                withFrameNanos {
                    val now = SystemClock.uptimeMillis()
                    if (skipped && skipAt == null) skipAt = now
                    if (skipAt == null) progress = ((now - startedAt).toFloat() / duration).coerceIn(0f, 1f)
                    exit = maxOf(introSmooth(introPhase((now - startedAt).toFloat(), duration - AppMotion.standard.toFloat(), duration.toFloat())),
                        skipAt?.let { introSmooth(((now - it).toFloat() / AppMotion.quick).coerceIn(0f, 1f)) } ?: 0f)
                    reveal(exit)
                }
            } while (exit < 1f)
        }
        reveal(1f)
        finish()
    }
    fun skip() { if (motion) skipped = true else finish() }
    BackHandler(onBack = ::skip)
    val colors = MaterialTheme.colorScheme
    val accent = LocalBrandColors.current.clay
    val ink = colors.onBackground
    val bubbleGlow = remember(ink, firstLaunch) { Brush.radialGradient(listOf(
        ink.copy(alpha = if (firstLaunch) 0.20f else 0.12f), ink.copy(alpha = 0f)), Offset.Zero, 1f) }
    val shineBrush = remember(ink, accent) { Brush.sweepGradient(listOf(ink.copy(alpha = 0f), ink.copy(alpha = 0f),
        accent.copy(alpha = 0.16f), ink, ink.copy(alpha = 0f)), IntroOrigin) }
    // The shorter cut completes the same choreography before its 250 ms handoff begins.
    val p = if (motion) (progress / if (firstLaunch) 1f else 0.88f).coerceIn(0f, 1f) else 1f
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - exit; translationY = -12.dp.toPx() * exit }
        .background(colors.background)
        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.intro_skip), onClick = ::skip)) {
        Canvas(Modifier.fillMaxSize()) {
            val unit = minOf(size.minDimension * 0.65f, 280.dp.toPx()) / 512f
            // Same fill as the screen, never a separate disk. A faint travelling edge light
            // makes the circle-to-rectangle expansion readable without a mismatched fill.
            val expansion = introPhase(p, 0.67f, 0.90f)
            val container = introContainer(size, 220f * unit, expansion)
            val edge = if (motion) sin(expansion * PI).toFloat().coerceAtLeast(0f) else 0f
            drawRoundRect(colors.background, container.bounds.topLeft, container.bounds.size,
                CornerRadius(container.cornerRadius))
            if (edge > 0f) {
                drawRoundRect(ink, container.bounds.topLeft, container.bounds.size,
                    CornerRadius(container.cornerRadius), alpha = edge * 0.035f, style = Stroke(12.dp.toPx()))
                drawRoundRect(ink, container.bounds.topLeft, container.bounds.size,
                    CornerRadius(container.cornerRadius), alpha = edge * 0.18f, style = Stroke(1.dp.toPx()))
            }
            // Cached geometry/brushes; no bitmaps, blur filters or per-frame path parsing.
            withTransform({
                translate(center.x - 256f * unit, center.y - 256f * unit)
                scale(unit, unit, pivot = Offset.Zero)
            }) {
                val morph = introSmooth(introPhase(p, 0.50f, 0.66f))
                val origin = IntroOrigin
                if (p < 0.56f) {
                    val visible = introSmooth(introPhase(p, 0f, 0.04f)) * (1f - introSmooth(introPhase(p, 0.50f, 0.56f)))
                    repeat(INTRO_PARTICLE_COUNT) { index ->
                        val bubble = introParticlePosition(p, index)
                        val radius = 10f + (index % 3) * 1.5f + 3f * introSmooth(introPhase(p, 0.16f, 0.54f))
                        if (firstLaunch) repeat(5) { trail ->
                            val behind = introParticlePosition((p - (trail + 1) * 0.0035f).coerceAtLeast(0f), index)
                            drawCircle(ink, radius * (1f - (trail + 1) / 7f), behind,
                                alpha = visible * 0.10f * (1f - trail / 5f))
                        }
                        withTransform({ translate(bubble.x, bubble.y); scale(radius * (if (firstLaunch) 4.5f else 3f), radius * 4f, Offset.Zero) }) {
                            drawCircle(bubbleGlow, 1f, Offset.Zero, alpha = visible)
                        }
                        drawCircle(ink, radius, bubble, alpha = visible)
                    }
                }
                if (p >= 0.50f) {
                    if (morph < 1f) {
                        paths.morph.reset()
                        paths.letterPoints.forEachIndexed { index, point ->
                            val round = paths.roundPoints[index]
                            val position = round + (point - round) * morph
                            if (index == 0) paths.morph.moveTo(position.x, position.y) else paths.morph.lineTo(position.x, position.y)
                        }
                        paths.morph.close()
                    }
                    drawPath(if (morph == 1f) paths.letter else paths.morph, ink, alpha = introSmooth(introPhase(p, 0.50f, 0.54f)))
                    drawPath(paths.foot, ink, alpha = morph)
                }
                val ring = introSmooth(introPhase(p, 0.69f, 0.83f))
                drawArc(ink, -90f, 360f * ring, false, Offset(65f, 61f), Size(382f, 382f), style = paths.ringStroke)
                val orbitRing = introSmooth(introPhase(p, 0.74f, 0.87f))
                if (orbitRing > 0f) {
                    if (orbitRing < 1f) {
                        paths.segment.reset()
                        paths.orbitMeasure.getSegment(0f, paths.orbitMeasure.length * orbitRing, paths.segment)
                        drawPath(paths.segment, ink, style = paths.orbitStroke)
                    } else drawPath(paths.orbit, ink)
                    val drawHead = paths.orbitMeasure.getPosition(paths.orbitMeasure.length * orbitRing)
                    val dot = drawHead + (Offset(382f, 198f) - drawHead) * introSmooth(introPhase(orbitRing, 0.85f, 1f))
                    drawCircle(ink, 12f * orbitRing, dot)
                }
                if (motion && p in 0.65f..0.88f) {
                    val shine = introSmooth(introPhase(p, 0.65f, 0.82f))
                    val shineAlpha = introSmooth(introPhase(p, 0.65f, 0.68f)) * (1f - introSmooth(introPhase(p, 0.82f, 0.88f)))
                    rotate(shine * 360f, origin) {
                        drawCircle(shineBrush, 191f, origin, style = paths.glowStroke, alpha = shineAlpha * 0.28f)
                        drawCircle(shineBrush, 191f, origin, style = paths.shineStroke, alpha = shineAlpha)
                    }
                }
            }
        }
        Text(stringResource(R.string.intro_tap), Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(AppSpacing.large),
            style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = 0.7f))
    }
}
