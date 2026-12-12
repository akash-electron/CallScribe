package com.callscribe.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal const val INTRO_PARTICLE_COUNT = 7
internal val IntroOrigin = Offset(256f, 252f)

internal fun introPhase(progress: Float, start: Float, end: Float): Float =
    ((progress - start) / (end - start)).coerceIn(0f, 1f)

internal fun introSmooth(value: Float): Float = value.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

/** Two and a quarter continuous turns, then one shared centre for the E's morph. */
internal fun introParticleAngle(progress: Float, index: Int): Float =
    (index * 2 * PI / INTRO_PARTICLE_COUNT - PI / 2 + introPhase(progress, 0f, 0.54f) * 2 * PI * 2.25).toFloat()

internal fun introParticlePosition(progress: Float, index: Int): Offset {
    val angle = introParticleAngle(progress, index)
    // Slightly different radii make individual particles trackable, not a rotating dotted ring.
    val radius = (196f + (index % 3 - 1) * 9f) * (1f - introSmooth(introPhase(progress, 0.16f, 0.54f)))
    return IntroOrigin + Offset(cos(angle), sin(angle)) * radius
}

internal data class IntroContainer(val bounds: Rect, val cornerRadius: Float)

/** A circle becomes a rounded rectangle, then exactly the whole viewport (also in landscape). */
internal fun introContainer(screen: Size, badgeRadius: Float, progress: Float): IntroContainer {
    val amount = introSmooth(progress)
    val width = badgeRadius * 2 + (screen.width - badgeRadius * 2) * amount
    val height = badgeRadius * 2 + (screen.height - badgeRadius * 2) * amount
    return IntroContainer(Rect((screen.width - width) / 2, (screen.height - height) / 2,
        (screen.width + width) / 2, (screen.height + height) / 2), badgeRadius * (1f - amount))
}
