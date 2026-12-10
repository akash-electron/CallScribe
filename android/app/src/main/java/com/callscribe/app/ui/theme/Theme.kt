package com.callscribe.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF0D766F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB5F0E8),
    onPrimaryContainer = Color(0xFF00201D),
    secondary = Color(0xFF4B635F),
    secondaryContainer = Color(0xFFCEE9E3),
    onSecondaryContainer = Color(0xFF08201C),
    background = Color(0xFFF6FBF9),
    onBackground = Color(0xFF161D1B),
    surface = Color(0xFFF6FBF9),
    onSurface = Color(0xFF161D1B),
    surfaceVariant = Color(0xFFDCE5E2),
    onSurfaceVariant = Color(0xFF3F4946),
    outline = Color(0xFF6F7976),
    error = Color(0xFFBA1A1A)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF86D5CA),
    onPrimary = Color(0xFF003733),
    primaryContainer = Color(0xFF005049),
    onPrimaryContainer = Color(0xFFA2F1E5),
    secondary = Color(0xFFB2CCC5),
    secondaryContainer = Color(0xFF334B47),
    onSecondaryContainer = Color(0xFFCEE9E3),
    background = Color(0xFF101413),
    onBackground = Color(0xFFE0E3E0),
    surface = Color(0xFF101413),
    onSurface = Color(0xFFE0E3E0),
    surfaceVariant = Color(0xFF3F4946),
    onSurfaceVariant = Color(0xFFBEC9C5),
    outline = Color(0xFF89938F),
    error = Color(0xFFFFB4AB)
)

@Composable
fun CallScribeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content
    )
}
