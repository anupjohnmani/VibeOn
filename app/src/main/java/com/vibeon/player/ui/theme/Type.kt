package com.vibeon.player.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * Dedicated style for video names — 25% smaller than the standard `titleMedium` (16sp → 12sp,
 * line height 24sp → 18sp), kept Bold for legibility over busy thumbnails. Used by the Videos tab
 * list/grid and the Browse explorer.
 */
val VideoTitleTextStyle = TextStyle(
    fontWeight = FontWeight.Bold,
    fontSize = 12.sp,
    lineHeight = 18.sp,
    letterSpacing = 0.1.sp,
)

/**
 * Bottom-navigation label style — 10sp with tightened tracking, down from `labelMedium`'s 12sp/0.5sp.
 * Five tabs leave each label about a fifth of the screen, which is narrow enough that the default
 * size wrapped two-word labels onto a second line; that made the item taller than its neighbours
 * inside the bar's fixed height and threw the whole row out of alignment.
 */
val NavBarLabelTextStyle = TextStyle(
    fontWeight = FontWeight.Medium,
    fontSize = 10.sp,
    lineHeight = 13.sp,
    letterSpacing = 0.25.sp,
)

/**
 * M3 Expressive "Emphasized" type scale — heavy weights and tighter tracking on display/title
 * roles so video titles and headings stay legible over busy media backgrounds.
 */
val VibeOnTypography = Typography().run {
    copy(
        displaySmall = displaySmall.copy(
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.5).sp,
        ),
        headlineLarge = headlineLarge.copy(
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-0.25).sp,
        ),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.sp,
        ),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.Bold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
        bodyMedium = TextStyle(
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ),
    )
}

/**
 * Returns a copy of this [Typography] with every standard role's font size and line height scaled
 * by [factor] (e.g. 0.85 for a 15% reduction). Used to shrink a self-contained subtree (the Settings
 * tab) without touching the global type scale.
 */
fun Typography.scaled(factor: Float): Typography {
    fun TextStyle.scale() = copy(
        fontSize = if (fontSize != TextUnit.Unspecified) fontSize * factor else fontSize,
        lineHeight = if (lineHeight != TextUnit.Unspecified) lineHeight * factor else lineHeight,
    )
    return copy(
        displayLarge = displayLarge.scale(),
        displayMedium = displayMedium.scale(),
        displaySmall = displaySmall.scale(),
        headlineLarge = headlineLarge.scale(),
        headlineMedium = headlineMedium.scale(),
        headlineSmall = headlineSmall.scale(),
        titleLarge = titleLarge.scale(),
        titleMedium = titleMedium.scale(),
        titleSmall = titleSmall.scale(),
        bodyLarge = bodyLarge.scale(),
        bodyMedium = bodyMedium.scale(),
        bodySmall = bodySmall.scale(),
        labelLarge = labelLarge.scale(),
        labelMedium = labelMedium.scale(),
        labelSmall = labelSmall.scale(),
    )
}
