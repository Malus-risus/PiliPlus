package com.example.piliplus.feature.settings

import com.example.piliplus.core.data.AppPreferences
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FontSelectionTest {
    @Test
    fun changesOnlyWritesDifferencesAndUsesJsonNullForDefaultFont() {
        val previous = AppPreferences(JsonObject(mapOf(
            "appFontWeightV2" to JsonPrimitive(3),
            "textScale" to JsonPrimitive(1.0),
            "appFont" to JsonPrimitive("123/Test"),
        )))
        val reset = FontSelection().changes(previous)
        assertEquals(setOf("appFont"), reset.keys)
        assertEquals(JsonNull, reset["appFont"])

        val changed = FontSelection("456/Other", 5, 1.2).changes(previous)
        assertEquals(setOf("appFontWeightV2", "textScale", "appFont"), changed.keys)
        assertEquals(5, (changed["appFontWeightV2"] as JsonPrimitive).content.toInt())
        assertEquals(1.2, (changed["textScale"] as JsonPrimitive).content.toDouble(), 0.0)
        assertEquals("456/Other", (changed["appFont"] as JsonPrimitive).content)
    }

    @Test
    fun fromPreferencesClampsSliderScaleAndResolvesLegacyWeight() {
        val preferences = AppPreferences(JsonObject(mapOf(
            "textScale" to JsonPrimitive(2.0),
            "appFontWeight" to JsonPrimitive(6),
            "appFont" to JsonPrimitive("123/Custom"),
        )))
        val selection = FontSelection.from(preferences)
        assertEquals("123/Custom", selection.name)
        assertEquals(6, selection.weight)
        assertEquals(1.6, selection.scale, 0.0)
        assertEquals("Custom", selection.label)
    }

    @Test
    fun importedFontNamesRequireSupportedExtensionAndBaseName() {
        assertEquals("42/MyFont", importedFontName("MyFont.otf", 42))
        assertEquals("42/MyFont", importedFontName("MyFont.TTF", 42))
        assertThrows(IllegalArgumentException::class.java) { importedFontName("font.txt", 42) }
        assertThrows(IllegalArgumentException::class.java) { importedFontName(".ttf", 42) }
    }

    @Test
    fun fontLayoutStacksOnPhonesAndPortraitAndSplitsOnLandscapeTablets() {
        assertTrue(fontStacked(360f, 800f))
        assertTrue(fontStacked(600f, 600f))
        assertFalse(fontStacked(601f, 600f))
    }
}
