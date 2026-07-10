package com.vibeon.player.player

/**
 * How the video surface is scaled/positioned inside the player view. Applied to the player's
 * [android.view.TextureView] via a transform matrix in `ImmersivePlayerScreen`.
 *
 * Each mode carries a user-facing [label] and a short [description] shown in the aspect-ratio
 * bottom sheet.
 */
enum class AspectRatioMode(val label: String, val description: String) {
    /** Letterbox / pillarbox: whole frame visible, original aspect preserved, no cropping. */
    FIT_SCREEN("Fit Screen", "Show the whole frame, original aspect (letterbox/pillarbox)."),

    /** Zoom uniformly until the screen is filled; overflow on one axis is cropped. */
    FILL("Fill", "Zoom to fill the screen, cropping the overflow."),

    /** Force a 16:9 frame; the source is stretched/compressed to fit it. */
    RATIO_16_9("16:9", "Force a widescreen 16:9 frame; source is stretched to fit."),

    /** Force a 4:3 frame; the source is stretched/compressed to fit it. */
    RATIO_4_3("4:3", "Force a legacy 4:3 frame; source is stretched to fit."),

    /** Native resolution, centred, no scaling at all (clips if larger than the screen). */
    CENTRE("Centre", "Native resolution, centred, no scaling."),

    /** Intelligently balances screen coverage against distortion. */
    BEST_FIT("Best Fit", "Balance screen coverage against distortion automatically."),
}
