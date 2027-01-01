package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatShareCardTest {
    @Test fun type7KeepsCardContentAndMessageMetadataSeparateFromText() {
        val row = chat(
            """{"source":6,"id":123,"thumb":"//i.example/cover.jpg","title":"<文章>","headline":"副标题","author":"作者"}""",
            status = 1, msgSource = 9,
        )
        assertEquals("message-key", row.id)
        assertEquals(BrowseKind.Message, row.kind)
        assertEquals("", row.content)
        val card = requireNotNull(row.chatShare)
        assertEquals(ChatShareContent(6, "6", "123", null, "https://i.example/cover.jpg", "<文章>", "副标题",
            "作者", true, 1735693440L, true, true), card)
        assertEquals("作者 · 专栏", card.authorLine)

        for ((source, authorLine) in mapOf(2 to "作者 · 相簿", 5 to "作者 · 视频", 11 to "作者 · 动态", 16 to "作者")) {
            val other = requireNotNull(chat("""{"source":$source,"headline":"隐藏","author":"作者","source_desc":"番剧"}""",
                currentMid = 1L).chatShare)
            assertEquals(authorLine, other.authorLine)
            assertNull(other.headline)
            assertEquals(false, other.isOwner)
        }
        assertEquals(" · 专栏", chat("""{"source":6,"author":"","headline":""}""").chatShare?.authorLine)
        assertNull(chat("""{"source":5}""").chatShare?.authorLine)
        assertNull(chat("""{"content":"原有文本"}""", type = 1).chatShare)
        assertEquals("原有文本", chat("""{"content":"原有文本"}""", type = 1).content)
    }

    @Test fun unknownMissingAndStringSourcesStayCardsAndFailOnlyOnTap() = runBlocking {
        val fixture = Fixture { error("Unexpected request: $it") }
        for ((payload, sourceText) in listOf("""{"source":17}""" to "17", "{}" to "null", """{"source":"5"}""" to "5")) {
            val row = chat(payload)
            assertEquals(sourceText, row.chatShare?.sourceText)
            val error = runCatching { fixture.source.resolveDestination(row, 42L) }.exceptionOrNull()
            assertTrue(error is UnsupportedOperationException)
            assertEquals("unsupported source type: $sourceText", error?.message)
        }
        assertNull(chat("malformed").chatShare)
        assertEquals("系统消息", chat("malformed").content)
        assertTrue(fixture.requests.isEmpty())
    }

    @Test fun videoResolvesTheFirstPageWithBvidThumbAndRotatedDimensions() = runBlocking {
        val fixture = Fixture { request ->
            assertEquals(BiliEndpoints.ab2c, request.url.encodedPath)
            """{"code":0,"data":[{"cid":123,"dimension":{"width":1920,"height":1080,"rotate":1}},{"cid":999}]}"""
        }
        val row = chat("""{"source":5,"id":"170001","title":"Shared title","thumb":"//i.example/cover.jpg"}""")
        val (route, args) = requireNotNull(fixture.source.resolveDestination(row, 42L))
        val request = fixture.requests.single()
        assertEquals(setOf("bvid"), request.url.queryParameterNames)
        assertEquals("BV17x411w7KC", request.url.queryParameter("bvid"))
        assertEquals("video", route)
        assertEquals("170001", args["aid"])
        assertEquals("123", args["cid"])
        assertEquals("https://i.example/cover.jpg", args["cover"])
        assertEquals("1080", args["dimensionWidth"])
        assertEquals("1920", args["dimensionHeight"])
        assertEquals("true", args["isVertical"])
        assertNull(args["title"])

        val bvidOnly = chat("""{"source":5,"bvid":"BVexplicit"}""")
        assertEquals("BVexplicit", fixture.source.resolveDestination(bvidOnly, null)?.second?.get("bvid"))
        assertEquals("BVexplicit", fixture.requests.last().url.queryParameter("bvid"))
        assertNull(Fixture { """{"code":0,"data":[]}""" }.source.resolveDestination(row, null))
        val failed = Fixture { """{"code":-404,"message":"not found"}""" }
        assertEquals("ab2c error: not found", runCatching {
            failed.source.resolveDestination(row, null)
        }.exceptionOrNull()?.message)
    }

    @Test fun sharedAlbumHandsOffTheResolvedPostAndRetriesByRid() = runBlocking {
        val fixture = Fixture {
            """{"code":0,"data":{"item":{"id_str":"123","basic":{"comment_type":11,"comment_id_str":"19"}}}}"""
        }
        val source = BiliBrowseDataSource(fixture.repository, dynamicDetailOwner = "main")
        val (route, args) = requireNotNull(source.resolveDestination(chat("""{"source":2,"id":19}"""), 42L))
        assertEquals("dynamicDetail", route)
        assertEquals(mapOf("rid" to "19"), args - "detailToken")
        val request = BrowseRequest(route, args, emptyMap(), 1, emptyMap(), 42L)
        assertEquals("123", source.load(request).items.single().id)
        assertEquals(1, fixture.requests.size)
        assertEquals("123", source.load(request).items.single().id)
        assertEquals(listOf("19", "19"), fixture.requests.map { it.url.queryParameter("rid") })
    }

    @Test fun albumAndDynamicResolveDistinctKeysAndOnlyDynamicIdCanOpenAnOpus() = runBlocking {
        val fixture = Fixture { request ->
            assertEquals(BiliEndpoints.dynamicDetail, request.url.encodedPath)
            val commentType = if (request.url.queryParameter("id") == "456" ||
                request.url.queryParameter("rid") == "456") 12 else 11
            """{"code":0,"data":{"item":{"id_str":"123","basic":{"comment_type":$commentType}}}}"""
        }
        assertEquals("dynamicDetail" to mapOf("rid" to "19"),
            fixture.source.resolveDestination(chat("""{"source":2,"id":19}"""), null))
        val album = fixture.requests.single().url
        assertEquals("19", album.queryParameter("rid"))
        assertEquals("2", album.queryParameter("type"))
        assertNull(album.queryParameter("id"))

        assertEquals("dynamicDetail" to mapOf("id" to "123"),
            fixture.source.resolveDestination(chat("""{"source":11,"id":"123"}"""), null))
        val dynamic = fixture.requests.last().url
        assertEquals("123", dynamic.queryParameter("id"))
        assertNull(dynamic.queryParameter("rid"))
        assertNull(dynamic.queryParameter("type"))

        assertEquals("article" to mapOf("id" to "456", "type" to "opus"),
            fixture.source.resolveDestination(chat("""{"source":11,"id":"456"}"""), null))
        assertEquals("动态标识缺失", runCatching {
            fixture.source.resolveDestination(chat("""{"source":2,"id":"456"}"""), null)
        }.exceptionOrNull()?.message)
        assertEquals("article" to mapOf("id" to "123", "type" to "read"),
            fixture.source.resolveDestination(chat("""{"source":6,"id":123}"""), null))
        assertEquals(4, fixture.requests.size)
    }

    @Test fun pgcUsesEpisodeIdForBothWireTypesAndNeverGuessesFromUrlOrSourceDescription() = runBlocking {
        val fixture = Fixture { request ->
            assertEquals(BiliEndpoints.pgcInfo, request.url.encodedPath)
            assertEquals("12", request.url.queryParameter("ep_id"))
            assertNull(request.url.queryParameter("season_id"))
            """{"code":0,"result":{"season_id":10,"episodes":[{"ep_id":11,"cid":111,"bvid":"BV11"}],
                "section":[{"episodes":[{"ep_id":12,"cid":112,"bvid":"BV12","title":"第二话"}]}]}}"""
        }
        for (id in listOf("12", "\"12\"")) {
            val (route, args) = requireNotNull(fixture.source.resolveDestination(chat("""{"source":16,"id":$id}"""), null))
            assertEquals("video", route)
            assertEquals("pgc", args["videoType"])
            assertEquals("12", args["epId"])
            assertEquals("112", args["cid"])
            assertEquals("0", args["sectionIndex"])
        }
        assertEquals("剧集编号缺失", runCatching {
            fixture.source.resolveDestination(chat("""{"source":16,"id":"ep12","url":"https://example.com/ep12"}"""), null)
        }.exceptionOrNull()?.message)
        assertEquals(2, fixture.requests.size)
    }

    @Test fun timeUsesLocalChatDateFormat() {
        val zone = ZoneOffset.ofHours(8)
        val today = LocalDate.of(2025, 1, 2)
        val seconds = Instant.parse("2025-01-01T17:04:00Z").epochSecond
        assertEquals("01:04", chatShareTime(seconds, zone, today))
        assertEquals("昨天 01:04", chatShareTime(seconds, zone, today.plusDays(1)))
        assertEquals("2025-01-02 01:04", chatShareTime(seconds, zone, today.plusDays(2)))
        assertEquals("", chatShareTime(0L, zone, today))
    }

    private fun chat(payload: String, type: Int = 7, currentMid: Long? = 42L, status: Int = 0, msgSource: Int = 0) =
        BrowseParsers.chat(Json.parseToJsonElement("""{
            "msg_type":$type,"sender_uid":42,"msg_key":"message-key","timestamp":1735693440,
            "msg_status":$status,"msg_source":$msgSource,"content":${JsonPrimitive(payload)}
        }""") as JsonObject, currentMid)

    private class Fixture(body: (Request) -> String) {
        val requests = mutableListOf<Request>()
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body(request).toResponseBody()).build()
        }.build()
        val repository = BiliRepository(BiliApiClient(client = client))
        val source = BiliBrowseDataSource(repository)
    }
}
