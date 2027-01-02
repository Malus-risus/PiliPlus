package com.example.piliplus.core.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class PiliSurfaceColors(
    val canvasColor: Color,
    val scaffoldBackgroundColor: Color,
    val appBarBackgroundColor: Color,
    val cardColor: Color,
    val dialogBackgroundColor: Color,
    val bottomSheetBackgroundColor: Color,
    val bottomNavigationBarBackgroundColor: Color,
    val navigationBarBackgroundColor: Color,
    val navigationRailBackgroundColor: Color,
    val popupMenuColor: Color,
    val cardSurfaceTintColor: Color,
    val navigationBarSurfaceTintColor: Color,
    val popupMenuSurfaceTintColor: Color,
)

internal fun piliSurfaceColors(
    colors: ColorScheme,
    darkTheme: Boolean,
    pureBlack: Boolean,
): PiliSurfaceColors {
    val black = pureBlack && darkTheme
    val elevated = if (black) colors.surfaceContainerHighest.darken(0.7f) else colors.surface
    return PiliSurfaceColors(
        canvasColor = if (black) Color.Black else colors.surface,
        scaffoldBackgroundColor = if (black) Color.Black else colors.surface,
        appBarBackgroundColor = if (black) Color.Black else colors.surface,
        cardColor = if (black) colors.surfaceContainer.darken(0.75f) else colors.surfaceContainerLow,
        dialogBackgroundColor = elevated,
        bottomSheetBackgroundColor = elevated,
        bottomNavigationBarBackgroundColor = if (black) elevated else colors.surface,
        navigationBarBackgroundColor = if (black) elevated else colors.surfaceContainer,
        navigationRailBackgroundColor = if (black) Color.Black else colors.surface,
        popupMenuColor = if (black) elevated else colors.surfaceContainer,
        cardSurfaceTintColor = if (darkTheme) colors.onSurfaceVariant else Color.Transparent,
        navigationBarSurfaceTintColor = if (darkTheme) colors.surfaceContainerHighest else Color.Transparent,
        popupMenuSurfaceTintColor = if (darkTheme) colors.surfaceContainerHighest else Color.Transparent,
    )
}

val LocalPiliSurfaceColors = staticCompositionLocalOf<PiliSurfaceColors?> { null }

internal fun piliPureBlackColorScheme(
    colors: ColorScheme,
    darkTheme: Boolean,
    pureBlack: Boolean,
): ColorScheme {
    if (!darkTheme || !pureBlack) return colors
    return colors.copy(
        primary = colors.primary.darken(0.1f),
        onPrimary = colors.onPrimary.darken(0.1f),
        primaryContainer = colors.primaryContainer.darken(0.1f),
        onPrimaryContainer = colors.onPrimaryContainer.darken(0.1f),
        inversePrimary = colors.inversePrimary.darken(0.1f),
        secondary = colors.secondary.darken(0.05f),
        onSecondary = colors.onSecondary.darken(0.05f),
        secondaryContainer = colors.secondaryContainer.darken(0.05f),
        onSecondaryContainer = colors.onSecondaryContainer.darken(0.05f),
        error = colors.error.darken(0.05f),
        // Compose Scaffold reads background; Flutter overrides scaffoldBackgroundColor separately.
        background = Color.Black,
        surface = Color.Black,
        onSurface = colors.onSurface.darken(0.15f),
        surfaceTint = colors.surfaceTint.darken(),
        inverseSurface = colors.inverseSurface.darken(),
        inverseOnSurface = colors.inverseOnSurface.darken(),
        surfaceContainer = colors.surfaceContainer.darken(),
        surfaceContainerHigh = colors.surfaceContainerHigh.darken(),
        surfaceContainerHighest = colors.surfaceContainerHighest.darken(0.4f),
    )
}

// Flutter Color.lerp interpolates RGBA channels; Compose lerp interpolates in Oklab.
internal fun Color.darken(amount: Float = 0.5f): Color {
    require(amount in 0f..1f)
    val remaining = 1f - amount
    return Color(
        red = red * remaining,
        green = green * remaining,
        blue = blue * remaining,
        alpha = alpha * remaining + amount,
        colorSpace = colorSpace,
    )
}
