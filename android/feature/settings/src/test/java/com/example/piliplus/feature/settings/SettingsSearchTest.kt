package com.example.piliplus.feature.settings

import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.PreferenceBox
import com.example.piliplus.core.data.SettingDescriptor
import com.example.piliplus.core.data.SettingKind
import com.example.piliplus.core.data.SettingsCatalog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    private val catalog = SettingsCatalog.normalize(emptyList())

    @Test
    fun searchColumnsFollowThePinnedMaximumWidthRule() {
        assertEquals(1, settingsSearchColumnCount(360f, 240.0))
        assertEquals(1, settingsSearchColumnCount(480f, 240.0))
        assertEquals(2, settingsSearchColumnCount(481f, 240.0))
        assertEquals(4, settingsSearchColumnCount(500f, 75.0))
        for (invalid in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertEquals(2, settingsSearchColumnCount(900f, invalid))
        }
    }

    @Test
    fun emptyUnmatchedAndUntrimmedQueriesReturnNoRows() {
        for (query in listOf("", "no-such-setting", " 空降")) {
            assertTrue(searchSettings(catalog, query, AppPreferences()).isEmpty())
        }
    }

    @Test
    fun titlesAndSubtitlesMatchWithoutCaseSensitivity() {
        assertEquals(listOf("enableSponsorBlock"), searchSettings(catalog, "空降", AppPreferences()).map { it.key })
        assertEquals(listOf("badCertificateCallback"), searchSettings(catalog, "sSl", AppPreferences()).map { it.key })
        assertEquals(listOf("badCertificateCallback"), searchSettings(catalog, "谨慎开启", AppPreferences()).map { it.key })
    }

    @Test
    fun currentNormalSubtitlesAreSearchableButPopupValuesAreNot() {
        val preferences = AppPreferences(JsonObject(mapOf(
            "banWordForReply" to JsonPrimitive("ExactTerm"),
            "pgcSkipType" to JsonPrimitive(0),
        )))
        assertEquals(listOf("banWordForReply"), searchSettings(catalog, "eXaCtTeRm", preferences).map { it.key })
        assertTrue(searchSettings(catalog, "总是跳过", preferences).isEmpty())
    }

    @Test
    fun resultsKeepFlutterCategoryAndRowOrderAndExcludeHiddenRows() {
        val rows = listOf(
            "styleSetting", "playSetting", "videoSetting", "recommendSetting", "privacySetting",
            "dynSetting", "replySetting", "dmSetting", "extraSetting",
        ).map { descriptor(it, 1) } + listOf(
            descriptor("extraSetting", 0),
            descriptor("extraSetting", 2).copy(desktopOnly = true),
            descriptor("extraSetting", Int.MAX_VALUE),
            descriptor("webdavSetting", 0),
        )
        assertEquals(
            listOf(
                "extraSetting0", "extraSetting1", "dmSetting1", "replySetting1", "dynSetting1",
                "privacySetting1", "recommendSetting1", "videoSetting1", "playSetting1", "styleSetting1",
            ),
            searchSettings(rows, "match", AppPreferences()).map { it.key },
        )
    }

    private fun descriptor(category: String, order: Int) = SettingDescriptor(
        symbol = category + order, key = category + order, box = PreferenceBox.SETTING,
        category = category, label = "Match", description = "", kind = SettingKind.TEXT,
        source = "fixture", sourceOrder = order,
    )
}
