package com.example.piliplus.feature.player

import com.example.piliplus.core.data.AppPreferences
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuSettingsTest {
    @Test fun previewOnlyOverlaysEditsAndTracksCurrentSettingsThroughDismissal() {
        val initial = PlayerPreferences(danmakuWeight = 8, danmakuArea = 0.4f)
        val preview = initial.copy(danmakuArea = 0.7f, danmakuDurationMs = 50000L, danmakuBlockTypes = setOf(4, 6))
        val panel = DanmakuPanel(0L, preview.danmakuChangesFrom(initial))
        val newer = initial.copy(danmakuWeight = 10, showDanmaku = false, danmakuStrokeWidth = 4.5f)
        for (state in listOf(panel, panel.copy(visible = false))) {
            assertEquals(newer.copy(danmakuArea = 0.7f, danmakuDurationMs = 50000L, danmakuBlockTypes = setOf(4, 6)),
                state.preview(newer))
        }
        assertEquals(newer, DanmakuPanel(0L).preview(newer))
    }

    @Test fun flutterKeysWinInVideoAndLiveWithSeparateSwitches() {
        val saved = AppPreferences(setting = JsonObject(mapOf(
            "fontWeight" to JsonPrimitive(0),
            "strokeWidth" to JsonPrimitive(0.0),
            "danmakuFontWeight" to JsonPrimitive(7),
            "danmakuStrokeWidth" to JsonPrimitive(3.5),
            "danmakuBlockType" to JsonArray(listOf(JsonPrimitive(2), JsonPrimitive(5))),
            "enableShowDanmaku" to JsonPrimitive(false),
            "enableShowLiveDanmaku" to JsonPrimitive(true),
        )))
        val video = PlayerPreferences().withSettings(saved)
        val live = PlayerPreferences().withSettings(saved, live = true)
        assertFalse(video.showDanmaku)
        assertTrue(live.showDanmaku)
        for (preferences in listOf(video, live)) {
            assertEquals(0, preferences.danmakuFontWeight)
            assertEquals(0f, preferences.danmakuStrokeWidth, 0f)
            assertEquals(setOf(2, 5), preferences.danmakuBlockTypes)
        }
    }

    @Test fun nativeAliasesStillLoadBeforeEitherSettingIsEdited() {
        val saved = AppPreferences(setting = JsonObject(mapOf(
            "danmakuStrokeWidth" to JsonPrimitive(3.5),
            "danmakuFontWeight" to JsonPrimitive(7),
        )))
        for (live in listOf(false, true)) {
            val preferences = PlayerPreferences().withSettings(saved, live = live)
            assertEquals(3.5f, preferences.danmakuStrokeWidth, 0f)
            assertEquals(7, preferences.danmakuFontWeight)
        }
    }

    @Test fun staleDraftOnlyWritesEditedKeysUsingFlutterNames() {
        val original = PlayerPreferences(danmakuStrokeWidth = 3.5f, danmakuFontWeight = 7, danmakuWeight = 2)
        assertEquals(mapOf("fontWeight" to JsonPrimitive(4)),
            original.copy(danmakuFontWeight = 4).danmakuChangesFrom(original))
        val draft = original.copy(danmakuStrokeWidth = 2.75f, danmakuFontWeight = 4)
        assertEquals(mapOf("strokeWidth" to JsonPrimitive(2.75f), "fontWeight" to JsonPrimitive(4)),
            draft.danmakuChangesFrom(original))
        assertEquals(mapOf("danmakuBlockType" to JsonArray(listOf(JsonPrimitive(4), JsonPrimitive(5)))),
            original.copy(danmakuBlockTypes = setOf(5, 4)).danmakuChangesFrom(original))
        assertTrue(original.danmakuChangesFrom(original).isEmpty())
    }
}
