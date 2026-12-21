package com.example.piliplus.core.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density

@Composable
fun PiliPlusTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    customColor: Long = 0,
    pureBlack: Boolean = false,
    textScale: Float = 1f,
    fontWeightIndex: Int = 3,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val seed = if (customColor == 0L) Color(0xFFFB7299) else Color(customColor)
    var colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= 31 && darkTheme -> dynamicDarkColorScheme(context)
        dynamicColor && Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(context)
        darkTheme -> darkColorScheme(primary = seed, secondary = Color(0xFF80CBC4))
        else -> lightColorScheme(primary = seed, secondary = Color(0xFF00796B))
    }
    if (pureBlack && darkTheme) colors = colors.copy(background = Color.Black, surface = Color.Black)
    val weight = FontWeight(((fontWeightIndex.coerceIn(0, 8) + 1) * 100).coerceIn(100, 900))
    val base = Typography()
    val typography = base.copy(
        bodyLarge = base.bodyLarge.copy(fontWeight = weight),
        bodyMedium = base.bodyMedium.copy(fontWeight = weight),
        bodySmall = base.bodySmall.copy(fontWeight = weight),
    )
    val density = LocalDensity.current
    val scale = textScale.takeIf { it.isFinite() }?.coerceIn(0.6f, 2.5f) ?: 1f
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * scale)) {
        MaterialTheme(colorScheme = colors, typography = typography, content = content)
    }
}