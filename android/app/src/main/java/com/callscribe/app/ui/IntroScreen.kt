package com.callscribe.app.ui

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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.callscribe.app.R
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.LocalBrandColors
import com.callscribe.app.ui.theme.LocalMotionEnabled
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// Geometry traced in the original PNG's 512 × 512 coordinate space, not a font glyph.
private open class BrandPaths {
    private fun path(data: String) = PathParser().parsePathString(data).toPath()
    val letter = path("M216,170 L342,170 L308,203 L191,203 L211,213 L211,237 L308,237 Q311,237 308,240 L279,267 L211,267 L211,297 L249,297 L175,330 L175,206 Q175,203 178,200 L209,173 Q212,170 216,170 Z")
    val foot = path("M202,330 L282,295 L342,295 L304,330 Z")
    val orbit = path("M166,244 C126,282 100,322 131,332 C168,347 271,300 338,253 C370,231 390,203 387,181 C385,162 362,155 342,159 C366,159 381,167 383,181 C386,207 357,232 330,250 C262,296 165,339 132,327 C111,318 132,279 166,244 Z")
    val ringStroke = Stroke(6.5f, cap = StrokeCap.Round)
}

private class IntroPaths : BrandPaths() {
    val orbitLine = PathParser().parsePathString("M166,244 C128,282 103,321 132,329 C167,342 268,298 334,251 C366,229 386,204 385,182 C384,164 363,156 342,159").toPath()
    val orbitMeasure = PathMeasure().apply { setPath(orbitLine, false) }
    val letterPoints = PathMeasure().let { measure ->
        measure.setPath(letter, true)
        List(96) { measure.getPosition(measure.length * it / 96f) }
    }
    val roundPoints = List(96) { index ->
        val angle = (-PI / 2 + 2 * PI * index / 96).toFloat()
        IntroOrigin + Offset(cos(angle), sin(angle)) * 26f
    }
    val orbitStroke = Stroke(5f, cap = StrokeCap.Round)
    val glowStroke = Stroke(24f)
    val shineStroke = Stroke(9f)
    val morphs = Array(65) { sample -> Path().apply {
        val amount = sample / 64f
        letterPoints.forEachIndexed { index, point ->
            val round = roundPoints[index]
            val position = round + (point - round) * amount
            if (index == 0) moveTo(position.x, position.y) else lineTo(position.x, position.y)
        }
        close()
    } }
    val orbitSegments = Array(65) { sample -> Path().also {
        orbitMeasure.getSegment(0f, orbitMeasure.length * sample / 64f, it)
    } }
    val orbitHeads = Array(65) { sample ->
        val amount = sample / 64f
        val head = orbitMeasure.getPosition(orbitMeasure.length * amount)
        head + (Offset(382f, 198f) - head) * introSmooth(introPhase(amount, 0.85f, 1f))
    }
    // Positions include all five trail samples. Draw only indexes these primitive arrays.
    val particleX = FloatArray(513 * INTRO_PARTICLE_COUNT * 6)
    val particleY = FloatArray(particleX.size)
    init {
        repeat(513) { sample -> repeat(INTRO_PARTICLE_COUNT) { particle -> repeat(6) { trail ->
            val point = introParticlePosition((sample / 512f - trail * 0.0035f).coerceAtLeast(0f), particle)
            val index = (sample * INTRO_PARTICLE_COUNT + particle) * 6 + trail
            particleX[index] = point.x
            particleY[index] = point.y
        } } }
    }
}

/** The same traced mark in app chrome, including on pre-Android-12 app theme overrides. */
@Composable
internal fun AppBrandMark(modifier: Modifier = Modifier) {
    val paths = remember { BrandPaths() }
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

/** Capped frame progress with an independent deadline; accessibility keeps a 300 ms static mark. */
@Composable
fun IntroScreen(ready: Boolean = true, firstLaunch: Boolean = false, onReveal: (Float) -> Unit = {}, onFinished: () -> Unit) {
    val motion = LocalMotionEnabled.current
    val finish by rememberUpdatedState(onFinished)
    val reveal by rememberUpdatedState(onReveal)
    var progress by remember { mutableFloatStateOf(0f) }
    var exit by remember { mutableFloatStateOf(0f) }
    val paths = remember { runCatching { IntroPaths() }.getOrNull() }
    val completed = remember { booleanArrayOf(false) }
    val drawFailed = remember { mutableFloatStateOf(0f) }
    fun complete() {
        if (completed[0]) return
        completed[0] = true
        try { reveal(1f) } finally { finish() }
    }
    LaunchedEffect(motion, ready, firstLaunch, drawFailed.floatValue) {
        if (!ready) return@LaunchedEffect
        if (paths == null || drawFailed.floatValue != 0f) { complete(); return@LaunchedEffect }
        playIntro(firstLaunch, motion, nextFrame = { withFrameNanos { it } }, render = { value, handoff ->
                progress = value
                exit = handoff
                reveal(handoff)
            }, finished = ::complete)
    }
    BackHandler(onBack = ::complete)
    val colors = MaterialTheme.colorScheme
    val accent = LocalBrandColors.current.clay
    val ink = colors.onBackground
    val density = LocalDensity.current
    val edgeStroke = remember(density) { with(density) { Stroke(12.dp.toPx()) } }
    val thinStroke = remember(density) { with(density) { Stroke(1.dp.toPx()) } }
    val bubbleGlow = remember(ink, firstLaunch) { Brush.radialGradient(listOf(
        ink.copy(alpha = if (firstLaunch) 0.20f else 0.12f), ink.copy(alpha = 0f)), Offset.Zero, 1f) }
    val shineBrush = remember(ink, accent) { Brush.sweepGradient(listOf(ink.copy(alpha = 0f), ink.copy(alpha = 0f),
        accent.copy(alpha = 0.16f), ink, ink.copy(alpha = 0f)), IntroOrigin) }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - exit; translationY = -12.dp.toPx() * exit }
        .background(colors.background)
        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.intro_skip), onClick = ::complete)) {
        Canvas(Modifier.fillMaxSize()) {
          if (paths != null && drawFailed.floatValue == 0f) try {
            // Read progress in draw: there is no per-frame recomposition or geometry construction.
            val p = if (motion) (progress / if (firstLaunch) 1f else 0.88f).coerceIn(0f, 1f) else 1f
            val unit = minOf(size.minDimension * 0.65f, 280.dp.toPx()) / 512f
            val expansion = introPhase(p, 0.67f, 0.90f)
            val amount = introSmooth(expansion)
            val diameter = 440f * unit
            val width = diameter + (size.width - diameter) * amount
            val height = diameter + (size.height - diameter) * amount
            val topLeft = Offset((size.width - width) / 2, (size.height - height) / 2)
            val bounds = Size(width, height)
            val corner = CornerRadius(220f * unit * (1f - amount))
            val edge = if (motion) sin(expansion * PI).toFloat().coerceAtLeast(0f) else 0f
            drawRoundRect(colors.background, topLeft, bounds, corner)
            if (edge > 0f) {
                drawRoundRect(ink, topLeft, bounds, corner, alpha = edge * 0.035f, style = edgeStroke)
                drawRoundRect(ink, topLeft, bounds, corner, alpha = edge * 0.18f, style = thinStroke)
            }
            withTransform({
                translate(center.x - 256f * unit, center.y - 256f * unit)
                scale(unit, unit, pivot = Offset.Zero)
            }) {
                val morph = introSmooth(introPhase(p, 0.50f, 0.66f))
                val origin = IntroOrigin
                if (p < 0.56f) {
                    val sample = (p * 512).toInt().coerceIn(0, 512)
                    val visible = introSmooth(introPhase(p, 0f, 0.04f)) * (1f - introSmooth(introPhase(p, 0.50f, 0.56f)))
                    repeat(INTRO_PARTICLE_COUNT) { index ->
                        val point = (sample * INTRO_PARTICLE_COUNT + index) * 6
                        val bubble = Offset(paths.particleX[point], paths.particleY[point])
                        val radius = 10f + (index % 3) * 1.5f + 3f * introSmooth(introPhase(p, 0.16f, 0.54f))
                        if (firstLaunch) repeat(5) { trail ->
                            val behind = Offset(paths.particleX[point + trail + 1], paths.particleY[point + trail + 1])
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
                    drawPath(if (morph == 1f) paths.letter else paths.morphs[(morph * 64).toInt()], ink,
                        alpha = introSmooth(introPhase(p, 0.50f, 0.54f)))
                    drawPath(paths.foot, ink, alpha = morph)
                }
                val ring = introSmooth(introPhase(p, 0.69f, 0.83f))
                drawArc(ink, -90f, 360f * ring, false, Offset(65f, 61f), Size(382f, 382f), style = paths.ringStroke)
                val orbitRing = introSmooth(introPhase(p, 0.74f, 0.87f))
                if (orbitRing > 0f) {
                    val sample = (orbitRing * 64).toInt().coerceIn(0, 64)
                    if (orbitRing < 1f) {
                        drawPath(paths.orbitSegments[sample], ink, style = paths.orbitStroke)
                    } else drawPath(paths.orbit, ink)
                    drawCircle(ink, 12f * orbitRing, paths.orbitHeads[sample])
                }
                if (motion && p >= 0.65f && p <= 0.88f) {
                    val shine = introSmooth(introPhase(p, 0.65f, 0.82f))
                    val shineAlpha = introSmooth(introPhase(p, 0.65f, 0.68f)) * (1f - introSmooth(introPhase(p, 0.82f, 0.88f)))
                    rotate(shine * 360f, origin) {
                        drawCircle(shineBrush, 191f, origin, style = paths.glowStroke, alpha = shineAlpha * 0.28f)
                        drawCircle(shineBrush, 191f, origin, style = paths.shineStroke, alpha = shineAlpha)
                    }
                }
            }
          } catch (_: Exception) {
              // Defer composition changes until draw unwinds; also cancel the suspended frame loop.
              drawFailed.floatValue = 1f
          }
        }
        Text(stringResource(R.string.intro_tap), Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(AppSpacing.large),
            style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = 0.7f))
    }
}
