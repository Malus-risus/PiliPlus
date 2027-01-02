package com.example.piliplus.core.designsystem

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PiliPlusThemeFontTest {
    @Test
    fun withFontFamilyAppliesToAllFifteenStylesAndPreservesOtherProperties() {
        val base = Typography()
        val family = FontFamily.Serif
        val actual = base.withFontFamily(family)
        val actualStyles = styles(actual)
        assertEquals(15, actualStyles.size)
        actualStyles.zip(styles(base)).forEach { (style, original) ->
            assertEquals(family, style.fontFamily)
            assertEquals(original.copy(fontFamily = family), style)
        }
    }

    @Test
    fun withFontFamilyNullPreservesTypographyAndAllFifteenStyles() {
        val base = Typography()
        val actual = base.withFontFamily(null)
        assertSame(base, actual)
        assertEquals(15, styles(actual).size)
        styles(actual).zip(styles(base)).forEach { (style, original) ->
            assertEquals(original.fontFamily, style.fontFamily)
            assertEquals(original, style)
        }
    }

    @Test
    fun withFontFamilyComposesWithFontWeightIndexForAllFifteenStyles() {
        val base = Typography()
        val family = FontFamily.Monospace
        for (index in 0..8) {
            val weighted = piliTypography(index, base)
            assertSame(weighted, weighted.withFontFamily(null))
            val actual = weighted.withFontFamily(family)
            styles(actual).zip(styles(base)).forEach { (style, original) ->
                val expectedWeight = if (index == 3) {
                    original.fontWeight
                } else {
                    FontWeight((index + 1) * 100)
                }
                assertEquals(family, style.fontFamily)
                assertEquals(expectedWeight, style.fontWeight)
                assertEquals(original.copy(fontWeight = expectedWeight, fontFamily = family), style)
            }
        }
    }

    private fun styles(typography: Typography): List<TextStyle> = listOf(
        typography.displayLarge, typography.displayMedium, typography.displaySmall,
        typography.headlineLarge, typography.headlineMedium, typography.headlineSmall,
        typography.titleLarge, typography.titleMedium, typography.titleSmall,
        typography.bodyLarge, typography.bodyMedium, typography.bodySmall,
        typography.labelLarge, typography.labelMedium, typography.labelSmall,
    )
}
