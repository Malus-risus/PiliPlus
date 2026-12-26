package com.example.piliplus.feature.browse

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyPreviewTest {
    @Test fun previewCountsLoadedChildrenAndAddsMoreRowOnlyWhenNeeded() {
        val item = BrowseParsers.reply(Json.parseToJsonElement(
            """{"rpid_str":"10","rcount":"3","reply_control":{"up_reply":true},"replies":[{"rpid_str":"11"},{"rpid_str":"12"}]}""",
        ).jsonObject, emptyMap())
        val preview = replyPreviewData(item)
        assertEquals(2, preview.children.size)
        assertEquals(3L, preview.count)
        assertTrue(preview.hasMore)
        assertTrue(preview.upReply)
        assertTrue(preview.visible)
    }

    @Test fun missingCountFallsBackToLoadedChildrenWithoutInventingMoreReplies() {
        val item = BrowseParsers.reply(Json.parseToJsonElement(
            """{"rpid_str":"10","replies":[{"rpid_str":"11"}]}""",
        ).jsonObject, emptyMap())
        val preview = replyPreviewData(item)
        assertEquals(1L, preview.count)
        assertFalse(preview.hasMore)
        assertEquals("11", BrowseParsers.reply(preview.children.single(), item.arguments).id)
    }

    @Test fun explicitZeroHidesPreviewAndLargeWireCountShowsMoreEvenWithoutChildren() {
        val zero = BrowseParsers.reply(Json.parseToJsonElement(
            """{"rpid_str":"10","rcount":0,"replies":[{"rpid_str":"11"}]}""",
        ).jsonObject, emptyMap())
        assertFalse(replyPreviewData(zero).visible)
        val countOnly = zero.copy(raw = buildJsonObject { put("count", "9007199254740993") })
        val preview = replyPreviewData(countOnly)
        assertTrue(preview.hasMore)
        assertEquals(9007199254740993L, preview.count)
    }

    @Test fun upBadgeRequiresExactOwnerAndChildAuthorIds() {
        val item = BrowseParsers.reply(Json.parseToJsonElement(
            """{"rpid_str":"10","up_mid":"9007199254740993"}""",
        ).jsonObject, emptyMap())
        assertTrue(replyPreviewIsUp(buildJsonObject { put("mid", "9007199254740993") }, item))
        assertFalse(replyPreviewIsUp(buildJsonObject { put("mid", "9007199254740992") }, item))
        assertTrue(replyPreviewIsUp(buildJsonObject {
            put("mid", "9007199254740992")
            put("member", buildJsonObject { put("is_up", true) })
        }, item))
    }

    @Test fun previewChildKeepsExactReplyIdForItsThreadTarget() {
        val item = BrowseParsers.reply(Json.parseToJsonElement(
            """{"rpid_str":"9007199254740993","rcount":1,"replies":[{"rpid_str":"9007199254740997"}]}""",
        ).jsonObject, emptyMap())
        assertEquals("9007199254740993", item.id)
        assertEquals("9007199254740997", BrowseParsers.reply(replyPreviewData(item).children.single(), item.arguments).id)
    }
}
