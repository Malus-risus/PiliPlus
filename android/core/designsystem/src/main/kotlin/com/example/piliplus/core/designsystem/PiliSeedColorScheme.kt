package com.example.piliplus.core.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.dynamiccolor.DynamicColor
import com.materialkolor.dynamiccolor.MaterialDynamicColors
import com.materialkolor.hct.Hct
import com.materialkolor.palettes.TonalPalette
import com.materialkolor.scheme.DynamicScheme
import com.materialkolor.scheme.SchemeContent
import com.materialkolor.scheme.SchemeExpressive
import com.materialkolor.scheme.SchemeFidelity
import com.materialkolor.scheme.SchemeFruitSalad
import com.materialkolor.scheme.SchemeMonochrome
import com.materialkolor.scheme.SchemeNeutral
import com.materialkolor.scheme.SchemeRainbow
import com.materialkolor.scheme.SchemeTonalSpot
import com.materialkolor.scheme.SchemeVibrant
import com.materialkolor.scheme.Variant
import kotlin.math.max

internal const val DefaultPiliSchemeVariant = 10

// Persisted indices from Flutter 72422c23 theme_color_type.dart, including the two brand colors.
val colorThemeTypes: List<Color> = listOf(
    Color(0xFF5CB67B),
    Color(0xFFFF7299),
    Color(0xFFF44336),
    Color(0xFFFF9800),
    Color(0xFFFFC107),
    Color(0xFFFFEB3B),
    Color(0xFFCDDC39),
    Color(0xFF8BC34A),
    Color(0xFF4CAF50),
    Color(0xFF009688),
    Color(0xFF00BCD4),
    Color(0xFF03A9F4),
    Color(0xFF2196F3),
    Color(0xFF3F51B5),
    Color(0xFF9C27B0),
    Color(0xFF673AB7),
    Color(0xFF607D8B),
    Color(0xFF795548),
    Color(0xFF9E9E9E),
)

fun resolveCustomColor(customColor: Long): Color =
    if (customColor in 0L..18L) colorThemeTypes[customColor.toInt()] else Color(customColor)

/** SeedColorScheme.fromSeeds with the persisted FlexSchemeVariant and expressive containers off. */
fun piliSeedColorScheme(
    seed: Color,
    darkTheme: Boolean = false,
    schemeVariant: Int = DefaultPiliSchemeVariant,
): ColorScheme {
    require(schemeVariant in 0..20) { "Unknown schemeVariant: " + schemeVariant }
    val source = Hct.fromInt(seed.toArgb())
    if (schemeVariant >= 9) {
        return fixedSeedColorScheme(source, piliSchemeTones(schemeVariant, darkTheme))
    }
    val scheme = when (schemeVariant) {
        0 -> SchemeTonalSpot(source, darkTheme, 0.0)
        1 -> SchemeFidelity(source, darkTheme, 0.0)
        2 -> SchemeMonochrome(source, darkTheme, 0.0)
        3 -> SchemeNeutral(source, darkTheme, 0.0)
        4 -> SchemeVibrant(source, darkTheme, 0.0)
        5 -> SchemeExpressive(source, darkTheme, 0.0)
        6 -> SchemeContent(source, darkTheme, 0.0)
        7 -> SchemeRainbow(source, darkTheme, 0.0)
        else -> SchemeFruitSalad(source, darkTheme, 0.0)
    }
    return piliDynamicSchemeColors(scheme, expressiveOnContainers = false)
}

private val materialColors = MaterialDynamicColors(isExtendedFidelity = false)

internal fun piliDynamicSchemeColors(
    scheme: DynamicScheme,
    expressiveOnContainers: Boolean,
    surfaceOverride: Color? = null,
    color: (DynamicColor) -> Color = { Color(it.getArgb(scheme)) },
): ColorScheme {
    fun onContainer(role: DynamicColor, fidelityAware: Boolean = true): Color {
        val fidelity = scheme.variant == Variant.FIDELITY || scheme.variant == Variant.CONTENT
        if (scheme.variant == Variant.MONOCHROME || (fidelityAware && fidelity)) return color(role)
        val tone = if (scheme.isDark) 90.0 else if (expressiveOnContainers) 30.0 else 10.0
        return color(role.withTone(tone))
    }

    val primary = color(materialColors.primary())
    val surface = surfaceOverride ?: color(materialColors.surface())
    val onSurface = color(materialColors.onSurface())
    return ColorScheme(
        primary = primary,
        onPrimary = color(materialColors.onPrimary()),
        primaryContainer = color(materialColors.primaryContainer()),
        onPrimaryContainer = onContainer(materialColors.onPrimaryContainer()),
        inversePrimary = color(materialColors.inversePrimary()),
        secondary = color(materialColors.secondary()),
        onSecondary = color(materialColors.onSecondary()),
        secondaryContainer = color(materialColors.secondaryContainer()),
        onSecondaryContainer = onContainer(materialColors.onSecondaryContainer()),
        tertiary = color(materialColors.tertiary()),
        onTertiary = color(materialColors.onTertiary()),
        tertiaryContainer = color(materialColors.tertiaryContainer()),
        onTertiaryContainer = onContainer(materialColors.onTertiaryContainer()),
        background = surface,
        onBackground = onSurface,
        surface = surface,
        onSurface = onSurface,
        // Flutter leaves the deprecated surfaceVariant unset, so it falls back to surface.
        surfaceVariant = surface,
        onSurfaceVariant = color(materialColors.onSurfaceVariant()),
        surfaceTint = primary,
        inverseSurface = color(materialColors.inverseSurface()),
        inverseOnSurface = color(materialColors.inverseOnSurface()),
        error = color(materialColors.error()),
        onError = color(materialColors.onError()),
        errorContainer = color(materialColors.errorContainer()),
        onErrorContainer = onContainer(materialColors.onErrorContainer(), fidelityAware = false),
        outline = color(materialColors.outline()),
        outlineVariant = color(materialColors.outlineVariant()),
        scrim = color(materialColors.scrim()),
        surfaceBright = color(materialColors.surfaceBright()),
        surfaceDim = color(materialColors.surfaceDim()),
        surfaceContainer = color(materialColors.surfaceContainer()),
        surfaceContainerHigh = color(materialColors.surfaceContainerHigh()),
        surfaceContainerHighest = color(materialColors.surfaceContainerHighest()),
        surfaceContainerLow = color(materialColors.surfaceContainerLow()),
        surfaceContainerLowest = color(materialColors.surfaceContainerLowest()),
        primaryFixed = color(materialColors.primaryFixed()),
        primaryFixedDim = color(materialColors.primaryFixedDim()),
        onPrimaryFixed = color(materialColors.onPrimaryFixed()),
        onPrimaryFixedVariant = color(materialColors.onPrimaryFixedVariant()),
        secondaryFixed = color(materialColors.secondaryFixed()),
        secondaryFixedDim = color(materialColors.secondaryFixedDim()),
        onSecondaryFixed = color(materialColors.onSecondaryFixed()),
        onSecondaryFixedVariant = color(materialColors.onSecondaryFixedVariant()),
        tertiaryFixed = color(materialColors.tertiaryFixed()),
        tertiaryFixedDim = color(materialColors.tertiaryFixedDim()),
        onTertiaryFixed = color(materialColors.onTertiaryFixed()),
        onTertiaryFixedVariant = color(materialColors.onTertiaryFixedVariant()),
    )
}

private fun DynamicColor.withTone(value: Double): DynamicColor = DynamicColor(
    name = name,
    palette = palette,
    tone = { value },
    isBackground = isBackground,
    background = background,
    secondBackground = secondBackground,
    contrastCurve = contrastCurve,
    toneDeltaPair = toneDeltaPair,
    opacity = opacity,
)

private fun fixedSeedColorScheme(source: Hct, tones: PiliSchemeTones): ColorScheme {
    val primary = TonalPalette.fromHueAndChroma(
        source.hue,
        max(tones.primaryMinChroma, tones.primaryChroma ?: source.chroma),
    )
    val secondary = TonalPalette.fromHueAndChroma(
        source.hue,
        max(tones.secondaryMinChroma, tones.secondaryChroma ?: source.chroma),
    )
    val tertiary = TonalPalette.fromHueAndChroma(
        (source.hue + tones.tertiaryHueRotation) % 360.0,
        max(tones.tertiaryMinChroma, tones.tertiaryChroma ?: source.chroma),
    )
    val neutral = TonalPalette.fromHueAndChroma(source.hue, tones.neutralChroma)
    val neutralVariant = TonalPalette.fromHueAndChroma(source.hue, tones.neutralVariantChroma)
    val error = TonalPalette.fromHueAndChroma(25.0, 84.0)
    fun TonalPalette.color(value: Int): Color = Color(tone(value))
    val surface = neutral.color(tones.surface)
    val onSurface = neutral.color(tones.onSurface)
    return ColorScheme(
        primary = primary.color(tones.primary),
        onPrimary = primary.color(tones.onPrimary),
        primaryContainer = primary.color(tones.primaryContainer),
        onPrimaryContainer = primary.color(tones.onPrimaryContainer),
        inversePrimary = primary.color(tones.inversePrimary),
        secondary = secondary.color(tones.secondary),
        onSecondary = secondary.color(tones.onSecondary),
        secondaryContainer = secondary.color(tones.secondaryContainer),
        onSecondaryContainer = secondary.color(tones.onSecondaryContainer),
        tertiary = tertiary.color(tones.tertiary),
        onTertiary = tertiary.color(tones.onTertiary),
        tertiaryContainer = tertiary.color(tones.tertiaryContainer),
        onTertiaryContainer = tertiary.color(tones.onTertiaryContainer),
        background = surface,
        onBackground = onSurface,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surface,
        onSurfaceVariant = neutralVariant.color(tones.onSurfaceVariant),
        surfaceTint = primary.color(tones.surfaceTint),
        inverseSurface = neutral.color(tones.inverseSurface),
        inverseOnSurface = neutral.color(tones.onInverseSurface),
        error = error.color(tones.error),
        onError = error.color(tones.onError),
        errorContainer = error.color(tones.errorContainer),
        onErrorContainer = error.color(tones.onErrorContainer),
        outline = neutralVariant.color(tones.outline),
        outlineVariant = neutralVariant.color(tones.outlineVariant),
        scrim = neutral.color(tones.scrim),
        surfaceBright = neutral.color(tones.surfaceBright),
        surfaceDim = neutral.color(tones.surfaceDim),
        surfaceContainer = neutral.color(tones.surfaceContainer),
        surfaceContainerHigh = neutral.color(tones.surfaceContainerHigh),
        surfaceContainerHighest = neutral.color(tones.surfaceContainerHighest),
        surfaceContainerLow = neutral.color(tones.surfaceContainerLow),
        surfaceContainerLowest = neutral.color(tones.surfaceContainerLowest),
        primaryFixed = primary.color(tones.primaryFixed),
        primaryFixedDim = primary.color(tones.primaryFixedDim),
        onPrimaryFixed = primary.color(tones.onPrimaryFixed),
        onPrimaryFixedVariant = primary.color(tones.onPrimaryFixedVariant),
        secondaryFixed = secondary.color(tones.secondaryFixed),
        secondaryFixedDim = secondary.color(tones.secondaryFixedDim),
        onSecondaryFixed = secondary.color(tones.onSecondaryFixed),
        onSecondaryFixedVariant = secondary.color(tones.onSecondaryFixedVariant),
        tertiaryFixed = tertiary.color(tones.tertiaryFixed),
        tertiaryFixedDim = tertiary.color(tones.tertiaryFixedDim),
        onTertiaryFixed = tertiary.color(tones.onTertiaryFixed),
        onTertiaryFixedVariant = tertiary.color(tones.onTertiaryFixedVariant),
    )
}
