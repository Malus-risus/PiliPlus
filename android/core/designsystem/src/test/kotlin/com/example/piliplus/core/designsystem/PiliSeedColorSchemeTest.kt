package com.example.piliplus.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class PiliSeedColorSchemeTest {
    private val blueSeed = Color(0xFF0000FF)

    // Independent ARGB fixtures from flex_seed_scheme 5.0.1 test/mcu/scheme_*_test.dart,
    // using #0000FF, contrastLevel 0.0 and useExpressiveOnContainerColors:false.
    @Test
    fun allNineMcuVariantsMatchFlutterDarkGoldens() {
        val expected = listOf(
            Golden(0, 0xFFBEC2FFL, 0xFF3E4278L, 0xFFE0E0FFL, 0xFF131318L),
            Golden(1, 0xFFBEC2FFL, 0xFF0000FFL, 0xFFB3B7FFL, 0xFF12121DL),
            Golden(2, 0xFFFFFFFFL, 0xFFD4D4D4L, 0xFF000000L, 0xFF131313L),
            Golden(3, 0xFFC6C5D6L, 0xFF454654L, 0xFFE2E1F3L, 0xFF131315L),
            Golden(4, 0xFFBEC2FFL, 0xFF0000EFL, 0xFFE0E0FFL, 0xFF12131CL),
            Golden(5, 0xFF87D7ABL, 0xFF005234L, 0xFFA2F4C6L, 0xFF14121AL),
            Golden(6, 0xFFBEC2FFL, 0xFF0000FFL, 0xFFB3B7FFL, 0xFF12121DL),
            Golden(7, 0xFFBEC2FFL, 0xFF383E8FL, 0xFFE0E0FFL, 0xFF131313L),
            Golden(8, 0xFF76D1FFL, 0xFF004D67L, 0xFFC2E8FFL, 0xFF12131CL),
        )
        expected.forEach { checkGolden(it, darkTheme = true) }
    }

    @Test
    fun lightVariantsKeepLegacyContainerForegroundsAndFlutterGoldens() {
        val expected = listOf(
            Golden(0, 0xFF555992L, 0xFFE0E0FFL, 0xFF11144BL, 0xFFFBF8FFL),
            Golden(3, 0xFF5D5D6CL, 0xFFE2E1F3L, 0xFF1A1B27L, 0xFFFCF8FAL),
            Golden(4, 0xFF343DFFL, 0xFFE0E0FFL, 0xFF00006EL, 0xFFFBF8FFL),
            Golden(5, 0xFF146C48L, 0xFFA2F4C6L, 0xFF002112L, 0xFFFDF7FFL),
            Golden(7, 0xFF5056A9L, 0xFFE0E0FFL, 0xFF050865L, 0xFFF9F9F9L),
            Golden(8, 0xFF006688L, 0xFFC2E8FFL, 0xFF001E2BL, 0xFFFBF8FFL),
        )
        expected.forEach { checkGolden(it, darkTheme = false) }
        assertEquals(Color.Black, piliSeedColorScheme(blueSeed, false, 2).primary)
        assertEquals(Color(0xFFFBF8FF), piliSeedColorScheme(blueSeed, false, 1).surface)
        assertEquals(Color(0xFFFBF8FF), piliSeedColorScheme(blueSeed, false, 6).surface)
    }

    @Test
    fun fidelityAndContentKeepDistinctFlutterTertiaryPalettes() {
        val fidelity = piliSeedColorScheme(blueSeed, darkTheme = true, schemeVariant = 1)
        val content = piliSeedColorScheme(blueSeed, darkTheme = true, schemeVariant = 6)
        assertEquals(Color(0xFFFFA598), fidelity.onTertiaryContainer)
        assertEquals(Color(0xFFF09FFF), content.onTertiaryContainer)
    }

    @Test
    fun defaultIsMaterial3LegacyAndItsSurfaceUsesT99AndT10() {
        assertEquals(10, DefaultPiliSchemeVariant)
        val light = piliSeedColorScheme(blueSeed)
        val dark = piliSeedColorScheme(blueSeed, darkTheme = true)
        assertEquals(Color(0xFFFFFBFF), light.surface)
        assertEquals(Color(0xFF1B1B1F), dark.surface)
        assertEquals(Color(0xFF050865), light.onPrimaryContainer)
        assertEquals(light.surface, light.background)
        assertEquals(light.surface, light.surfaceVariant)
    }

    @Test
    fun everyPersistedVariantProducesOpaqueOrderedSurfaceContainers() {
        for (variant in 0..20) {
            for (dark in listOf(false, true)) {
                val colors = piliSeedColorScheme(resolveCustomColor(0), dark, variant)
                val surfaces = listOf(
                    colors.surfaceContainerLowest,
                    colors.surfaceContainerLow,
                    colors.surfaceContainer,
                    colors.surfaceContainerHigh,
                    colors.surfaceContainerHighest,
                )
                surfaces.forEach { assertEquals(1f, it.alpha, 0f) }
                surfaces.zipWithNext().forEach { (a, b) ->
                    assertTrue(
                        "surface ordering for variant " + variant + ", dark=" + dark,
                        if (dark) a.luminance() < b.luminance() else a.luminance() > b.luminance(),
                    )
                }
                assertEquals(1f, colors.primary.alpha, 0f)
                assertEquals(1f, colors.onSurface.alpha, 0f)
            }
        }
    }

    @Test
    fun mcuVariantsKeepReadableLightAndDarkSeedSchemes() {
        for (seed in listOf(resolveCustomColor(0), resolveCustomColor(1))) {
            for (variant in 0..8) {
                for (dark in listOf(false, true)) {
                    val colors = piliSeedColorScheme(seed, dark, variant)
                    val pairs = listOf(
                        colors.primary to colors.onPrimary,
                        colors.secondary to colors.onSecondary,
                        colors.tertiary to colors.onTertiary,
                        colors.primaryContainer to colors.onPrimaryContainer,
                        colors.secondaryContainer to colors.onSecondaryContainer,
                        colors.tertiaryContainer to colors.onTertiaryContainer,
                        colors.surface to colors.onSurface,
                    )
                    pairs.forEach { (background, foreground) ->
                        assertTrue(
                            "contrast for variant " + variant + ", dark=" + dark,
                            contrast(background, foreground) >= 4.45,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun systemPalettesPreserveSuppliedTonesAndLegacySurfaces() {
        val tones = listOf(
            0xFF000000, 0xFF171717, 0xFF343434, 0xFF4C4C4C, 0xFF666666,
            0xFF7F7F7F, 0xFF999999, 0xFFB3B3B3, 0xFFCCCCCC, 0xFFE5E5E5,
            0xFFF2F2F2, 0xFFFCFCFC, 0xFFFFFFFF,
        ).map(Long::toInt)
        val palettes = List(5) { tones }
        val light = piliPlatformColorScheme(palettes, darkTheme = false)
        val dark = piliPlatformColorScheme(palettes, darkTheme = true)
        assertEquals(Color(tones[4]), light.primary)
        assertEquals(Color(tones[8]), dark.primary)
        assertEquals(Color(tones[11]), light.surface)
        assertEquals(Color(tones[1]), dark.surface)
        assertEquals(Color(tones[3]), light.onPrimaryContainer)
        assertEquals(Color(0xFF93000A), light.onErrorContainer)
    }

    private fun checkGolden(expected: Golden, darkTheme: Boolean) {
        val actual = piliSeedColorScheme(blueSeed, darkTheme, expected.variant)
        assertEquals("primary " + expected.variant, Color(expected.primary), actual.primary)
        assertEquals("container " + expected.variant, Color(expected.container), actual.primaryContainer)
        assertEquals("onContainer " + expected.variant, Color(expected.onContainer), actual.onPrimaryContainer)
        assertEquals("surface " + expected.variant, Color(expected.surface), actual.surface)
    }

    private fun contrast(a: Color, b: Color): Double {
        val first = a.luminance().toDouble()
        val second = b.luminance().toDouble()
        return (max(first, second) + 0.05) / (min(first, second) + 0.05)
    }

    private data class Golden(
        val variant: Int,
        val primary: Long,
        val container: Long,
        val onContainer: Long,
        val surface: Long,
    )
}
