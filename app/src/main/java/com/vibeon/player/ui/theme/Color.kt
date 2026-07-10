package com.vibeon.player.ui.theme

import androidx.compose.ui.graphics.Color

// VibeOn neon-cyberpunk palette — deep matte violet, electric indigo, sharp chartreuse.
val ElectricIndigo = Color(0xFF6C5CE7)
val ElectricIndigoBright = Color(0xFF8B7CFF)
val DeepViolet = Color(0xFF1A1326)
val DeepVioletHigh = Color(0xFF241A36)
val DeepVioletHigher = Color(0xFF2E2245)
val Chartreuse = Color(0xFFCBFF3D)
val ChartreuseDim = Color(0xFF9ACC2E)
val NeutralDarkGray = Color(0xFF121016)
val OnDarkHigh = Color(0xFFF3EEFF)
val OnDarkMuted = Color(0xFFB7AFC9)
val ErrorRed = Color(0xFFFF6B7A)

// Light palette — a soft off-white surface family that keeps the violet-tinted neutrals subtle so
// the chosen accent stays the star of the UI.
val LightBackground = Color(0xFFF7F5FB)
val LightSurface = Color(0xFFFFFFFF)
val LightSurfaceVariant = Color(0xFFEAE5F2)
val LightSurfaceContainer = Color(0xFFF1EDF8)
val LightSurfaceContainerHigh = Color(0xFFEAE4F4)
val OnLightHigh = Color(0xFF1B1626)
val OnLightMuted = Color(0xFF5C5470)

/** How the app resolves light vs. dark. */
enum class ThemeMode { LIGHT, DARK, SYSTEM }

/**
 * Selectable accent that recolours the app's primary surfaces. [seed] is the main primary tone,
 * [bright] a lighter container/highlight variant. INDIGO matches the original brand default.
 */
enum class AccentColor(val label: String, val seed: Color, val bright: Color) {
    INDIGO("Indigo", Color(0xFF6C5CE7), Color(0xFF8B7CFF)),
    CYAN("Cyan", Color(0xFF22D3EE), Color(0xFF67E8F9)),
    MAGENTA("Magenta", Color(0xFFFF4D8D), Color(0xFFFF7AAC)),
    AMBER("Amber", Color(0xFFFFB020), Color(0xFFFFC74D)),
    EMERALD("Emerald", Color(0xFF2EE6A8), Color(0xFF5CF0C2)),
    CORAL("Coral", Color(0xFFFF6B5C), Color(0xFFFF9085)),
}
