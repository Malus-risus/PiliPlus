package com.example.piliplus.feature.tools

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SponsorBlockClientTest {
    private lateinit var server: MockWebServer
    private val bvid = "BV17x411w7KC"
    private val userId = "a".repeat(32)

    @Before fun startServer() { server = MockWebServer(); server.start() }
    @After fun closeServer() = server.close()
    private fun client(debug: Boolean = false) = SponsorBlockClient(server.url("/").toString(), "1.2.3", debug)
    private fun reply(body: String = "", status: Int = 200) = MockResponse.Builder().code(status).body(body).build()

    @Test fun segmentsRetainServerOrderCidAndRoundedMilliseconds() = runBlocking {
        server.enqueue(reply("""[
            {"UUID":"later","segment":[3,4],"category":"intro","actionType":"skip","cid":"42","votes":2,"videoDuration":10.125},
            {"UUID":"point","segment":[0.0015,0.0024],"category":"poi_highlight","actionType":"poi"}
        ]"""))
        val segments = client().getSkipSegments(bvid, 42)
        assertEquals(listOf("later", "point"), segments.map { it.uuid })
        assertEquals(3_000L, segments[0].startMs)
        assertEquals(4_000L, segments[0].endMs)
        assertEquals(10_125.0, segments[0].videoDurationMs!!, 0.0)
        assertEquals("42", segments[0].cid)
        assertEquals(2, segments[0].votes)
        assertEquals(2L, segments[1].startMs)
        assertEquals(2L, segments[1].endMs)
        assertTrue(segments[0].contains(3_000))
        assertFalse(segments[0].contains(4_000))
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("GET /api/skipSegments?videoID=$bvid&cid=42 HTTP/1.1", request.requestLine)
        assertEquals("PiliPlus", request.headers["Origin"])
        assertEquals("1.2.3", request.headers["x-ext-version"])
        assertEquals("Dart/3.6 (dart:io)", request.headers["User-Agent"])
        assertNull(request.headers["Cookie"])
    }

    @Test fun submissionsUseSecondsAndTheBilibiliSpecificStringCid() = runBlocking {
        server.enqueue(reply("[]"))
        client().submit(bvid, 42, userId, 12_345, listOf(SponsorSubmission(1_250, 2_500, "sponsor", "mute")))
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST /api/skipSegments HTTP/1.1", request.requestLine)
        val body = JSONObject(request.body!!.utf8())
        assertEquals(bvid, body.getString("videoID"))
        assertEquals("42", body.get("cid"))
        assertEquals(userId, body.getString("userID"))
        assertEquals("PiliPlus/1.2.3", body.getString("userAgent"))
        assertEquals(12.345, body.getDouble("videoDuration"), 0.0)
        val segment = body.getJSONArray("segments").getJSONObject(0)
        assertEquals(1.25, segment.getJSONArray("segment").getDouble(0), 0.0)
        assertEquals(2.5, segment.getJSONArray("segment").getDouble(1), 0.0)
        assertEquals("mute", segment.getString("actionType"))
    }

    @Test fun invalidSubmissionsAreRejectedBeforeSendingAndPoiAllowsAPoint() = runBlocking {
        val invalid = listOf(
            SponsorSubmission(-1, 1, "sponsor", "skip"), SponsorSubmission(2, 1, "sponsor", "skip"),
            SponsorSubmission(0, 10_001, "sponsor", "skip"), SponsorSubmission(0, 1, "unknown", "skip"),
            SponsorSubmission(0, 1, "jumpscare", "skip"), SponsorSubmission(0, 1, "exclusive_access", "mute"),
        )
        for (segment in invalid) assertTrue(runCatching { client().submit(bvid, 42, userId, 10_000, listOf(segment)) }.isFailure)
        assertEquals(0, server.requestCount)
        server.enqueue(reply("[]"))
        assertTrue(client().submit(bvid, 42, userId, 10_000, listOf(SponsorSubmission(100, 100, "poi_highlight", "poi"))).isEmpty())
        assertEquals(1, server.requestCount)
    }

    @Test fun votesStayInTheQueryWhileViewedNotificationsUseJson() = runBlocking {
        server.enqueue(reply()); server.enqueue(reply()); server.enqueue(reply())
        val client = client()
        client.vote("segment", userId, type = 1)
        client.vote("segment", userId, category = "intro")
        client.viewed("segment")
        assertEquals("POST /api/voteOnSponsorTime?UUID=segment&userID=$userId&type=1 HTTP/1.1", server.takeRequest(5, TimeUnit.SECONDS)!!.requestLine)
        assertEquals("POST /api/voteOnSponsorTime?UUID=segment&userID=$userId&category=intro HTTP/1.1", server.takeRequest(5, TimeUnit.SECONDS)!!.requestLine)
        val viewed = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST /api/viewedVideoSponsorTime HTTP/1.1", viewed.requestLine)
        assertEquals("segment", JSONObject(viewed.body!!.utf8()).getString("UUID"))
        assertTrue(runCatching { client.vote("segment", userId) }.isFailure)
        assertTrue(runCatching { client.vote("segment", userId, type = 1, category = "intro") }.isFailure)
        assertTrue(runCatching { client.vote("segment", userId, type = 99) }.isFailure)
        assertEquals(3, server.requestCount)
    }

    @Test fun userStatsEncodeValuesAsAJsonArrayAndPortBindingsUseTheirOwnFields() = runBlocking {
        server.enqueue(reply("""{"viewCount":2,"minutesSaved":1.5,"segmentCount":3}"""))
        server.enqueue(reply("""{"bvID":"BV17x411w7KC","cid":"42","ytbID":"youtube-id","UUID":"binding","votes":4}"""))
        server.enqueue(reply("""{"UUID":"new-binding"}"""))
        val client = client()
        assertEquals(3, client.userInfo(userId).getInt("segmentCount"))
        val info = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertTrue(info.requestLine.contains("values=%5B%22viewCount%22%2C%22minutesSaved%22%2C%22segmentCount%22%5D"))
        assertEquals(PortVideo(bvid, "42", "youtube-id", "binding", 4), client.getPortVideo(bvid, 42))
        assertEquals("GET /api/portVideo?videoID=$bvid&cid=42 HTTP/1.1", server.takeRequest(5, TimeUnit.SECONDS)!!.requestLine)
        assertEquals("new-binding", client.postPortVideo(bvid, 42, userId, "youtube-id", 12_345))
        val body = JSONObject(server.takeRequest(5, TimeUnit.SECONDS)!!.body!!.utf8())
        assertEquals(bvid, body.getString("bvID"))
        assertEquals("42", body.get("cid"))
        assertEquals("youtube-id", body.getString("ytbID"))
        assertEquals(12, body.getInt("biliDuration"))
        assertFalse(body.has("videoID"))
    }

    @Test fun redirectsAndDebugHeadersKeepTheNoAccountContract() = runBlocking {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/ready-redirect"))
            .addHeader("Set-Cookie", "SESSDATA=must-not-be-reused; Path=/").build())
        server.enqueue(reply())
        client(debug = true).ready()
        repeat(2) {
            val request = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertNull(request.headers["Origin"])
            assertNull(request.headers["x-ext-version"])
            assertNull(request.headers["Cookie"])
        }
    }

    @Test fun malformedSuccessfulDataAndInvalidRangeNumbersDoNotBecomeSuccess() = runBlocking {
        server.enqueue(reply("{}"))
        assertTrue(runCatching { client().getSkipSegments(bvid, 42) }.exceptionOrNull()!!.message.orEmpty().startsWith("意料之外的响应"))
        for (range in listOf("[-1,2]", "[2,1]", "[1]", "[0,1e20]", "[\"0.25\",1]")) {
            server.enqueue(reply("""[{"UUID":"bad","segment":$range,"category":"sponsor"}]"""))
            assertTrue(range, runCatching { client().getSkipSegments(bvid, 42) }.isFailure)
        }
        server.enqueue(reply(status = 204))
        assertTrue(runCatching { client().ready() }.isFailure)
    }

    @Test fun errorMessagesPreserveStatusMappingsAndShortServerExplanations() {
        val messages = mapOf(400 to "参数错误", 403 to "被自动审核机制拒绝", 404 to "未找到数据", 409 to "重复提交", 429 to "提交太快（触发速率控制）", 500 to "服务器无法获取信息")
        messages.forEach { (code, message) ->
            assertEquals(message, sponsorBlockError(ToolHttpResponse(code, "")))
            assertEquals("$message：details", sponsorBlockError(ToolHttpResponse(code, "details")))
            assertEquals(message, sponsorBlockError(ToolHttpResponse(code, "x".repeat(200))))
        }
        assertTrue(sponsorBlockError(ToolHttpResponse(200, "x".repeat(200))).endsWith("x".repeat(200)))
        assertEquals("意料之外的响应：", sponsorBlockError(ToolHttpResponse(200, "")))
        assertEquals("Service Unavailable", sponsorBlockError(ToolHttpResponse(503, "", "Service Unavailable")))
    }

    @Test fun videoAndTimestampValidationNeverSendsBadRequests() = runBlocking {
        for ((bv, cid) in listOf("av1" to 42L, bvid to 0L, bvid to -1L)) {
            assertTrue(runCatching { client().getSkipSegments(bv, cid) }.isFailure)
        }
        for (time in listOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0, 1e20)) {
            assertTrue(runCatching { SponsorBlockClient.milliseconds(time) }.isFailure)
        }
        assertEquals(0, server.requestCount)
        assertEquals(1L, SponsorBlockClient.milliseconds(0.0005))
    }
}
