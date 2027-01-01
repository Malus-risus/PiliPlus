package com.example.piliplus.feature.player

import com.example.piliplus.core.data.DanmakuRule
import com.example.piliplus.core.data.DanmakuRuleType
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

    @Test fun favoriteResourceUsesUgcPgcAndAudioTypes() {
        assertEquals(42L to 2, favoriteResource(null, 42, null))
        assertEquals(77L to 24, favoriteResource(77, 42, null))
        assertEquals(88L to 12, favoriteResource(null, 42, 88))
    }

    @Test fun missingMediaIdentityNeverOwnsAnotherSharedSession() {
        assertFalse(isPlaybackMedia("", ""))
        assertFalse(isPlaybackMedia("-0", ""))
        assertFalse(isPlaybackMedia("live-99", "BV1fixture-42"))
    }

    @Test fun coloredDanmakuBecomesWhiteInsteadOfDisappearing() {
        val item = Danmaku(1, 1000, 1, 0xff0000, "彩色弹幕")
        val preferences = PlayerPreferences(danmakuBlockTypes = setOf(6))
        assertTrue(danmakuVisible(item, 2000, preferences))
        assertEquals(-1, danmakuColor(item, preferences))
        assertEquals(0xffff0000.toInt(), danmakuColor(item, preferences.copy(danmakuBlockTypes = emptySet())))
    }

    @Test fun staticDurationTypeWeightAndKeywordFiltersKeepTheirOwnContracts() {
        val item = Danmaku(1, 1000, 4, 0xffffff, "Hello PiliPlus", weight = 5)
        val preferences = PlayerPreferences(danmakuDurationMs = 7000, danmakuStaticDurationMs = 4000)
        assertEquals(4000L, danmakuDuration(item, preferences))
        assertTrue(danmakuVisible(item, 4999, preferences))
        assertFalse(danmakuVisible(item, 5000, preferences))
        assertFalse(danmakuVisible(item, 999, preferences))
        val word = DanmakuRule("1", DanmakuRuleType.WORD, "piliplus")
        assertEquals(listOf(item), ingestVideoDanmaku(listOf(item), listOf(word), null, merge = false))
        assertTrue(ingestVideoDanmaku(listOf(item), listOf(word.copy(value = "PiliPlus")), null, merge = false).isEmpty())
        val regex = word.copy(type = DanmakuRuleType.REGEX, value = "/piliplus$/")
        assertTrue(ingestVideoDanmaku(listOf(item), listOf(regex), null, merge = false).isEmpty())
        assertFalse(danmakuVisible(item, 2000, preferences.copy(danmakuBlockTypes = setOf(4))))
        assertFalse(danmakuVisible(item, 2000, preferences.copy(danmakuWeight = 6)))
        assertTrue(danmakuVisible(item, 2000, preferences.copy(danmakuWeight = 5)))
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

    @Test fun favoriteCountFollowsMembershipChangesNotFolderCount() {
        val initial = VideoActionsState(favorited = true, initiallyFavorited = true)
        assertEquals("1", initial.favoriteCount(0))
        assertEquals("0", initial.favoriteCount(0, audio = true))
        assertEquals("9", initial.copy(favorited = false).favoriteCount(10))
        assertEquals("11", VideoActionsState(favorited = true).favoriteCount(10))
    }

    @Test fun createdFavoriteDoesNotOverwritePendingSelectionOrOriginalIds() {
        val initial = VideoActionsState(
            folders = listOf(FavoriteChoice(1, "默认", true), FavoriteChoice(2, "其他", false)),
            selectedFolderIds = setOf(2),
        )
        val result = """{"id":3,"title":"新收藏夹"}"""
        val updated = initial.withCreatedFolder(result)
        assertEquals(listOf(1L, 3L, 2L), updated.folders?.map(FavoriteChoice::id))
        assertEquals(setOf(2L, 3L), updated.selectedFolderIds)
        assertEquals(listOf(3L, 2L), updated.favoriteDraft().added.toList())
        assertEquals(setOf(1L), updated.favoriteDraft().removed)
        assertEquals(updated, updated.withCreatedFolder(result))
        val reloaded = initial.copy(folders = listOf(FavoriteChoice(3, "新收藏夹", false)))
        val restored = reloaded.withCreatedFolder(result)
        assertEquals(setOf(2L, 3L), restored.selectedFolderIds)
        assertEquals(1L, restored.folders?.single()?.mediaCount)
        assertEquals(initial, initial.withCreatedFolder("{}"))
    }

    @Test fun pickerDraftRestoresOnlyForTheSameAccountAndMedia() {
        val current = VideoActionsState(accountMid = 42, folderOwner = "a", aid = 10, episodeId = 77,
            folders = listOf(FavoriteChoice(1, "默认", true, mediaCount = 2), FavoriteChoice(2, "其他", false)),
            selectedFolderIds = setOf(1))
        val draft = current.toggleFavoriteFolder(1).toggleFavoriteFolder(2).favoriteDraft()
        val raw = """{"id":3,"title":"新收藏夹"}"""
        val restored = draft.restore(current, raw)
        assertEquals(setOf(2L, 3L), restored.selectedFolderIds)
        assertEquals(listOf(1L, 1L, 1L), restored.folders?.map { it.mediaCount })
        assertEquals(restored, draft.restore(restored, raw))
        for (other in listOf(current.copy(accountMid = 43), current.copy(folderOwner = "renewed"), current.copy(episodeId = 78),
            current.copy(episodeId = null, aid = 77))) {
            assertEquals(other, draft.restore(other, raw))
        }
    }

    @Test fun favoriteFolderCapacityMatchesFlutterThresholdsAndAllowsDeselection() {
        assertFalse(favoriteFolderIsFull(0, 49_999))
        assertTrue(favoriteFolderIsFull(0, 50_000))
        assertFalse(favoriteFolderIsFull(2, 999))
        assertTrue(favoriteFolderIsFull(2, 1_000))
        assertEquals("1.2万", mediaCount(12_000))
        val full = VideoActionsState(folders = listOf(FavoriteChoice(3, "满", false, attr = 2, mediaCount = 1_000)))
        assertEquals(full, full.toggleFavoriteFolder(3))
        val selected = full.copy(selectedFolderIds = setOf(3))
        assertEquals(emptySet<Long>(), selected.toggleFavoriteFolder(3).selectedFolderIds)
        assertEquals(999L, selected.toggleFavoriteFolder(3).folders?.single()?.mediaCount)
    }

    @Test fun coinLimitsAndFavoriteChangesAvoidExtraPaymentsAndRequests() {
        assertEquals(listOf(1), availableCoinCounts(2, 0, 10.0))
        assertTrue(availableCoinCounts(2, 1, 10.0).isEmpty())
        assertEquals(listOf(1), availableCoinCounts(1, 0, 1.9))
        assertTrue(availableCoinCounts(1, 0, 0.9).isEmpty())
        val state = VideoActionsState(folders = listOf(FavoriteChoice(1, "甲", true),
            FavoriteChoice(2, "乙", true), FavoriteChoice(3, "丙", false)), selectedFolderIds = setOf(2, 3))
        assertEquals(setOf(3L), state.favoriteDraft().added)
        assertEquals(setOf(1L), state.favoriteDraft().removed)
        val unchanged = state.copy(selectedFolderIds = setOf(1, 2)).favoriteDraft()
        assertTrue(unchanged.added.isEmpty() && unchanged.removed.isEmpty())
    }
}
