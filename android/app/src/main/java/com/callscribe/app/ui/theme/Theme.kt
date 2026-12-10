package com.callscribe.app.ui.theme

import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// The owner's monochrome mark, with teal as the single brand accent. No dynamic colour.
internal val LightColors = lightColorScheme(
    primary = Color(0xFF08786B), onPrimary = Color.White,
    primaryContainer = Color(0xFFD3F3EE), onPrimaryContainer = Color(0xFF003D37),
    inversePrimary = Color(0xFF86D5CA),
    secondary = Color(0xFF505B59), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE6ECEA), onSecondaryContainer = Color(0xFF242C2A),
    tertiary = Color(0xFF42645F), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD3F3EE), onTertiaryContainer = Color(0xFF003D37),
    background = Color(0xFFF6F6F7), onBackground = Color(0xFF18181B),
    surface = Color.White, onSurface = Color(0xFF18181B),
    surfaceVariant = Color(0xFFEAEAEC), onSurfaceVariant = Color(0xFF61616A),
    surfaceTint = Color(0xFF0D766F), inverseSurface = Color(0xFF2E3131), inverseOnSurface = Color(0xFFF0F2F1),
    surfaceDim = Color(0xFFD8DCDB), surfaceBright = Color(0xFFFAFBFB),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFF0F0F2), surfaceContainerHigh = Color(0xFFEAEAEC),
    surfaceContainerHighest = Color(0xFFE2E2E6),
    outline = Color(0xFF74747D), outlineVariant = Color(0xFFDCDCE1),
    error = Color(0xFFBA1A1A), onError = Color.White,
    errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002), scrim = Color.Black,
    primaryFixed = Color(0xFFD3F3EE), primaryFixedDim = Color(0xFF86D5CA),
    onPrimaryFixed = Color(0xFF00201D), onPrimaryFixedVariant = Color(0xFF005049),
    secondaryFixed = Color(0xFFE6ECEA), secondaryFixedDim = Color(0xFFBBC9C5),
    onSecondaryFixed = Color(0xFF161D1B), onSecondaryFixedVariant = Color(0xFF3B4945),
    tertiaryFixed = Color(0xFFD3F3EE), tertiaryFixedDim = Color(0xFF86D5CA),
    onTertiaryFixed = Color(0xFF00201D), onTertiaryFixedVariant = Color(0xFF005049)
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFF2DD4BF), onPrimary = Color(0xFF04201C),
    primaryContainer = Color(0xFF102D29), onPrimaryContainer = Color(0xFF2DD4BF),
    inversePrimary = Color(0xFF0D766F),
    secondary = Color(0xFF9A9AA2), onSecondary = Color(0xFF151517),
    secondaryContainer = Color(0xFF1F1F23), onSecondaryContainer = Color(0xFFF4F4F5),
    tertiary = Color(0xFFA1CFC6), onTertiary = Color(0xFF093B34),
    tertiaryContainer = Color(0xFF004F48), onTertiaryContainer = Color(0xFFB7F1E7),
    background = Color(0xFF0B0B0C), onBackground = Color(0xFFF4F4F5),
    surface = Color(0xFF151517), onSurface = Color(0xFFF4F4F5),
    surfaceVariant = Color(0xFF1F1F23), onSurfaceVariant = Color(0xFF9A9AA2),
    surfaceTint = Color(0xFF2DD4BF), inverseSurface = Color(0xFFF4F4F5), inverseOnSurface = Color(0xFF18181B),
    surfaceDim = Color(0xFF0B0B0C), surfaceBright = Color(0xFF2A2A2E),
    surfaceContainerLowest = Color(0xFF0B0B0C), surfaceContainerLow = Color(0xFF151517),
    surfaceContainer = Color(0xFF151517), surfaceContainerHigh = Color(0xFF1F1F23),
    surfaceContainerHighest = Color(0xFF2A2A2E),
    outline = Color(0xFF777780), outlineVariant = Color(0xFF232326),
    error = Color(0xFFFCA5A5), onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF351B1E), onErrorContainer = Color(0xFFFCA5A5), scrim = Color.Black,
    primaryFixed = Color(0xFFD3F3EE), primaryFixedDim = Color(0xFF86D5CA),
    onPrimaryFixed = Color(0xFF00201D), onPrimaryFixedVariant = Color(0xFF005049),
    secondaryFixed = Color(0xFFE6ECEA), secondaryFixedDim = Color(0xFFBBC9C5),
    onSecondaryFixed = Color(0xFF161D1B), onSecondaryFixedVariant = Color(0xFF3B4945),
    tertiaryFixed = Color(0xFFD3F3EE), tertiaryFixedDim = Color(0xFF86D5CA),
    onTertiaryFixed = Color(0xFF00201D), onTertiaryFixedVariant = Color(0xFF005049)
)

data class SetupStatusColors(
    val grantedContainer: Color, val onGrantedContainer: Color,
    val neededContainer: Color, val onNeededContainer: Color
)

// Semantic permission colours preserve the onboarding checklist's granted/needed feedback.
internal val LightStatusColors = SetupStatusColors(Color(0xFFDCF5E2), Color(0xFF14532D), Color(0xFFFFEBC2), Color(0xFF663C00))
internal val DarkStatusColors = SetupStatusColors(Color(0xFF112C23), Color(0xFF34D399), Color(0xFF302715), Color(0xFFFBBF24))
val LocalSetupStatusColors = staticCompositionLocalOf { LightStatusColors }

data class BrandColors(
    val success: Color, val warning: Color, val recordingDot: Color,
    val recordingStart: Color, val recordingBorder: Color,
    val button: Color, val onButton: Color, val disabledButton: Color, val onDisabledButton: Color
)

private val DarkBrand = BrandColors(
    Color(0xFF34D399), Color(0xFFFBBF24), Color(0xFFEF4444), Color(0xFF101A19), Color(0xFF1E3A37),
    Color.White, Color.Black, Color(0xFF2A2A2E), Color(0xFF888891)
)
private val LightBrand = BrandColors(
    Color(0xFF087C55), Color(0xFF8A5800), Color(0xFFDC2626), Color(0xFFEAF7F3), Color(0xFFB4DAD2),
    Color(0xFF18181B), Color.White, Color(0xFFE2E2E6), Color(0xFF74747D)
)
val LocalBrandColors = staticCompositionLocalOf { DarkBrand }

@Composable
fun CallScribeTheme(darkTheme: Boolean = true, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalSetupStatusColors provides if (darkTheme) DarkStatusColors else LightStatusColors,
        LocalBrandColors provides if (darkTheme) DarkBrand else LightBrand,
        LocalMinimumInteractiveComponentSize provides AppSpacing.touchTarget
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = AppTypography, shapes = AppShapes, content = content
        )
    }
}
