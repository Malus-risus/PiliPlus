package com.example.piliplus.feature.tools

import com.example.piliplus.core.data.AppPreferences
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SponsorBlockConfigTest {
    @Test fun defaultsAndShortLegacyModeListsMatchFlutter() {
        val defaults = SponsorBlockConfig.fromPreferences(AppPreferences(), defaultTrack = false)
        assertEquals(0.0, defaults.limitSeconds, 0.0)
        assertTrue(defaults.toast)
        assertFalse(defaults.track)
        assertEquals(List(12) { SponsorSkipType.SKIP_ONCE }, defaults.skipTypes)
        assertEquals(sponsorCategories.map { it.color }, defaults.colors)
        val preferences = AppPreferences(setting = JsonObject(mapOf(
            "blockSettings" to JsonArray(listOf(JsonPrimitive(0), JsonPrimitive(4))),
            "blockLimit" to JsonPrimitive(1.25), "blockToast" to JsonPrimitive(false), "blockTrack" to JsonPrimitive(true),
        )))
        val config = SponsorBlockConfig.fromPreferences(preferences, defaultTrack = false)
        assertEquals(listOf(SponsorSkipType.ALWAYS_SKIP, SponsorSkipType.DISABLE) + List(10) { SponsorSkipType.SKIP_ONCE }, config.skipTypes)
        assertEquals(1.25, config.limitSeconds, 0.0)
        assertFalse(config.toast)
        assertTrue(config.track)
    }

    @Test fun invalidModesAndColorsUseTheSameCategoryDefaults() {
        val preferences = AppPreferences(setting = JsonObject(mapOf(
            "blockSettings" to JsonArray(listOf(JsonPrimitive(-1), JsonPrimitive(99), JsonPrimitive("0"))),
            "blockColor" to JsonArray(listOf(JsonPrimitive("aBcDeF"), JsonPrimitive("bad")) + List(10) { JsonPrimitive(123) }),
            "blockLimit" to JsonPrimitive(-1),
        )))
        val config = SponsorBlockConfig.fromPreferences(preferences)
        assertEquals(List(12) { SponsorSkipType.SKIP_ONCE }, config.skipTypes)
        assertEquals(0xffabcdefL, config.colors[0])
        assertEquals(sponsorCategories.drop(1).map { it.color }, config.colors.drop(1))
        assertEquals(0.0, config.limitSeconds, 0.0)
        val oversized = AppPreferences(setting = JsonObject(mapOf("blockSettings" to JsonArray(List(13) { JsonPrimitive(0) }))))
        assertEquals(List(12) { SponsorSkipType.SKIP_ONCE }, SponsorBlockConfig.fromPreferences(oversized).skipTypes)
    }

    @Test fun userIdsAndLimitValidationKeepTheOriginalInputRules() {
        assertTrue(Regex("[0-9a-f]{32}").matches(createSponsorUserId()))
        assertFalse(validSponsorUserId("a".repeat(29)))
        assertTrue(validSponsorUserId("z".repeat(30)))
        assertFalse(validSponsorUserId("a".repeat(30) + "-"))
        assertFalse(validSponsorUserId("用户".repeat(20)))
        assertEquals(0.0, sponsorLimit("0")!!, 0.0)
        assertEquals(1.25, sponsorLimit("1.25")!!, 0.0)
        listOf("", "NaN", "Infinity", "-1").forEach { assertEquals(null, sponsorLimit(it)) }
    }

    @Test fun categoryActionsAndUserStatsMatchTheBaseline() {
        assertEquals(SponsorBlockClient.CATEGORIES.keys.toList(), sponsorCategories.map { it.key })
        assertEquals(listOf("full"), SponsorBlockClient.allowedActions("exclusive_access"))
        assertEquals(listOf("poi"), SponsorBlockClient.allowedActions("poi_highlight"))
        assertEquals(listOf("mute"), SponsorBlockClient.allowedActions("jumpscare"))
        assertEquals(listOf("skip"), SponsorBlockClient.allowedActions("music_offtopic"))
        val info = JSONObject("""{"segmentCount":1234,"viewCount":1234567,"minutesSaved":1.5}""")
        assertEquals("您提交了 1,234 片段\n您为大家节省了 1,234,567 片段\n(2分钟 的生命)", sponsorUserInfo(info))
        assertTrue(sponsorUserInfo(JSONObject("""{"segmentCount":0,"viewCount":0,"minutesSaved":0}""")).endsWith("(0分钟 的生命)"))
        for (json in listOf(
            """{"segmentCount":1.5,"viewCount":0,"minutesSaved":0}""",
            """{"segmentCount":0,"viewCount":-1,"minutesSaved":0}""",
            """{"segmentCount":0,"viewCount":0,"minutesSaved":"1"}""",
            """{"segmentCount":0,"viewCount":0,"minutesSaved":-1}""",
        )) assertTrue(runCatching { sponsorUserInfo(JSONObject(json)) }.isFailure)
    }
}
