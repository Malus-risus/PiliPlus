package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import java.util.ArrayDeque
import java.util.Collections
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemberSearchTest {
    private class Fixture(vararg bodies: String) {
        private val responses = ArrayDeque(bodies.toList())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = if (request.url.encodedPath == "/x/web-interface/nav") WBI_KEYS
            else synchronized(responses) { responses.removeFirst() }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toByteArray(Charsets.UTF_8).toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val repository = BiliRepository(
            BiliApiClient(session = AnonymousSession, client = client, clock = { 1702204169L }),
        )

        fun apiRequests(): List<Request> = requests.filter { it.url.encodedPath != "/x/web-interface/nav" }
    }

    @Test
    fun videoSearchUsesBaselineArchiveEndpointAndParsesResult() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"page":{"count":61},"list":{"vlist":[{"aid":1,"bvid":"BV1","title":"猫 投稿","pic":"//i0.hdslb.com/v.jpg","length":"01:02","play":8,"video_review":2,"created":1700,"mid":42,"playback_position":50,"is_union_video":1}]}}}""",
        )
        val page = loadMemberSearchVideos(fixture.repository, 42L, 1, "猫")
        val request = fixture.apiRequests().single()
        assertEquals(BiliEndpoints.searchArchive, request.url.encodedPath)
        assertEquals("42", request.url.queryParameter("mid"))
        assertEquals("1", request.url.queryParameter("pn"))
        assertEquals("30", request.url.queryParameter("ps"))
        assertEquals("猫", request.url.queryParameter("keyword"))
        assertEquals("pubdate", request.url.queryParameter("order"))
        assertEquals("1550101", request.url.queryParameter("web_location"))
        val item = page.items.single()
        assertEquals("BV1", item.id)
        assertEquals("video", item.destination)
        assertEquals("BV1", item.arguments["bvid"])
        assertEquals("1", item.arguments["aid"])
        assertEquals(62L, item.metadata.durationSeconds)
        assertEquals(8L, item.metadata.views)
        assertEquals(2L, item.metadata.danmaku)
        assertEquals(1700L, item.metadata.pubdate)
        assertEquals("合作", item.metadata.badge)
        assertEquals(31.0, item.metadata.progressSeconds ?: -1.0, 0.0)
        assertEquals(61, page.total)
        assertTrue(page.hasMore)
    }

    @Test
    fun dynamicSearchKeepsOffsetPaginationAndStopsAtHasMoreFalse() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"has_more":true,"offset":"next-offset","total":3,"items":[{"id_str":"100","modules":{"module_author":{"name":"UP","mid":42},"module_dynamic":{"desc":{"text":"动态正文"}}}}]}}""",
            """{"code":0,"data":{"has_more":false,"offset":"end","total":3,"items":[{"id_str":"101","modules":{"module_author":{"name":"UP","mid":42},"module_dynamic":{"desc":{"text":"第二页"}}}}]}}""",
        )
        val first = loadMemberSearchDynamics(fixture.repository, 42L, 1, "猫", "")
        val firstRequest = fixture.apiRequests().single()
        assertEquals(BiliEndpoints.dynSearch, firstRequest.url.encodedPath)
        assertEquals("42", firstRequest.url.queryParameter("host_mid"))
        assertEquals("1", firstRequest.url.queryParameter("page"))
        assertEquals("", firstRequest.url.queryParameter("offset"))
        assertEquals("猫", firstRequest.url.queryParameter("keyword"))
        assertEquals(BiliRepository.DYNAMIC_FEATURES, firstRequest.url.queryParameter("features"))
        assertEquals("333.1387", firstRequest.url.queryParameter("web_location"))
        val firstItem = first.items.single()
        assertEquals("100", firstItem.id)
        assertEquals("动态正文", firstItem.content)
        assertEquals("dynamicDetail", firstItem.destination)
        assertEquals("100", firstItem.arguments["id"])
        assertEquals("next-offset", first.nextOffset)
        assertEquals(3, first.total)
        assertTrue(first.hasMore)

        val second = loadMemberSearchDynamics(fixture.repository, 42L, 2, "猫", first.nextOffset)
        val secondRequest = fixture.apiRequests().last()
        assertEquals("2", secondRequest.url.queryParameter("page"))
        assertEquals("next-offset", secondRequest.url.queryParameter("offset"))
        assertEquals("猫", secondRequest.url.queryParameter("keyword"))
        assertEquals("101", second.items.single().id)
        assertEquals("第二页", second.items.single().content)
        assertEquals("end", second.nextOffset)
        assertFalse(second.hasMore)
    }

    @Test
    fun blankKeywordFailsBeforeNetworkForBothTabs() {
        val fixture = Fixture()
        val videoError = runCatching {
            runBlocking { loadMemberSearchVideos(fixture.repository, 42L, 1, "   ") }
        }.exceptionOrNull()
        val dynamicError = runCatching {
            runBlocking { loadMemberSearchDynamics(fixture.repository, 42L, 1, "\t") }
        }.exceptionOrNull()
        assertTrue(videoError is IllegalArgumentException)
        assertTrue(dynamicError is IllegalArgumentException)
        assertEquals("搜索关键词不能为空", videoError?.message)
        assertEquals("搜索关键词不能为空", dynamicError?.message)
        assertTrue(fixture.requests.isEmpty())
    }

    @Test
    fun spaceSearchUsesThePostDispatcherAndKeepsTheMemberSeparateFromTheViewer() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"total":3,"offset":"more","has_more":true,"items":[
              {"id_str":"11","type":"DYNAMIC_TYPE_LIVE","modules":{"module_dynamic":{"major":{"live":{"id":33}}}}},
              {"id_str":"12","type":"DYNAMIC_TYPE_ARTICLE"}
            ]}}""",
            """{"code":0,"data":{"total":3,"offset":"more","has_more":true,"items":[{"id_str":"11"}]}}""",
        )
        val source = BiliBrowseDataSource(fixture.repository)
        val request = BrowseRequest("memberSearch", mapOf("mid" to "42"), mapOf("keyword" to "查询"),
            1, emptyMap(), 7L)
        val page = source.load(request)
        assertEquals("42", fixture.apiRequests().single().url.queryParameter("host_mid"))
        assertEquals(3, page.totalResults)
        assertTrue(page.retainDuplicates && page.hasMore)
        assertEquals("liveRoom" to mapOf("roomId" to "33"), source.resolveDestination(page.items.first(), 7))
        assertEquals("article" to mapOf("type" to "opus", "id" to "12"), source.resolveDestination(page.items.last(), 7))
        val next = source.load(request.copy(page = 2, cursor = page.cursor))
        assertEquals("more", fixture.apiRequests().last().url.queryParameter("offset"))
        assertFalse(next.hasMore)
    }

    private companion object {
        const val WBI_KEYS = """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
    }
}


