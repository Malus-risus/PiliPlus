package com.example.piliplus.feature.player

import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.PreferenceBox
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PlayerParityTest {
    @Test fun customColorAcceptsOnlySixHexDigits() {
        assertEquals(0x00abff, parseDanmakuColor("00AbFF"))
        assertEquals(0, parseDanmakuColor("000000"))
        listOf("+fffff", "-00001", "#fffff", "ffffff00", "fffff", "ffffff ", "GG0000").forEach { assertNull(parseDanmakuColor(it)) }
    }

    @Test fun missingMediaIdentityNeverOwnsAnotherSharedSession() {
        assertFalse(isPlaybackMedia("", ""))
        assertFalse(isPlaybackMedia("-0", ""))
        assertFalse(isPlaybackMedia("live-99", "BV1fixture-42"))
    }

    @Test fun coloredDanmakuBecomesWhiteInsteadOfDisappearing() {
        val item = Danmaku(1, 1000, 1, 0xff0000, "彩色弹幕")
        val preferences = PlayerPreferences(danmakuBlockTypes = setOf(6))
        assertTrue(danmakuVisible(item, 2000, emptyList(), preferences))
        assertEquals(-1, danmakuColor(item, preferences))
        assertEquals(0xffff0000.toInt(), danmakuColor(item, preferences.copy(danmakuBlockTypes = emptySet())))
    }

    @Test fun staticDurationTypeWeightAndKeywordFiltersKeepTheirOwnContracts() {
        val item = Danmaku(1, 1000, 4, 0xffffff, "Hello PiliPlus", weight = 5)
        val preferences = PlayerPreferences(danmakuDurationMs = 7000, danmakuStaticDurationMs = 4000)
        assertEquals(4000L, danmakuDuration(item, preferences))
        assertTrue(danmakuVisible(item, 4999, emptyList(), preferences))
        assertFalse(danmakuVisible(item, 5000, emptyList(), preferences))
        assertFalse(danmakuVisible(item, 999, emptyList(), preferences))
        assertFalse(danmakuVisible(item, 2000, listOf("piliplus"), preferences))
        assertFalse(danmakuVisible(item, 2000, emptyList(), preferences.copy(danmakuBlockTypes = setOf(4))))
        assertFalse(danmakuVisible(item, 2000, emptyList(), preferences.copy(danmakuWeight = 6)))
        assertTrue(danmakuVisible(item, 2000, emptyList(), preferences.copy(danmakuWeight = 5)))
        assertEquals(7000L, danmakuDuration(item, preferences.copy(danmakuStaticToScroll = true)))
    }

    @Test fun protobufWeightAndMalformedVarintsAreHandledBeforeRendering() {
        val element = byteArrayOf(8, 1, 16, 1, 24, 1, 58, 1, 65, 72, 7)
        val item = DanmakuCodec.protobuf(byteArrayOf(10, element.size.toByte()) + element).single()
        assertEquals(7, item.weight)
        val overflow = ByteArray(10) { if (it == 9) 2 else 0x80.toByte() }
        assertThrows(IllegalArgumentException::class.java) { DanmakuCodec.protobuf(overflow) }
        assertThrows(IllegalArgumentException::class.java) { DanmakuCodec.protobuf(byteArrayOf(10, 4, 8)) }
    }

    @Test fun liveAndVideoSwitchesAndLegacyFontWeightUseTheirOriginalKeys() {
        val saved = AppPreferences(setting = Json.parseToJsonElement("""{"enableShowDanmaku":false,"enableShowLiveDanmaku":true,"danmakuFontWeight":5,"danmakuWeight":7,"danmakuStatic2Scroll":true}""").jsonObject,
            video = Json.parseToJsonElement("""{"playSpeedDefault":1.5,"speedsList":[0,-1,0.75,1.5]}""").jsonObject)
        val video = PlayerPreferences().withSettings(saved)
        assertFalse(video.showDanmaku)
        assertTrue(PlayerPreferences().withSettings(saved, live = true).showDanmaku)
        assertEquals(5, video.danmakuFontWeight)
        assertEquals(7, video.danmakuWeight)
        assertTrue(video.danmakuStaticToScroll)
        assertEquals(listOf(0.75f, 1.5f), video.speeds)
        assertEquals(1.5f, video.speed)
        assertEquals(1.5, saved.double("playSpeedDefault", box = PreferenceBox.VIDEO), 0.0)
    }

    @Test fun coinLimitsAndFavoriteChangesAvoidExtraPaymentsAndRequests() {
        assertEquals(listOf(1), availableCoinCounts(2, 0, 10.0))
        assertTrue(availableCoinCounts(2, 1, 10.0).isEmpty())
        assertEquals(listOf(1), availableCoinCounts(1, 0, 1.9))
        assertTrue(availableCoinCounts(1, 0, 0.9).isEmpty())
        assertEquals(FavoriteChanges(listOf(3), listOf(1)), favoriteChanges(setOf(1, 2), setOf(2, 3)))
        assertEquals(FavoriteChanges(emptyList(), emptyList()), favoriteChanges(setOf(1), setOf(1)))
    }
}
