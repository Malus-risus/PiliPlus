package com.example.piliplus.core.designsystem

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PiliTypographyAndScaleTest {
    @Test
    fun everyNonNormalWeightReachesAllFifteenMaterialStyles() {
        val base = Typography()
        for (index in 0..8) {
            if (index == 3) continue
            val actual = styles(piliTypography(index, base))
            assertEquals(15, actual.size)
            actual.zip(styles(base)).forEach { (style, original) ->
                assertEquals(FontWeight((index + 1) * 100), style.fontWeight)
                assertEquals(original.fontSize, style.fontSize)
                assertEquals(original.lineHeight, style.lineHeight)
                assertEquals(original.letterSpacing, style.letterSpacing)
                assertEquals(original.fontFamily, style.fontFamily)
            }
        }
        assertEquals(FontWeight.Medium, base.titleMedium.fontWeight)
        assertEquals(FontWeight.Normal, base.bodyMedium.fontWeight)
    }

    @Test
    fun normalWeightPreservesDefaultTitleAndLabelWeights() {
        val base = Typography()
        assertSame(base, piliTypography(3, base))
        assertEquals(FontWeight.Medium, piliTypography(3).titleMedium.fontWeight)
        assertEquals(FontWeight.Medium, piliTypography(3).labelLarge.fontWeight)
    }

    @Test
    fun defaultTextScaleReplacesSystemScaleAndUiScaleChangesLogicalDensity() {
        val actual = piliThemeDensity(Density(2f, fontScale = 1.8f), defaultTextScale = 1.2f, uiScale = 1.25f)
        assertEquals(2.5f, actual.density, 0f)
        assertEquals(1.2f, actual.fontScale, 0f)
        with(actual) {
            assertEquals(36f, 12.sp.toPx(), 0.001f)
            assertEquals(300f, 100.sp.toPx(), 0.001f)
            assertEquals(400f, 1000.toDp().value, 0.001f)
            assertEquals(20f, 20.dp.toSp().toDp().value, 0.001f)
        }
    }

    @Test
    fun fontScalingStaysLinearForSmallAndLargeText() {
        val actual = piliThemeDensity(Density(1f, fontScale = 2f), defaultTextScale = 1.8f, uiScale = 1f)
        with(actual) {
            assertEquals(21.6f, 12.sp.toDp().value, 0.001f)
            assertEquals(180f, 100.sp.toDp().value, 0.001f)
        }
        val unscaled = piliThemeDensity(Density(2f, fontScale = 2f), 1f, 1f)
        with(unscaled) { assertEquals(28f, 14.sp.toPx(), 0.001f) }
    }

    @Test
    fun finiteUserScalesAreNotArbitrarilyClamped() {
        val actual = piliThemeDensity(Density(2f), defaultTextScale = 3f, uiScale = 3f)
        assertEquals(6f, actual.density, 0f)
        assertEquals(3f, actual.fontScale, 0f)
    }

    private fun styles(typography: Typography): List<TextStyle> = listOf(
        typography.displayLarge, typography.displayMedium, typography.displaySmall,
        typography.headlineLarge, typography.headlineMedium, typography.headlineSmall,
        typography.titleLarge, typography.titleMedium, typography.titleSmall,
        typography.bodyLarge, typography.bodyMedium, typography.bodySmall,
        typography.labelLarge, typography.labelMedium, typography.labelSmall,
    )
}
