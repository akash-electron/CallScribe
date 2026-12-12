package com.callscribe.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Monochrome base surfaces keep splash, intro and app chrome on one surface.
// Warm containers/clay emphasis remain; small clay labels still meet WCAG AA.
internal val LightColors = lightColorScheme(
    primary = Color(0xFF97452F), onPrimary = Color(0xFFFFFAF5),
    primaryContainer = Color(0xFFF3DED3), onPrimaryContainer = Color(0xFF592817),
    inversePrimary = Color(0xFFE69B7D),
    secondary = Color(0xFF5D5147), onSecondary = Color(0xFFFFFAF5),
    secondaryContainer = Color(0xFFEAE2D6), onSecondaryContainer = Color(0xFF3F352C),
    tertiary = Color(0xFF465C4A), onTertiary = Color(0xFFFFFAF5),
    tertiaryContainer = Color(0xFFE0E8DA), onTertiaryContainer = Color(0xFF293D2C),
    background = Color.White, onBackground = Color.Black,
    surface = Color.White, onSurface = Color.Black,
    surfaceVariant = Color(0xFFEAE4D9), onSurfaceVariant = Color(0xFF60594F),
    surfaceTint = Color(0xFFC96442), inverseSurface = Color(0xFF32302C), inverseOnSurface = Color(0xFFF5F0E7),
    surfaceDim = Color(0xFFE3DBCE), surfaceBright = Color(0xFFFFFEFB),
    surfaceContainerLowest = Color(0xFFFFFEFB), surfaceContainerLow = Color(0xFFF5F1EA),
    surfaceContainer = Color(0xFFF0EBE2), surfaceContainerHigh = Color(0xFFEAE4D9),
    surfaceContainerHighest = Color(0xFFE3DBCE),
    outline = Color(0xFF817568), outlineVariant = Color(0xFFD6CDBF),
    error = Color(0xFF9C302C), onError = Color(0xFFFFFAF5),
    errorContainer = Color(0xFFF5DEDA), onErrorContainer = Color(0xFF62201E), scrim = Color.Black,
    primaryFixed = Color(0xFFF3DED3), primaryFixedDim = Color(0xFFE6BBA5),
    onPrimaryFixed = Color(0xFF3F1B10), onPrimaryFixedVariant = Color(0xFF642F1E),
    secondaryFixed = Color(0xFFEAE2D6), secondaryFixedDim = Color(0xFFD2C3AF),
    onSecondaryFixed = Color(0xFF2C251E), onSecondaryFixedVariant = Color(0xFF514337),
    tertiaryFixed = Color(0xFFE0E8DA), tertiaryFixedDim = Color(0xFFBFCEB8),
    onTertiaryFixed = Color(0xFF1D2D1F), onTertiaryFixedVariant = Color(0xFF354A38)
)

internal val DarkColors = darkColorScheme(
    primary = Color(0xFFE69B7D), onPrimary = Color(0xFF351C12),
    primaryContainer = Color(0xFF513328), onPrimaryContainer = Color(0xFFF4CDBB),
    inversePrimary = Color(0xFF97452F),
    secondary = Color(0xFFD5C4AF), onSecondary = Color(0xFF30271F),
    secondaryContainer = Color(0xFF423A31), onSecondaryContainer = Color(0xFFEDE1D1),
    tertiary = Color(0xFFBDCEB6), onTertiary = Color(0xFF233426),
    tertiaryContainer = Color(0xFF344637), onTertiaryContainer = Color(0xFFDFEBD9),
    background = Color.Black, onBackground = Color.White,
    surface = Color.Black, onSurface = Color.White,
    surfaceVariant = Color(0xFF36332E), onSurfaceVariant = Color(0xFFC6BDB0),
    surfaceTint = Color(0xFFE69B7D), inverseSurface = Color(0xFFF1EDE4), inverseOnSurface = Color(0xFF2B2A27),
    surfaceDim = Color(0xFF1F1E1C), surfaceBright = Color(0xFF3B3731),
    surfaceContainerLowest = Color(0xFF191816), surfaceContainerLow = Color(0xFF262624),
    surfaceContainer = Color(0xFF2C2B27), surfaceContainerHigh = Color(0xFF33312C),
    surfaceContainerHighest = Color(0xFF3B3731),
    outline = Color(0xFF9B8F80), outlineVariant = Color(0xFF514A40),
    error = Color(0xFFF1ADA2), onError = Color(0xFF4B1D18),
    errorContainer = Color(0xFF51302B), onErrorContainer = Color(0xFFFFDAD3), scrim = Color.Black,
    primaryFixed = LightColors.primaryFixed, primaryFixedDim = LightColors.primaryFixedDim,
    onPrimaryFixed = LightColors.onPrimaryFixed, onPrimaryFixedVariant = LightColors.onPrimaryFixedVariant,
    secondaryFixed = LightColors.secondaryFixed, secondaryFixedDim = LightColors.secondaryFixedDim,
    onSecondaryFixed = LightColors.onSecondaryFixed, onSecondaryFixedVariant = LightColors.onSecondaryFixedVariant,
    tertiaryFixed = LightColors.tertiaryFixed, tertiaryFixedDim = LightColors.tertiaryFixedDim,
    onTertiaryFixed = LightColors.onTertiaryFixed, onTertiaryFixedVariant = LightColors.onTertiaryFixedVariant
)

data class SetupStatusColors(
    val grantedContainer: Color, val onGrantedContainer: Color,
    val neededContainer: Color, val onNeededContainer: Color
)

// Semantic permission colours preserve the onboarding checklist's granted/needed feedback.
internal val LightStatusColors = SetupStatusColors(Color(0xFFE4EBDE), Color(0xFF34543A), Color(0xFFF3E7CC), Color(0xFF634716))
internal val DarkStatusColors = SetupStatusColors(Color(0xFF2A372B), Color(0xFFC0D3B6), Color(0xFF3B3121), Color(0xFFE7C88E))
val LocalSetupStatusColors = staticCompositionLocalOf { LightStatusColors }

data class BrandColors(
    val success: Color, val warning: Color, val recordingDot: Color,
    val recordingStart: Color, val recordingBorder: Color,
    val button: Color, val onButton: Color, val disabledButton: Color, val onDisabledButton: Color,
    val clay: Color
)

internal val DarkBrand = BrandColors(
    Color(0xFFBDCEB6), Color(0xFFE7C88E), Color(0xFFF1ADA2), Color(0xFF322A25), Color(0xFF655044),
    Color(0xFFEAE2D6), Color(0xFF2B2A27), Color(0xFF3B3731), Color(0xFFBDB3A5), Color(0xFFE69B7D)
)
internal val LightBrand = BrandColors(
    Color(0xFF34543A), Color(0xFF634716), Color(0xFF9C302C), Color(0xFFF3E9DF), Color(0xFFD6BFAE),
    Color(0xFF2B2A27), Color(0xFFFAF9F5), Color(0xFFE3DBCE), Color(0xFF60594F), Color(0xFFC96442)
)
val LocalBrandColors = staticCompositionLocalOf { DarkBrand }

@Composable
fun CallScribeTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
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
