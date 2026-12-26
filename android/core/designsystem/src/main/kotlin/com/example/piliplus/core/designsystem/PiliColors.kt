package com.example.piliplus.core.designsystem

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

object BiliColors {
    val pinkLight = Color(0xFFFF6699)
    val pinkDark = Color(0xFFD44E7D)
    val blueLight = Color(0xFF008AC5)
    val blueDark = Color(0xFF2C9CC8)
    val yellow = Color(0xFFFFCC00)
    val linkCyan = Color(0xFF23E5E3)
    val linkPurple = Color(0xFFBD89FD)
    val linkOrange = Color(0xFFFF8E29)
    val linkBlue = Color(0xFF23ADE5)
}

@Immutable
data class PiliColors(
    val vipColor: Color,
    val blue: Color,
    val btnColor: Color,
    val freeColor: Color,
)

fun piliColors(darkTheme: Boolean): PiliColors = if (darkTheme) {
    PiliColors(
        vipColor = BiliColors.pinkDark,
        blue = BiliColors.blueDark,
        btnColor = Color(0xFF8F0030),
        freeColor = Color(0xFFD66011),
    )
} else {
    PiliColors(
        vipColor = BiliColors.pinkLight,
        blue = BiliColors.blueLight,
        btnColor = BiliColors.pinkLight,
        freeColor = Color(0xFFFF7F24),
    )
}

val LocalPiliColors = staticCompositionLocalOf { piliColors(darkTheme = false) }
