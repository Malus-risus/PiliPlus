package com.example.piliplus.feature.browse

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MyReplyTest {
    private fun json(source: String) = Json.parseToJsonElement(source) as JsonObject

    @Test fun savedCommentsKeepTheSourceAndExactThreadIds() {
        val id = "9007199254740993"
        val video = json("""{"id":"$id","type":"1","oid":"20"}""")
        assertEquals("video" to mapOf("aid" to "20", "rootRpId" to id), myReplyDestination(video))
        assertEquals("bilibili://comment/detail/1/20/$id/", myReplyUri(video))
        for (type in listOf(1, 11, 12, 17, 14)) {
            val row = json("""{"id":"$id","type":$type,"oid":"20","root":"42","parent":"43"}""")
            val args = mapOf("rootRpId" to "42", "secondRpId" to id)
            val target = when (type) {
                1 -> "video" to args + ("aid" to "20")
                12 -> "article" to args + mapOf("id" to "20", "type" to "read")
                11, 17 -> "dynamicDetail" to args + mapOf("rid" to "20", "type" to "2")
                else -> "replyDetail" to args + mapOf("oid" to "20", "type" to "14")
            }
            assertEquals(target, myReplyDestination(row))
            assertEquals("bilibili://comment/detail/$type/20/42/?anchor=$id", myReplyUri(row))
        }
    }

    @Test fun selectionSearchPreservesWhitespaceAndOnlyOpensSafeLinks() {
        assertNull(replySelectionTarget(""))
        val keyword = " https://example.org"
        assertEquals("searchResult", replySelectionTarget(keyword)?.route)
        assertEquals(keyword, replySelectionTarget(keyword)?.arguments?.get("keyword"))
        assertEquals("webview", replySelectionTarget(keyword.trim())?.route)
        assertEquals("123", replySelectionTarget("https://space.bilibili.com/123")?.arguments?.get("mid"))
        assertNull(replySelectionTarget("content://photos/1"))
        assertNull(replySelectionTarget("piliplus://settings"))
    }

    @Test fun gridKeepsFlutterWidthsAndLongPictureCap() {
        assertEquals(ReplyGrid(2, 152.5f), replyGrid(310f, 2, 1, 1))
        assertEquals(ReplyGrid(2, 100f), replyGrid(310f, 4, 1, 1))
        assertEquals(ReplyGrid(3, 100f), replyGrid(310f, 5, 1, 1))
        assertEquals(ReplyGrid(1, 200f), replyGrid(310f, 1, 0, 0))
        assertEquals(ReplyGrid(1, 525f, 262.5f), replyGrid(900f, 1, 800, 400))
        assertEquals(ReplyGrid(1, 80f, 40f), replyGrid(310f, 1, 80, 40))
        assertEquals(ReplyGrid(1, 120.5f, 60.25f), replyGrid(310f, 1, 120.5, 60.25))
        assertEquals(ReplyGrid(1, 150f, 390f), replyGrid(310f, 1, 300, 1200))
    }

    @Test fun importedImagesCannotReadLocalFiles() {
        for (url in listOf("file:///tmp/a", "content://photos/1", "https://user@example.org/a", "https:///a", "data:,hi")) {
            assertNull(replyImage(url))
        }
        assertEquals("https://i.example.org/a", replyImage("//i.example.org/a"))
    }

    @Test fun onlyCompleteNumericVoteTokensOpenThePoll() {
        val content = json("""{"message":"前{vote:42}后{vote:x}{vote:7","vote":{"title":"选项","id":"42"}}""")
        val spans = replySpans(content, json("{}"), false)
        assertEquals(listOf("前", "投票: 选项", "后{vote:x}{vote:7"), spans.map { it.text })
        assertEquals("vote", spans[1].target?.route)
        assertEquals("42", spans[1].target?.arguments?.get("voteId"))
        assertNull(spans.last().target)
    }

    @Test fun emotesMentionsTopicsAndWordSearchKeepTheirTargets() {
        val content = json("""{
            "message":"正文[笑]@甲#话题#关键字",
            "atNameToMid":{"甲":"123"},"topics":{"话题":{}},
            "emotes":{"[笑]":{"size":2,"webpUrl":"//i.example.org/a.webp","gifUrl":"//i.example.org/a.gif"}},
            "urls":{"关键字":{"extra":{"isWordSearch":true},"title":"搜索词","appUrlSchema":"search"}}
        }""")
        val spans = replySpans(content, json("{}"), false)
        assertEquals(listOf("正文", "[笑]", "@甲", "#话题#", "关键字"), spans.map { it.text })
        assertEquals(40, spans[1].size)
        assertEquals("https://i.example.org/a.webp", spans[1].image)
        assertEquals("123", spans[2].target?.arguments?.get("mid"))
        assertEquals("话题", spans[3].target?.arguments?.get("keyword"))
        assertNull(spans.last().target)
        val search = replySpans(content, json("{}"), true).last()
        assertEquals("搜索词", search.target?.arguments?.get("keyword"))
    }
}
