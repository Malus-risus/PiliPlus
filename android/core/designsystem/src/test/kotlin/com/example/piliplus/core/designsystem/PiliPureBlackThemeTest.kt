package com.example.piliplus.core.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PiliPureBlackThemeTest {
    private val original = Color(0xFFA0B0C0)

    @Test
    fun colorOverridesMatchFlutterRgbaInterpolation() {
        val colors = sourceColors()
        val actual = piliPureBlackColorScheme(colors, darkTheme = true, pureBlack = true)
        listOf(
            actual.primary, actual.onPrimary, actual.primaryContainer,
            actual.onPrimaryContainer, actual.inversePrimary,
        ).forEach { assertEquals(Color(0xFF909EAD), it) }
        listOf(
            actual.secondary, actual.onSecondary, actual.secondaryContainer,
            actual.onSecondaryContainer, actual.error,
        ).forEach { assertEquals(Color(0xFF98A7B6), it) }
        assertEquals(Color(0xFF8896A3), actual.onSurface)
        listOf(
            actual.surfaceTint, actual.inverseSurface, actual.inverseOnSurface,
            actual.surfaceContainer, actual.surfaceContainerHigh,
        ).forEach { assertEquals(Color(0xFF505860), it) }
        assertEquals(Color(0xFF606A73), actual.surfaceContainerHighest)
        assertEquals(Color.Black, actual.surface)
        assertEquals(Color.Black, actual.background)
        // These roles are deliberately untouched by ThemeUtils.darkenTheme.
        assertEquals(original, actual.surfaceContainerLowest)
        assertEquals(original, actual.surfaceContainerLow)
        assertEquals(original, actual.surfaceDim)
        assertEquals(original, actual.surfaceBright)
        assertEquals(original, actual.surfaceVariant)
        assertEquals(colors.tertiary, actual.tertiary)
        assertEquals(colors.onError, actual.onError)
        assertEquals(colors.errorContainer, actual.errorContainer)
        assertEquals(colors.onErrorContainer, actual.onErrorContainer)
        assertEquals(colors.onSurfaceVariant, actual.onSurfaceVariant)
        assertEquals(colors.outline, actual.outline)
        assertEquals(colors.primaryFixed, actual.primaryFixed)
    }

    @Test
    fun componentBackgroundsUseTheOriginalUndarkenedScheme() {
        val actual = piliSurfaceColors(sourceColors(), darkTheme = true, pureBlack = true)
        assertEquals(Color.Black, actual.canvasColor)
        assertEquals(Color.Black, actual.scaffoldBackgroundColor)
        assertEquals(Color.Black, actual.appBarBackgroundColor)
        assertEquals(Color.Black, actual.navigationRailBackgroundColor)
        assertEquals(Color(0xFF282C30), actual.cardColor)
        listOf(
            actual.dialogBackgroundColor, actual.bottomSheetBackgroundColor,
            actual.bottomNavigationBarBackgroundColor, actual.navigationBarBackgroundColor,
            actual.popupMenuColor,
        ).forEach { assertEquals(Color(0xFF30353A), it) }
        assertEquals(original, actual.cardSurfaceTintColor)
        assertEquals(original, actual.navigationBarSurfaceTintColor)
        assertEquals(original, actual.popupMenuSurfaceTintColor)
    }

    @Test
    fun pureBlackNeverChangesLightThemeOrDisabledDarkTheme() {
        val colors = sourceColors()
        assertSame(colors, piliPureBlackColorScheme(colors, darkTheme = false, pureBlack = true))
        assertSame(colors, piliPureBlackColorScheme(colors, darkTheme = true, pureBlack = false))
        assertEquals(
            piliSurfaceColors(colors, darkTheme = false, pureBlack = false),
            piliSurfaceColors(colors, darkTheme = false, pureBlack = true),
        )
        assertEquals(original, piliSurfaceColors(colors, true, false).dialogBackgroundColor)
    }

    @Test
    fun darkenUsesSrgbChannelsAndLerpsAlphaTowardOpaqueBlack() {
        assertEquals(Color(0xFF404040), Color(0xFF808080).darken())
        assertEquals(Color(0xC0404040), Color(0x80808080).darken())
    }

    private fun sourceColors(): ColorScheme = darkColorScheme(
        primary = original,
        onPrimary = original,
        primaryContainer = original,
        onPrimaryContainer = original,
        inversePrimary = original,
        secondary = original,
        onSecondary = original,
        secondaryContainer = original,
        onSecondaryContainer = original,
        error = original,
        background = original,
        surface = original,
        onSurface = original,
        surfaceVariant = original,
        onSurfaceVariant = original,
        surfaceTint = original,
        inverseSurface = original,
        inverseOnSurface = original,
        surfaceDim = original,
        surfaceBright = original,
        surfaceContainer = original,
        surfaceContainerHigh = original,
        surfaceContainerHighest = original,
        surfaceContainerLow = original,
        surfaceContainerLowest = original,
    )
}
