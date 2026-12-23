package com.example.piliplus.feature.settings

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.example.piliplus.core.data.AppPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorAndDisplayTest {
    @Test
    fun paletteAndSchemeLabelsMatchPinnedFlutterPackages() {
        assertEquals(19, paletteLabels.size)
        assertEquals("默认绿", paletteLabels.first())
        assertEquals("灰色", paletteLabels.last())
        assertEquals(21, schemeLabels.size)
        assertEquals("Tonal spot", schemeLabels.first())
        assertEquals("Material-3", schemeLabels[9])
        assertEquals("Material-3 legacy", schemeLabels[10])
        assertEquals("Chroma", schemeLabels.last())
    }

    @Test
    fun paletteVariantDefaultsAndRejectsOutOfRangeValues() {
        assertEquals(10, AppPreferences().paletteVariant)
        assertEquals(0, AppPreferences(JsonObject(mapOf("schemeVariant" to JsonPrimitive(0)))).paletteVariant)
        assertEquals(20, AppPreferences(JsonObject(mapOf("schemeVariant" to JsonPrimitive(20)))).paletteVariant)
        assertEquals(10, AppPreferences(JsonObject(mapOf("schemeVariant" to JsonPrimitive(21)))).paletteVariant)
        assertEquals(10, AppPreferences(JsonObject(mapOf("schemeVariant" to JsonPrimitive(-1)))).paletteVariant)
    }

    @Test
    fun displayModeStorageUsesFlutterDisplayModeToStringFormat() {
        val mode = ScreenMode(2, 2400, 1080, 120.9f)
        assertEquals("#2 2400x1080 @ 120Hz", mode.storageValue)
        assertEquals("#2 2400x1080 @ 120Hz  [系统]", mode.label(activeId = 2))
        assertEquals("#2 2400x1080 @ 120Hz", mode.label(activeId = 1))
        assertEquals("自动", ScreenMode.Auto.label(activeId = 1))
        val modes = listOf(ScreenMode.Auto, mode)
        assertEquals(mode, modes.restoreMode("#2 2400x1080 @ 120Hz"))
        assertEquals(ScreenMode.Auto, modes.restoreMode("#9 1x1 @ 60Hz"))
    }

    @Test
    fun colorInputAndChannelReplacementMatchPickerBehavior() {
        assertEquals("00FFAF", hexColor(0xff00ffaf.toInt()))
        assertEquals("A1b2", colorInput("a1b2zz"))
        assertEquals("ABCDEF", colorInput("abcdef123"))
        val original = 0x00123456
        assertEquals(0x00AB3456, replaceChannel(original, 16, 0xAB))
        assertEquals(0x0012CD56, replaceChannel(original, 8, 0xCD))
        assertEquals(0x001234EF, replaceChannel(original, 0, 0xEF))
    }
}
