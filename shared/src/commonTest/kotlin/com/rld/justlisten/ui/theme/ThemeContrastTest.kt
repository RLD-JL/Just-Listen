package com.rld.justlisten.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertTrue

class ThemeContrastTest {

    private fun contrastRatio(foreground: Color, background: Color): Double {
        val l1 = foreground.luminance().toDouble()
        val l2 = background.luminance().toDouble()
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun assertReadablePair(
        paletteName: String,
        pairName: String,
        fg: Color,
        bg: Color,
        minRatio: Double = 4.5,
    ) {
        val ratio = contrastRatio(fg, bg)
        val rounded = (ratio * 100.0).toInt() / 100.0
        assertTrue(
            ratio >= minRatio,
            "$paletteName $pairName contrast ratio $rounded < $minRatio",
        )
    }

    private fun allPalettes(): List<Pair<String, ColorScheme>> = listOf(
        "DarkGreen" to DarkGreenColorPalette,
        "LightGreen" to LightGreenColorPalette,
        "DarkPurple" to DarkPurpleColorPalette,
        "LightPurple" to LightPurpleColorPalette,
        "DarkBlue" to DarkBlueColorPalette,
        "LightBlue" to LightBlueColorPalette,
        "DarkOrange" to DarkOrangeColorPalette,
        "LightOrange" to LightOrangeColorPalette,
        "Dark" to DarkColorPalette,
        "LightDark" to LightDarkColorPalette,
        "DarkPink" to DarkPinkColorPalette,
        "LightPink" to LightPinkColorPalette,
    )

    @Test
    fun allBuiltInPalettesMaintainAccessibleTextContrast() {
        for ((name, scheme) in allPalettes()) {
            assertReadablePair(name, "onSurface/surface", scheme.onSurface, scheme.surface)
            assertReadablePair(name, "onSurface/surfaceContainerHigh", scheme.onSurface, scheme.surfaceContainerHigh)
            assertReadablePair(name, "onSurfaceVariant/surface", scheme.onSurfaceVariant, scheme.surface)
            assertReadablePair(name, "onBackground/background", scheme.onBackground, scheme.background)
            assertReadablePair(name, "onPrimary/primary", scheme.onPrimary, scheme.primary)
            assertReadablePair(name, "onPrimaryContainer/primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer)
            assertReadablePair(name, "onSecondary/secondary", scheme.onSecondary, scheme.secondary)
            assertReadablePair(name, "onSecondaryContainer/secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer)
        }
    }
}
