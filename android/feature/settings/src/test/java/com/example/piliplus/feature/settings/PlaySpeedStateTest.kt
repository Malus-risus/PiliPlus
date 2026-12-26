package com.example.piliplus.feature.settings

import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.PreferenceBox
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaySpeedStateTest {
    @Test
    fun defaultsAndPreferenceReadingMatchFlutterKeys() {
        val defaults = PlaySpeedState.from(AppPreferences())
        assertEquals(1.0, defaults.normal, 0.0)
        assertEquals(3.0, defaults.longPress, 0.0)
        assertEquals(false, defaults.automatic)
        assertEquals(listOf(0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0, 3.0), defaults.speeds)

        val preferences = AppPreferences(
            setting = JsonObject(mapOf("enableAutoLongPressSpeed" to JsonPrimitive(true))),
            video = JsonObject(mapOf(
                "playSpeedDefault" to JsonPrimitive(1.25),
                "longPressSpeedDefault" to JsonPrimitive(2.0),
                "speedsList" to JsonArray(listOf(JsonPrimitive(1.0), JsonPrimitive(2.0))),
            )),
        )
        val state = PlaySpeedState.from(preferences)
        assertEquals(1.25, state.normal, 0.0)
        assertEquals(2.0, state.longPress, 0.0)
        assertTrue(state.automatic)
        assertEquals(listOf(1.0, 2.0), state.speeds)
    }

    @Test
    fun addSortsValidatesAndRejectsDuplicates() {
        val state = PlaySpeedState()
        val change = state.add("1.1")
        assertEquals("speedsList", change.key)
        assertEquals(listOf(0.5, 0.75, 1.0, 1.1, 1.25, 1.5, 1.75, 2.0, 3.0), (change.value as JsonArray).map { (it as JsonPrimitive).content.toDouble() })
        assertThrows(IllegalArgumentException::class.java) { state.add("1.0") }
        assertThrows(IllegalArgumentException::class.java) { state.add("bad") }
        assertThrows(IllegalArgumentException::class.java) { state.add("-1") }
    }

    @Test
    fun deleteAndSetDefaultMatchFlutterRules() {
        val state = PlaySpeedState(normal = 1.25, longPress = 2.0)
        assertThrows(IllegalArgumentException::class.java) { state.delete(1.0) }
        assertThrows(IllegalArgumentException::class.java) { state.delete(1.25) }
        assertThrows(IllegalArgumentException::class.java) { state.delete(2.0) }
        val deleted = state.delete(0.5)
        assertEquals("speedsList", deleted.key)
        assertTrue(0.5 !in (deleted.value as JsonArray).map { (it as JsonPrimitive).content.toDouble() })

        val normal = state.setDefault(1.5, false)
        assertEquals("playSpeedDefault", normal.key)
        assertEquals(1.5, (normal.value as JsonPrimitive).content.toDouble(), 0.0)
        val longPress = state.setDefault(2.0, true)
        assertEquals("longPressSpeedDefault", longPress.key)
        assertEquals(2.0, (longPress.value as JsonPrimitive).content.toDouble(), 0.0)
        assertThrows(IllegalArgumentException::class.java) { state.copy(automatic = true).setDefault(2.0, true) }
        assertEquals("speedsList", PlaySpeedState.reset.key)
        assertNull(PlaySpeedState.reset.value)
    }
}
