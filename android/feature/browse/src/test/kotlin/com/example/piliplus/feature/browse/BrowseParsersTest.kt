package com.example.piliplus.feature.browse

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class BrowseParsersTest {
    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    @Test fun videoKeepsIdentifiersAndRemovesSearchMarkup() {
        val video = BrowseParsers.video(json("""
            {"aid":123,"bvid":"BV1234567890","title":"<em class=\"keyword\">Compose</em> &amp; Android",
             "pic":"//i0.hdslb.com/cover.jpg","owner":{"mid":42,"name":"UP"},
             "stat":{"view":12000},"cid":456}
        """))
        assertEquals("Compose & Android", video.title)
        assertEquals("video", video.destination)
        assertEquals("BV1234567890", video.arguments["bvid"])
        assertEquals("123", video.arguments["aid"])
        assertEquals("456", video.arguments["cid"])
        assertEquals("https://i0.hdslb.com/cover.jpg", video.cover)
        assertTrue(video.subtitle.contains("UP"))
    }

    @Test fun videoWithoutPlayableIdentifierDoesNotInventADestination() {
        val video = BrowseParsers.video(json("""{"title":"已失效","pic":""}"""))
        assertNull(video.destination)
        assertEquals("已失效", video.title)
    }

    @Test fun allSearchGroupsKeepTheirOwnDestinationTypes() {
        val result = BrowseParsers.searchResults(json("""
            {"result":[
              {"result_type":"video","data":[{"aid":123,"bvid":"BV1234567890","title":"视频"}]},
              {"result_type":"bili_user","data":[{"mid":42,"uname":"用户","upic":"//i0.hdslb.com/avatar.jpg"}]},
              {"result_type":"media_bangumi","data":[{"season_id":10,"title":"番剧","ep_id":11}]}
            ]}
        """), "all")
        assertEquals(listOf(BrowseKind.Video, BrowseKind.Member, BrowseKind.Season), result.map { it.kind })
        assertEquals("42", result[1].arguments["mid"])
        assertEquals("10", result[2].arguments["seasonId"])
        assertEquals("11", result[2].arguments["epid"])
    }

    @Test fun dynamicReadsOpusPicturesAndRepostedText() {
        val item = BrowseParsers.dynamic(json("""
            {"id_str":"100","modules":{
              "module_author":{"name":"UP","mid":42,"face":"//i0.hdslb.com/avatar.jpg"},
              "module_dynamic":{"major":{"opus":{"summary":{"text":"长文摘要"},"pics":[{"url":"http://i0.hdslb.com/image.jpg"}]}}}
            },"orig":{"id_str":"99","modules":{"module_dynamic":{"desc":{"text":"原动态"}}}}}
        """))
        assertEquals("UP", item.title)
        assertEquals("100", item.arguments["id"])
        assertEquals("dynamicDetail", item.destination)
        assertTrue(item.content.contains("长文摘要"))
        assertTrue(item.content.contains("原动态"))
        assertEquals(listOf("https://i0.hdslb.com/image.jpg"), item.pictures)
    }

    @Test fun replyPreservesThreadContext() {
        val item = BrowseParsers.reply(json("""
            {"rpid_str":"999","member":{"mid":"42","uname":"评论者","avatar":"//i0.hdslb.com/a.jpg"},
             "content":{"message":"回复内容","pictures":[{"img_src":"https://i0.hdslb.com/p.jpg"}]},
             "like":3,"rcount":2}
        """), mapOf("oid" to "123", "type" to "1"))
        assertEquals("回复内容", item.content)
        assertEquals("123", item.arguments["oid"])
        assertEquals("1", item.arguments["type"])
        assertEquals("999", item.arguments["root"])
        assertEquals(1, item.pictures.size)
    }

    @Test fun chatDecodesTextWithoutDisplayingTheJsonEnvelope() {
        val item = BrowseParsers.chat(json("""
            {"msg_type":1,"sender_uid":42,"msg_key":"5","content":"{\"content\":\"你好\"}"}
        """), 42L)
        assertEquals("我", item.title)
        assertEquals("你好", item.content)
        assertEquals("5", item.id)
    }

    @Test fun cursorUsesServerOffsetEvenForASparsePage() {
        val result = BrowsePaging.page(
            json("""{"has_more":true,"offset":"next-opaque-token"}"""),
            listOf(BrowseItem("a", "一条动态", kind = BrowseKind.Dynamic)),
            pageNumber = 1,
        )
        assertTrue(result.hasMore)
        assertEquals("next-opaque-token", result.cursor["offset"])
    }

    @Test fun unchangedCursorCannotKeepPaginationAlive() {
        val result = BrowsePaging.page(
            json("""{"has_more":true,"offset":"same"}"""), emptyList(), pageNumber = 2,
            previousCursor = mapOf("offset" to "same"),
        )
        assertFalse(result.hasMore)
    }

    @Test fun historyCursorPreservesBothClockAndObjectBoundary() {
        val result = BrowsePaging.page(
            json("""{"cursor":{"max":123,"view_at":1700000000,"business":"archive"},"count":100}"""),
            listOf(BrowseItem("a", "视频")), pageNumber = 1,
        )
        assertEquals("123", result.cursor["max"])
        assertEquals("1700000000", result.cursor["view_at"])
        assertEquals("archive", result.cursor["business"])
    }

    @Test fun explicitServerEndWinsOverAFullPage() {
        val result = BrowsePaging.page(
            json("""{"cursor":{"is_end":true},"has_more":true}"""),
            (1..20).map { BrowseItem(it.toString(), "视频") }, pageNumber = 1,
        )
        assertFalse(result.hasMore)
    }

    @Test fun fixedRankingCannotAccidentallyPaginate() {
        val result = BrowsePaging.page(json("""{"count":1000}"""),
            (1..100).map { BrowseItem(it.toString(), "视频") }, pageNumber = 1, paged = false)
        assertFalse(result.hasMore)
    }
}
