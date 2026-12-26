package com.example.piliplus.core.designsystem

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class PiliColorsTest {
    @Test
    fun allNineteenPersistedIndicesMatchFlutterColors() {
        val expected = listOf(
            0xFF5CB67B, 0xFFFF7299, 0xFFF44336, 0xFFFF9800, 0xFFFFC107,
            0xFFFFEB3B, 0xFFCDDC39, 0xFF8BC34A, 0xFF4CAF50, 0xFF009688,
            0xFF00BCD4, 0xFF03A9F4, 0xFF2196F3, 0xFF3F51B5, 0xFF9C27B0,
            0xFF673AB7, 0xFF607D8B, 0xFF795548, 0xFF9E9E9E,
        )
        assertEquals(19, colorThemeTypes.size)
        expected.forEachIndexed { index, argb ->
            assertEquals("customColor index " + index, Color(argb), resolveCustomColor(index.toLong()))
        }
    }

    @Test
    fun valuesOutsideTheIndexRangeRemainRawArgbLongs() {
        listOf(19L, 0xFFFF7299L, 0x80123456L, -1L, 0x1_0000_0000L).forEach { argb ->
            assertEquals(Color(argb), resolveCustomColor(argb))
        }
        assertEquals(Color(0xFF5CB67B), resolveCustomColor(0))
        assertEquals(Color(0xFFFF7299), resolveCustomColor(1))
    }

    @Test
    fun lightBiliExtensionsMatchTheBaseline() {
        assertEquals(
            PiliColors(
                vipColor = Color(0xFFFF6699),
                blue = Color(0xFF008AC5),
                btnColor = Color(0xFFFF6699),
                freeColor = Color(0xFFFF7F24),
            ),
            piliColors(darkTheme = false),
        )
    }

    @Test
    fun darkBiliExtensionsMatchTheBaseline() {
        assertEquals(
            PiliColors(
                vipColor = Color(0xFFD44E7D),
                blue = Color(0xFF2C9CC8),
                btnColor = Color(0xFF8F0030),
                freeColor = Color(0xFFD66011),
            ),
            piliColors(darkTheme = true),
        )
    }

    @Test
    fun sharedBiliColorsKeepTheirExactArgbValues() {
        assertEquals(Color(0xFFFFCC00), BiliColors.yellow)
        assertEquals(Color(0xFF23E5E3), BiliColors.linkCyan)
        assertEquals(Color(0xFFBD89FD), BiliColors.linkPurple)
        assertEquals(Color(0xFFFF8E29), BiliColors.linkOrange)
        assertEquals(Color(0xFF23ADE5), BiliColors.linkBlue)
    }
}
