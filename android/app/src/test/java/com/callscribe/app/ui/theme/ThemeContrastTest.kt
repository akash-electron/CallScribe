package com.callscribe.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {
    private fun aa(label: String, foreground: Color, background: Color) {
        val a = foreground.luminance()
        val b = background.luminance()
        val ratio = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
        assertTrue("$label contrast $ratio must be >= 4.5:1", ratio >= 4.5f)
    }

    private fun checkScheme(name: String, c: ColorScheme, brand: BrandColors, status: SetupStatusColors) {
        val surfaces = listOf(c.background, c.surface, c.surfaceContainerLowest, c.surfaceContainerLow,
            c.surfaceContainer, c.surfaceContainerHigh, c.surfaceContainerHighest, c.surfaceVariant, brand.recordingStart)
        surfaces.forEachIndexed { index, surface ->
            aa("$name body $index", c.onSurface, surface)
            aa("$name supporting text $index", c.onSurfaceVariant, surface)
            aa("$name accent text $index", c.primary, surface)
            aa("$name error text $index", c.error, surface)
        }
        listOf(c.onPrimary to c.primary, c.onPrimaryContainer to c.primaryContainer,
            c.onSecondary to c.secondary, c.onSecondaryContainer to c.secondaryContainer,
            c.onTertiary to c.tertiary, c.onTertiaryContainer to c.tertiaryContainer,
            c.onError to c.error, c.onErrorContainer to c.errorContainer,
            c.inverseOnSurface to c.inverseSurface, brand.onButton to brand.button,
            brand.onDisabledButton to brand.disabledButton,
            status.onGrantedContainer to status.grantedContainer, status.onNeededContainer to status.neededContainer
        ).forEachIndexed { index, (foreground, background) -> aa("$name paired text $index", foreground, background) }
        // Status chips tint their actual card background. Check the composed colour,
        // including labels in success/warning/error states, rather than only raw tokens.
        listOf(c.primary, c.error, c.onSurfaceVariant, brand.success, brand.warning).forEachIndexed { index, color ->
            aa("$name status chip $index", color, color.copy(alpha = 0.12f).compositeOver(c.surfaceContainerLow))
        }
    }

    @Test fun lightTextAndEveryStatusRemainReadable() = checkScheme("Light", LightColors, LightBrand, LightStatusColors)
    @Test fun darkTextAndEveryStatusRemainReadable() = checkScheme("Dark", DarkColors, DarkBrand, DarkStatusColors)
}
