package com.example.piliplus.core.designsystem

import android.content.Context
import android.content.res.Resources
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.google.android.material.color.DynamicColors
import com.materialkolor.hct.Hct
import com.materialkolor.palettes.TonalPalette
import com.materialkolor.scheme.DynamicScheme
import com.materialkolor.scheme.Variant

// Flutter keeps the first successful light/dark pair for the lifetime of the process.
object PiliDynamicColors {
    @Volatile private var schemes: Pair<ColorScheme, ColorScheme>? = null

    @Synchronized
    fun initialize(context: Context): Boolean {
        if (schemes != null) return true
        if (Build.VERSION.SDK_INT < 31 || !DynamicColors.isDynamicColorAvailable()) return false
        val palettes = try {
            systemPalettes(context.applicationContext.resources)
        } catch (_: Resources.NotFoundException) {
            return false
        }
        schemes = piliPlatformColorScheme(palettes, darkTheme = false) to
            piliPlatformColorScheme(palettes, darkTheme = true)
        return true
    }

    internal fun scheme(darkTheme: Boolean): ColorScheme? = if (darkTheme) schemes?.second else schemes?.first
}

@RequiresApi(31)
private fun systemPalettes(system: Resources): List<List<Int>> {
    val resources = listOf(
        intArrayOf(
            android.R.color.system_accent1_1000,
            android.R.color.system_accent1_900,
            android.R.color.system_accent1_800,
            android.R.color.system_accent1_700,
            android.R.color.system_accent1_600,
            android.R.color.system_accent1_500,
            android.R.color.system_accent1_400,
            android.R.color.system_accent1_300,
            android.R.color.system_accent1_200,
            android.R.color.system_accent1_100,
            android.R.color.system_accent1_50,
            android.R.color.system_accent1_10,
            android.R.color.system_accent1_0,
        ),
        intArrayOf(
            android.R.color.system_accent2_1000,
            android.R.color.system_accent2_900,
            android.R.color.system_accent2_800,
            android.R.color.system_accent2_700,
            android.R.color.system_accent2_600,
            android.R.color.system_accent2_500,
            android.R.color.system_accent2_400,
            android.R.color.system_accent2_300,
            android.R.color.system_accent2_200,
            android.R.color.system_accent2_100,
            android.R.color.system_accent2_50,
            android.R.color.system_accent2_10,
            android.R.color.system_accent2_0,
        ),
        intArrayOf(
            android.R.color.system_accent3_1000,
            android.R.color.system_accent3_900,
            android.R.color.system_accent3_800,
            android.R.color.system_accent3_700,
            android.R.color.system_accent3_600,
            android.R.color.system_accent3_500,
            android.R.color.system_accent3_400,
            android.R.color.system_accent3_300,
            android.R.color.system_accent3_200,
            android.R.color.system_accent3_100,
            android.R.color.system_accent3_50,
            android.R.color.system_accent3_10,
            android.R.color.system_accent3_0,
        ),
        intArrayOf(
            android.R.color.system_neutral1_1000,
            android.R.color.system_neutral1_900,
            android.R.color.system_neutral1_800,
            android.R.color.system_neutral1_700,
            android.R.color.system_neutral1_600,
            android.R.color.system_neutral1_500,
            android.R.color.system_neutral1_400,
            android.R.color.system_neutral1_300,
            android.R.color.system_neutral1_200,
            android.R.color.system_neutral1_100,
            android.R.color.system_neutral1_50,
            android.R.color.system_neutral1_10,
            android.R.color.system_neutral1_0,
        ),
        intArrayOf(
            android.R.color.system_neutral2_1000,
            android.R.color.system_neutral2_900,
            android.R.color.system_neutral2_800,
            android.R.color.system_neutral2_700,
            android.R.color.system_neutral2_600,
            android.R.color.system_neutral2_500,
            android.R.color.system_neutral2_400,
            android.R.color.system_neutral2_300,
            android.R.color.system_neutral2_200,
            android.R.color.system_neutral2_100,
            android.R.color.system_neutral2_50,
            android.R.color.system_neutral2_10,
            android.R.color.system_neutral2_0,
        ),
    )
    return resources.map { ids -> ids.map { system.getColor(it, null) } }
}

// dynamic_color 2.1.0 provides five 13-tone system palettes, not Android's complete scheme.
internal fun piliPlatformColorScheme(palettes: List<List<Int>>, darkTheme: Boolean): ColorScheme {
    require(palettes.size == 5)
    val system = palettes.map(::SystemTonalPalette)
    val scheme = DynamicScheme(
        sourceColorHct = system[0].tonal.keyColor,
        variant = Variant.TONAL_SPOT,
        isDark = darkTheme,
        contrastLevel = 0.0,
        primaryPalette = system[0].tonal,
        secondaryPalette = system[1].tonal,
        tertiaryPalette = system[2].tonal,
        neutralPalette = system[3].tonal,
        neutralVariantPalette = system[4].tonal,
    )
    return piliDynamicSchemeColors(
        scheme = scheme,
        expressiveOnContainers = true,
        // CorePalettesExt deliberately keeps legacy T10 / T99 for surface.
        surfaceOverride = system[3].color(if (darkTheme) 10.0 else 99.0),
        color = { role ->
            val palette = system.firstOrNull { it.tonal === role.palette(scheme) }
            palette?.color(role.getTone(scheme)) ?: Color(role.getArgb(scheme))
        },
    )
}

private val systemTones = listOf(0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 95, 99, 100)

private class SystemTonalPalette(colors: List<Int>) {
    private val colors = colors.toList()
    val tonal: TonalPalette

    init {
        require(colors.size == systemTones.size)
        val key = colors.map { Hct.fromInt(it) }.filter { it.tone <= 98.0 }.maxByOrNull { it.chroma }
        tonal = TonalPalette.fromHueAndChroma(key?.hue ?: 0.0, key?.chroma ?: 0.0)
    }

    fun color(tone: Double): Color {
        val index = systemTones.indexOf(tone.toInt())
        return if (index >= 0 && tone == tone.toInt().toDouble()) {
            Color(colors[index])
        } else {
            Color(tonal.getHct(tone).toInt())
        }
    }
}
