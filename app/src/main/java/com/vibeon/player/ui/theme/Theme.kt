package com.vibeon.player.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

// VibeOn is a dark, neon-first experience — a tuned dark scheme (no dynamic color so the brand
// palette stays consistent over varied media backgrounds). A light scheme is provided for users who
// opt into it; the accent recolours the primary family of whichever scheme is active.
private val VibeOnDarkColors = darkColorScheme(
    primary = ElectricIndigo,
    onPrimary = OnDarkHigh,
    primaryContainer = ElectricIndigoBright,
    onPrimaryContainer = DeepViolet,
    secondary = Chartreuse,
    onSecondary = NeutralDarkGray,
    tertiary = Chartreuse,
    onTertiary = NeutralDarkGray,
    background = NeutralDarkGray,
    onBackground = OnDarkHigh,
    surface = DeepViolet,
    onSurface = OnDarkHigh,
    surfaceVariant = DeepVioletHigh,
    onSurfaceVariant = OnDarkMuted,
    surfaceContainer = DeepVioletHigh,
    surfaceContainerHigh = DeepVioletHigher,
    surfaceContainerHighest = DeepVioletHigher,
    error = ErrorRed,
    outline = OnDarkMuted,
)

private val VibeOnLightColors = lightColorScheme(
    primary = ElectricIndigo,
    onPrimary = OnDarkHigh,
    primaryContainer = ElectricIndigoBright,
    onPrimaryContainer = DeepViolet,
    secondary = ChartreuseDim,
    onSecondary = OnDarkHigh,
    tertiary = ChartreuseDim,
    onTertiary = OnDarkHigh,
    background = LightBackground,
    onBackground = OnLightHigh,
    surface = LightSurface,
    onSurface = OnLightHigh,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = OnLightMuted,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    surfaceContainerHighest = LightSurfaceContainerHigh,
    error = ErrorRed,
    outline = OnLightMuted,
)

/** Resolves whether dark colours should be used for the given [mode]. */
@Composable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
}

@Composable
fun VibeOnTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    accent: AccentColor = AccentColor.INDIGO,
    content: @Composable () -> Unit,
) {
    val base = if (themeMode.isDark()) VibeOnDarkColors else VibeOnLightColors
    // Recolour the primary family with the chosen accent; surfaces stay scheme-driven.
    val colorScheme = base.copy(
        primary = accent.seed,
        primaryContainer = accent.bright,
        secondary = accent.bright,
        tertiary = accent.seed,
    )
    MaterialTheme(
        colorScheme = colorScheme,
        typography = VibeOnTypography,
        shapes = VibeOnShapes,
        content = content,
    )
}
