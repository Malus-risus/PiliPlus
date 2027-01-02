package com.example.piliplus.core.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyFilterTest {
    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject
    private fun filter(settings: String) = ReplyFilter(AppPreferences(setting = json(settings)))
    private fun ReplyFilter.blocks(row: String) = blocked(json(row))

    private val goods = """{"content":{"message":"看看 https://gaoneng.bilibili.com/tetris/123"}}"""
    private val adjacent = """{"content":{"message":"@甲@乙","atNameToMid":{"甲":"1","乙":"2"}}}"""

    @Test fun defaultsKeepMentionsAndGoods() {
        val filter = ReplyFilter(AppPreferences())
        assertFalse(filter.blocks(adjacent))
        assertFalse(filter.blocks(goods))
    }

    @Test fun blacklistMatchesNumericAndStringAuthorIds() {
        val filter = filter("""{"blackMids":[42]}""")
        assertTrue(filter.blocks("""{"mid":42,"content":{"message":"你好"}}"""))
        assertTrue(filter.blocks("""{"mid":"42","content":{"message":"你好"}}"""))
        assertFalse(filter.blocks("""{"mid":43,"content":{"message":"你好"}}"""))
    }

    @Test fun mentionThresholdCountsDistinctNames() {
        val filter = filter("""{"blockReplyAtCount":2}""")
        assertFalse(filter.blocks("""{"content":{"message":"@甲 @甲","members":[{"uname":"甲"},{"uname":"甲"}]}}"""))
        assertTrue(filter.blocks("""{"content":{"message":"@甲 @乙","members":[{"uname":"甲"},{"uname":"乙"}]}}"""))
        assertTrue(filter.blocks(adjacent))
    }

    @Test fun onlyKnownMentionsMayBeSeparatedBySpacesOrNewlinesOrAdjacent() {
        val filter = filter("""{"blockAtOnlyReply":true}""")
        assertTrue(filter.blocks("""{"content":{"message":" @甲 \n@乙 ","members":[{"uname":"甲"},{"uname":"乙"}]}}"""))
        assertTrue(filter.blocks(adjacent))
        assertFalse(filter.blocks("""{"content":{"message":"@甲@乙","atNameToMid":{"甲":"1"}}}"""))
        assertFalse(filter.blocks("""{"content":{"message":"@甲 你好","members":[{"uname":"甲"}]}}"""))
    }

    @Test fun nestedReplyRequiresAndSkipsTheReplyPrefix() {
        val filter = filter("""{"blockAtOnlyReply":true}""")
        assertTrue(filter.blocks("""{"root":1,"parent":2,"content":{"message":"回复 @乙: @甲","atNameToMid":{"甲":"1"}}}"""))
        assertFalse(filter.blocks("""{"root":1,"parent":2,"content":{"message":"@甲","atNameToMid":{"甲":"1"}}}"""))
        assertFalse(filter.blocks("""{"root":1,"parent":1,"content":{"message":"回复 @乙: @甲","atNameToMid":{"甲":"1"}}}"""))
    }

    @Test fun picturesAndEmotesExemptMentionOnlyReplies() {
        val filter = filter("""{"blockAtOnlyReply":true}""")
        assertFalse(filter.blocks("""{"content":{"message":"@甲","atNameToMid":{"甲":"1"},"pictures":[{"imgSrc":"a.jpg"}]}}"""))
        assertFalse(filter.blocks("""{"content":{"message":"@甲","atNameToMid":{"甲":"1"},"emotes":{"[笑]":{"url":"a.png"}}}}"""))
    }

    @Test fun goodsMatchByUrlPrefixOrJumpMetadata() {
        val filter = filter("""{"antiGoodsReply":true}""")
        assertTrue(filter.blocks(goods))
        assertTrue(filter.blocks("""{"content":{"message":"商品","jump_url":{"商品":{"extra":{"goods_cm_control":1}}}}}"""))
        assertFalse(filter.blocks("""{"content":{"message":"商品","jump_url":{"商品":{"extra":{"goods_cm_control":0}}}}}"""))
    }

    @Test fun selectedTextIsLiteralAndCaseSensitivityDoesNotEnterBackups() {
        assertEquals("a-b", replyFilterAddition("", "a-b"))
        assertEquals("|a\\.b\\[c\\]\\|\\\\", replyFilterAddition("old", "a.b[c]|\\"))
        val active = AppPreferences(json("""{"banWordForReply":"old|A\\.B"}"""), replyFilterCaseSensitive = true)
        val lower = """{"content":{"message":"a.b"}}"""
        assertFalse(ReplyFilter(active).blocks(lower))
        assertTrue(ReplyFilter(active).blocks("""{"content":{"message":"A.B"}}"""))
        val restored = SettingsJsonCodec.decode(SettingsJsonCodec.encode(active))
        assertTrue(ReplyFilter(restored).blocks(lower))
        assertFalse(ReplyFilter(restored).blocks("""{"content":{"message":"a+b"}}"""))
    }

    @Test fun keywordRegexIgnoresCaseAndInvalidPatternsAreDisabled() {
        val row = """{"content":{"message":"try SpAm42 ["}}"""
        assertTrue(filter("""{"banWordForReply":"spam[0-9]+"}""").blocks(row))
        assertFalse(filter("""{"banWordForReply":"["}""").blocks(row))
    }
}
