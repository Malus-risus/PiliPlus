package com.example.piliplus.core.designsystem

import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
fun PiliPlusTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    customColor: Long = 0,
    pureBlack: Boolean = false,
    textScale: Float = 1f,
    fontWeightIndex: Int = 3,
    schemeVariant: Int = DefaultPiliSchemeVariant,
    uiScale: Float = 1f,
    defaultTextScale: Float = textScale,
    fontFamily: FontFamily? = null,
    content: @Composable () -> Unit,
) {
    val baseColors = rememberPiliBaseColors(darkTheme, dynamicColor, customColor, schemeVariant)
    val colors = remember(baseColors, darkTheme, pureBlack) {
        piliPureBlackColorScheme(baseColors, darkTheme, pureBlack)
    }
    val surfaces = remember(baseColors, darkTheme, pureBlack) {
        piliSurfaceColors(baseColors, darkTheme, pureBlack)
    }
    val biliColors = remember(darkTheme) { piliColors(darkTheme) }
    val typography = remember(fontWeightIndex, fontFamily) {
        piliTypography(fontWeightIndex).withFontFamily(fontFamily)
    }
    val baseDensity = LocalDensity.current
    val density = remember(baseDensity.density, defaultTextScale, uiScale) {
        piliThemeDensity(baseDensity, defaultTextScale, uiScale)
    }
    val baseConfiguration = LocalConfiguration.current
    val configuration = remember(baseConfiguration, baseDensity.density, density) {
        val scale = density.density / baseDensity.density
        Configuration(baseConfiguration).apply {
            fontScale = density.fontScale
            densityDpi = (baseConfiguration.densityDpi * scale).roundToInt()
            screenWidthDp = (baseConfiguration.screenWidthDp / scale).roundToInt()
            screenHeightDp = (baseConfiguration.screenHeightDp / scale).roundToInt()
            smallestScreenWidthDp = (baseConfiguration.smallestScreenWidthDp / scale).roundToInt()
        }
    }
    CompositionLocalProvider(
        LocalDensity provides density,
        LocalConfiguration provides configuration,
        LocalPiliColors provides biliColors,
        LocalPiliSurfaceColors provides surfaces,
    ) {
        MaterialTheme(colorScheme = colors, typography = typography, content = content)
    }
}

@Composable
fun PiliDarkColors(dynamicColor: Boolean, customColor: Long, schemeVariant: Int, pureBlack: Boolean, content: @Composable () -> Unit) {
    val base = rememberPiliBaseColors(true, dynamicColor, customColor, schemeVariant)
    val colors = remember(base, pureBlack) { piliPureBlackColorScheme(base, darkTheme = true, pureBlack = pureBlack) }
    val surfaces = remember(base, pureBlack) { piliSurfaceColors(base, darkTheme = true, pureBlack = pureBlack) }
    CompositionLocalProvider(LocalPiliColors provides remember { piliColors(true) }, LocalPiliSurfaceColors provides surfaces) {
        MaterialTheme(colorScheme = colors, typography = MaterialTheme.typography, content = content)
    }
}

@Composable
private fun rememberPiliBaseColors(darkTheme: Boolean, dynamicColor: Boolean, customColor: Long, schemeVariant: Int): ColorScheme {
    val context = LocalContext.current
    return remember(context, darkTheme, dynamicColor, customColor, schemeVariant) {
        if (dynamicColor && Build.VERSION.SDK_INT >= 31) {
            piliDynamicColorScheme(context, darkTheme)
        } else {
            piliSeedColorScheme(resolveCustomColor(customColor), darkTheme, schemeVariant)
        }
    }
}

object PiliPlusTheme {
    val colors: PiliColors
        @Composable @ReadOnlyComposable get() = LocalPiliColors.current

    val surfaces: PiliSurfaceColors
        @Composable @ReadOnlyComposable get() = LocalPiliSurfaceColors.current
            ?: piliSurfaceColors(MaterialTheme.colorScheme, darkTheme = false, pureBlack = false)
}

internal fun piliTypography(fontWeightIndex: Int, base: Typography = Typography()): Typography {
    val weight = FontWeight((fontWeightIndex.coerceIn(0, 8) + 1) * 100)
    if (weight == FontWeight.Normal) return base
    return base.copy(
        displayLarge = base.displayLarge.copy(fontWeight = weight),
        displayMedium = base.displayMedium.copy(fontWeight = weight),
        displaySmall = base.displaySmall.copy(fontWeight = weight),
        headlineLarge = base.headlineLarge.copy(fontWeight = weight),
        headlineMedium = base.headlineMedium.copy(fontWeight = weight),
        headlineSmall = base.headlineSmall.copy(fontWeight = weight),
        titleLarge = base.titleLarge.copy(fontWeight = weight),
        titleMedium = base.titleMedium.copy(fontWeight = weight),
        titleSmall = base.titleSmall.copy(fontWeight = weight),
        bodyLarge = base.bodyLarge.copy(fontWeight = weight),
        bodyMedium = base.bodyMedium.copy(fontWeight = weight),
        bodySmall = base.bodySmall.copy(fontWeight = weight),
        labelLarge = base.labelLarge.copy(fontWeight = weight),
        labelMedium = base.labelMedium.copy(fontWeight = weight),
        labelSmall = base.labelSmall.copy(fontWeight = weight),
    )
}

internal fun Typography.withFontFamily(fontFamily: FontFamily?): Typography {
    if (fontFamily == null) return this
    return copy(
        displayLarge = displayLarge.copy(fontFamily = fontFamily),
        displayMedium = displayMedium.copy(fontFamily = fontFamily),
        displaySmall = displaySmall.copy(fontFamily = fontFamily),
        headlineLarge = headlineLarge.copy(fontFamily = fontFamily),
        headlineMedium = headlineMedium.copy(fontFamily = fontFamily),
        headlineSmall = headlineSmall.copy(fontFamily = fontFamily),
        titleLarge = titleLarge.copy(fontFamily = fontFamily),
        titleMedium = titleMedium.copy(fontFamily = fontFamily),
        titleSmall = titleSmall.copy(fontFamily = fontFamily),
        bodyLarge = bodyLarge.copy(fontFamily = fontFamily),
        bodyMedium = bodyMedium.copy(fontFamily = fontFamily),
        bodySmall = bodySmall.copy(fontFamily = fontFamily),
        labelLarge = labelLarge.copy(fontFamily = fontFamily),
        labelMedium = labelMedium.copy(fontFamily = fontFamily),
        labelSmall = labelSmall.copy(fontFamily = fontFamily),
    )
}

internal fun piliThemeDensity(
    base: Density,
    defaultTextScale: Float,
    uiScale: Float,
): Density = PiliDensity(
    density = base.density * (uiScale.takeIf { it.isFinite() && it > 0f } ?: 1f),
    fontScale = defaultTextScale.takeIf { it.isFinite() && it >= 0f } ?: 1f,
)

// Flutter installs TextScaler.linear instead of inheriting Android's nonlinear font scaling.
@Immutable
private data class PiliDensity(
    override val density: Float,
    override val fontScale: Float,
) : Density {
    override fun TextUnit.toDp(): Dp {
        check(type == TextUnitType.Sp) { "Only Sp can convert to Dp" }
        return (value * fontScale).dp
    }

    override fun Dp.toSp(): TextUnit = if (fontScale == 0f) 0f.sp else (value / fontScale).sp
}
