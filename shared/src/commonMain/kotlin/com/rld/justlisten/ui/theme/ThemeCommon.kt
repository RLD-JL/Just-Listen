package com.rld.justlisten.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance

val DarkGreenColorPalette = darkColorScheme(
    primary = greenPrimary,
    primaryContainer = greenPrimaryVariant,
    secondary = greenSecondaryPrimary,
    secondaryContainer = greenSecondaryPrimaryVariant,
    background = Color.Black,
    surface = Color(0xFF1C211E),
    surfaceVariant = Color(0xFF26302B),
    surfaceContainerHigh = Color(0xFF222A25),
    outline = Color(0xFF52615A),
    error = Color.Red,
    onPrimary = Color.Black,
    onPrimaryContainer = Color.Black,
    onSecondary = Color.Black,
    onSecondaryContainer = Color.Black,
    onBackground = Color.White,
    onSurface = Color(0xFFE6F2EC),
    onSurfaceVariant = Color(0xFFBDCAC2),
    onError = Color.White
)

val DarkPurpleColorPalette = darkColorScheme(
    primary = purple,
    primaryContainer = purpleLight,
    secondary = secondaryPurple,
    secondaryContainer = secondaryPurpleLight,
    background = Color.Black,
    surface = Color(0xFF1E1E24),
    surfaceVariant = Color(0xFF2A2934),
    surfaceContainerHigh = Color(0xFF24232C),
    outline = Color(0xFF5A576A),
    onPrimary = Color.White,
    onPrimaryContainer = Color.White,
    onSecondary = Color.Black,
    onSecondaryContainer = Color.Black,
    onBackground = Color.White,
    onSurface = Color(0xFFECEBF4),
    onSurfaceVariant = Color(0xFFC6C4D4),
    error = Color.Red,
    onError = Color.White
)

val LightPurpleColorPalette = lightColorScheme(
    primary = purple,
    primaryContainer = purpleDark,
    secondary = secondaryPurple,
    secondaryContainer = secondaryPurpleDark,
    background = Color.White,
    surface = Color(0xFFF4F3F8),
    surfaceVariant = Color(0xFFE7E4F0),
    surfaceContainerHigh = Color(0xFFECE9F4),
    outline = Color(0xFF7A7688),
    onPrimary = Color.White,
    onPrimaryContainer = Color.White,
    onSecondary = Color.Black,
    onSecondaryContainer = Color.White,
    onBackground = Color.Black,
    onSurface = Color.Black,
    onSurfaceVariant = Color(0xFF474454),
    error = Color.Red,
    onError = Color.White
)

val DarkBlueColorPalette = darkColorScheme(
    primary = blueCustom,
    primaryContainer = blueCustomLight,
    secondary = secondaryBlue,
    secondaryContainer = secondaryBlueLight,
    background = Color.Black,
    surface = Color(0xFF1B1F27),
    surfaceVariant = Color(0xFF252B37),
    surfaceContainerHigh = Color(0xFF202530),
    outline = Color(0xFF525D70),
    onPrimary = Color.White,
    onPrimaryContainer = Color.Black,
    onSecondary = Color.Black,
    onSecondaryContainer = Color.Black,
    onBackground = Color.White,
    onSurface = Color(0xFFE6ECF5),
    onSurfaceVariant = Color(0xFFC0CADB),
    error = Color.Red,
    onError = Color.White
)

val DarkOrangeColorPalette = darkColorScheme(
    primary = orange200,
    primaryContainer = orangeLight,
    secondary = secondaryOrange,
    secondaryContainer = secondaryOrangeLight,
    background = Color.Black,
    surface = Color(0xFF1F1C1B),
    surfaceVariant = Color(0xFF2E2826),
    surfaceContainerHigh = Color(0xFF272220),
    outline = Color(0xFF635854),
    onPrimary = Color.Black,
    onPrimaryContainer = Color.Black,
    onSecondary = Color.Black,
    onSecondaryContainer = Color.Black,
    onBackground = Color.White,
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFD4C8C4),
    error = Color.Red,
    onError = Color.White
)

val LightOrangeColorPalette = lightColorScheme(
    primary = orange200,
    primaryContainer = orangeDark,
    secondary = secondaryOrange,
    secondaryContainer = secondaryOrangeDark,
    background = Color.White,
    surface = Color(0xFFF7F4F3),
    surfaceVariant = Color(0xFFEDE6E4),
    surfaceContainerHigh = Color(0xFFF1ECEA),
    outline = Color(0xFF837571),
    onPrimary = Color.Black,
    onPrimaryContainer = Color.White,
    onSecondary = Color.Black,
    onSecondaryContainer = Color.Black,
    onBackground = Color.Black,
    onSurface = Color.Black,
    onSurfaceVariant = Color(0xFF4E4441),
    onError = Color.White,
    error = Color.Red
)

val LightGreenColorPalette = lightColorScheme(
    primary = green500,
    primaryContainer = green700,
    secondary = teal200,
    secondaryContainer = Color(0xFFD7EFE0),
    background = Color.White,
    surface = Color(0xFFF3F7F4),
    surfaceVariant = Color(0xFFE3ECE6),
    surfaceContainerHigh = Color(0xFFE9F1EC),
    outline = Color(0xFF6E7D73),
    onPrimary = Color.Black,
    onPrimaryContainer = Color.Black,
    onSecondary = Color.Black,
    onSecondaryContainer = Color.Black,
    onBackground = Color.Black,
    onSurface = Color.Black,
    onSurfaceVariant = Color(0xFF3E4B42),
    onError = Color.White,
    error = Color.Red
)

val DarkColorPalette = darkColorScheme(
    primary = primaryDark000,
    primaryContainer = primaryDarkVariant,
    secondary = secondaryDark,
    secondaryContainer = secondaryDarkVariant,
    background = Color.Black,
    surface = Color(0xFF1C1C1E),
    surfaceVariant = Color(0xFF2A2A2E),
    surfaceContainerHigh = Color(0xFF242428),
    outline = Color(0xFF5E5E66),
    error = Color.Red,
    onPrimary = Color.Black,
    onPrimaryContainer = Color.Black,
    onSecondary = Color.Black,
    onSecondaryContainer = Color.Black,
    onBackground = Color.White,
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFC8C8D0),
    onError = Color.White
)

val LightDarkColorPalette = lightColorScheme(
    primary = primaryLightDark000,
    primaryContainer = primaryLightDarkVariant,
    secondary = secondaryLightDark,
    secondaryContainer = secondaryLightDarkVariant,
    background = Color(0xFFF5F5F7),
    surface = Color.White,
    surfaceVariant = Color(0xFFE8E8EE),
    surfaceContainerHigh = Color(0xFFEEEEF3),
    outline = Color(0xFF787880),
    error = Color.Red,
    onPrimary = Color.White,
    onPrimaryContainer = Color.White,
    onSecondary = Color.White,
    onSecondaryContainer = Color.White,
    onBackground = Color(0xFF111111),
    onSurface = Color(0xFF111111),
    onSurfaceVariant = Color(0xFF42424A),
    onError = Color.White
)

val LightBlueColorPalette = lightColorScheme(
    primary = blueCustom,
    primaryContainer = blueCustomDark,
    secondary = secondaryBlue,
    secondaryContainer = secondaryBlueDark,
    background = Color.White,
    surface = Color(0xFFF3F5FA),
    surfaceVariant = Color(0xFFE3E8F3),
    surfaceContainerHigh = Color(0xFFEAEFF7),
    outline = Color(0xFF707A8E),
    onPrimary = Color.White,
    onPrimaryContainer = Color.White,
    onSecondary = Color.Black,
    onSecondaryContainer = Color.White,
    onBackground = Color.Black,
    onSurface = Color.Black,
    onSurfaceVariant = Color(0xFF404A5E),
    error = Color.Red,
    onError = Color.White
)

val DarkPinkColorPalette = darkColorScheme(
    primary = pink,
    primaryContainer = pinkLight,
    secondary = secondaryPink,
    secondaryContainer = secondaryPinkLight,
    background = Color.Black,
    surface = Color(0xFF201B1D),
    surfaceVariant = Color(0xFF2F262A),
    surfaceContainerHigh = Color(0xFF282124),
    outline = Color(0xFF66565C),
    onPrimary = Color.Black,
    onPrimaryContainer = Color.Black,
    onSecondary = Color.Black,
    onSecondaryContainer = Color.Black,
    onBackground = Color.White,
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFD6C5CC),
    error = Color.Red,
    onError = Color.White
)

val LightPinkColorPalette = lightColorScheme(
    primary = pink,
    primaryContainer = pinkDark,
    secondary = secondaryPink,
    secondaryContainer = secondaryPinkDark,
    background = Color.White,
    surface = Color(0xFFFAF3F5),
    surfaceVariant = Color(0xFFF2E3E8),
    surfaceContainerHigh = Color(0xFFF5E9ED),
    outline = Color(0xFF887279),
    onPrimary = Color.Black,
    onPrimaryContainer = Color.Black,
    onSecondary = Color.Black,
    onSecondaryContainer = Color.Black,
    onBackground = Color.Black,
    onSurface = Color.Black,
    onSurfaceVariant = Color(0xFF524046),
    onError = Color.White,
    error = Color.Red
)

enum class ColorPallet {
    Purple, Green, Orange, Blue, Dark, Pink, Expressive, Custom
}

fun parseHexColor(hex: String?, fallback: Color): Color {
    if (hex.isNullOrBlank()) return fallback
    val cleaned = hex.trim().replace("#", "")
    return try {
        val longVal = cleaned.toLong(16)
        if (cleaned.length == 6) {
            Color(longVal or 0xFF000000)
        } else {
            Color(longVal)
        }
    } catch (_: Exception) {
        fallback
    }
}

fun createCustomColorScheme(
    darkTheme: Boolean,
    customColors: CustomThemeColors
): ColorScheme {
    val defaultPrimary = if (darkTheme) primaryDark000 else primaryLightDark000
    val defaultSecondary = if (darkTheme) secondaryDark else secondaryLightDark
    val defaultBackground = if (darkTheme) Color.Black else Color.White
    val defaultSurface = if (darkTheme) Color(0xFF1C1C1E) else Color(0xFFF4F4F7)

    val primary = parseHexColor(customColors.primary, defaultPrimary)
    val secondary = parseHexColor(customColors.secondary, defaultSecondary)
    val background = parseHexColor(customColors.background, defaultBackground)
    val surface = parseHexColor(customColors.surface, defaultSurface)

    val primaryLuminance = primary.luminance()
    val secondaryLuminance = secondary.luminance()
    val backgroundLuminance = background.luminance()
    val surfaceLuminance = surface.luminance()

    val primaryContainer = if (darkTheme) {
        lerp(primary, Color.White, 0.2f)
    } else {
        lerp(primary, Color.Black, 0.2f)
    }
    val secondaryContainer = if (darkTheme) {
        lerp(secondary, Color.White, 0.2f)
    } else {
        lerp(secondary, Color.Black, 0.2f)
    }
    val surfaceVariant = if (darkTheme) {
        lerp(surface, Color.White, 0.12f)
    } else {
        lerp(surface, Color.Black, 0.08f)
    }
    val surfaceContainerLow = if (darkTheme) {
        lerp(surface, Color.White, 0.05f)
    } else {
        lerp(surface, Color.Black, 0.03f)
    }
    val surfaceContainer = if (darkTheme) {
        lerp(surface, Color.White, 0.09f)
    } else {
        lerp(surface, Color.Black, 0.05f)
    }
    val surfaceContainerHigh = if (darkTheme) {
        lerp(surface, Color.White, 0.14f)
    } else {
        lerp(surface, Color.Black, 0.08f)
    }
    val surfaceContainerHighest = if (darkTheme) {
        lerp(surface, Color.White, 0.2f)
    } else {
        lerp(surface, Color.Black, 0.12f)
    }

    val onPrimary = if (primaryLuminance > 0.5f) Color.Black else Color.White
    val onPrimaryContainer = if (darkTheme) {
        Color.White
    } else if (primaryContainer.luminance() > 0.5f) {
        Color.Black
    } else {
        Color.White
    }
    val onSecondary = if (secondaryLuminance > 0.5f) Color.Black else Color.White
    val onSecondaryContainer = if (secondaryContainer.luminance() > 0.5f) Color.Black else Color.White
    val onBackground = if (backgroundLuminance > 0.5f) Color.Black else Color.White
    val onSurface = if (surfaceLuminance > 0.5f) Color.Black else Color.White
    val onSurfaceVariant = if (surfaceVariant.luminance() > 0.5f) {
        Color(0xFF42424A)
    } else {
        Color(0xFFC8C8D0)
    }
    val outline = if (darkTheme) {
        Color.White.copy(alpha = 0.28f)
    } else {
        Color.Black.copy(alpha = 0.24f)
    }

    return if (darkTheme) {
        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            background = background,
            onBackground = onBackground,
            surface = surface,
            onSurface = onSurface,
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = onSurfaceVariant,
            surfaceContainerLow = surfaceContainerLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceContainerHigh,
            surfaceContainerHighest = surfaceContainerHighest,
            outline = outline,
            error = Color.Red,
            onError = Color.White,
        )
    } else {
        lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            background = background,
            onBackground = onBackground,
            surface = surface,
            onSurface = onSurface,
            surfaceVariant = surfaceVariant,
            onSurfaceVariant = onSurfaceVariant,
            surfaceContainerLow = surfaceContainerLow,
            surfaceContainer = surfaceContainer,
            surfaceContainerHigh = surfaceContainerHigh,
            surfaceContainerHighest = surfaceContainerHighest,
            outline = outline,
            error = Color.Red,
            onError = Color.White,
        )
    }
}

fun getColorPallet(pallet: String): ColorPallet {
    return when (pallet) {
        "Dark" -> ColorPallet.Dark
        "Green" -> ColorPallet.Green
        "Purple" -> ColorPallet.Purple
        "Blue" -> ColorPallet.Blue
        "Orange" -> ColorPallet.Orange
        "Pink" -> ColorPallet.Pink
        "Custom" -> ColorPallet.Custom
        "Expressive" -> ColorPallet.Expressive
        else -> ColorPallet.Dark
    }
}
