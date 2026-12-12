package com.callscribe.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object AppSpacing {
    val none = 0.dp
    val tiny = 4.dp
    val small = 8.dp
    val rowGap = 12.dp
    val rowInset = 16.dp
    val medium = 16.dp
    val page = 16.dp
    val large = 24.dp
    val extraLarge = 32.dp
    val icon = 24.dp
    val iconSmall = 16.dp
    val iconTile = 36.dp
    val logo = 30.dp
    val illustration = 48.dp
    val touchTarget = 48.dp
    val action = 56.dp
    val contentWidth = 720.dp
}

object AppRadii {
    val button = 12.dp
    val small = 8.dp
    val tile = 10.dp
    val medium = 16.dp
    val group = 18.dp
    val recording = 20.dp
    val large = 20.dp
    val pill = 48.dp
}

object AppElevation {
    val flat = 0.dp
    val card = 1.dp
    val raised = 3.dp
}

object AppMotion {
    const val quick = 200
    const val standard = 250
    const val introFirst = 2600
    const val introRepeat = 1200
    const val introStatic = 300
    val emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
}

internal val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(AppRadii.small), small = RoundedCornerShape(AppRadii.small),
    medium = RoundedCornerShape(AppRadii.medium), large = RoundedCornerShape(AppRadii.large),
    extraLarge = RoundedCornerShape(AppRadii.large)
)

// Android's system sans family supplies Roboto and the appropriate Hindi fallback, offline.
private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = FontFamily.SansSerif, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp
)

internal val AppTypography = Typography(
    displayLarge = style(57, 64), displayMedium = style(45, 52), displaySmall = style(36, 44),
    headlineLarge = style(32, 40, FontWeight.SemiBold), headlineMedium = style(28, 36, FontWeight.SemiBold),
    headlineSmall = style(26, 30, FontWeight.Bold).copy(letterSpacing = (-0.5).sp),
    titleLarge = style(22, 28, FontWeight.Bold), titleMedium = style(15, 20, FontWeight.SemiBold),
    titleSmall = style(14, 20, FontWeight.SemiBold),
    bodyLarge = style(16, 24), bodyMedium = style(14, 20), bodySmall = style(12, 17).copy(fontSize = 12.5.sp),
    labelLarge = style(13, 18, FontWeight.SemiBold), labelMedium = style(12, 17, FontWeight.SemiBold),
    labelSmall = style(11, 15, FontWeight.SemiBold)
)
