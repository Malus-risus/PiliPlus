package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.util.ArrayDeque
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BubbleTest {
    private class Fixture(vararg bodies: String) {
        private val responses = ArrayDeque(bodies.toList())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        private val session = object : NetworkSession by AnonymousSession {
            override val csrf: String = "test-csrf"
            override fun csrfFor(url: String): String = csrf
            override fun cookieHeader(url: String): String = "DedeUserID=42; SESSDATA=test-cookie"
        }
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = synchronized(responses) { responses.removeFirst() }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toByteArray(Charsets.UTF_8).toResponseBody("application/json".toMediaType())).build()
        }.build()
        val repository = BiliRepository(BiliApiClient(
            session = session,
            client = client,
            clock = { 1702204169L },
        ))
    }

    private fun json(value: String) = Json.parseToJsonElement(value).jsonObject

    private fun waitUntil(timeoutMillis: Long = 2_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        while (!condition()) {
            if (System.nanoTime() >= deadline) throw AssertionError("wait timed out")
            Thread.sleep(5)
        }
    }

    @Before fun mainDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @After fun cleanUp() { Dispatchers.resetMain() }

    @Test fun paginationParametersMatchFlutterBaselineAndForwardCursor() {
        val first = bubbleRequestParameters(123L, null, null, 1)
        assertEquals(123L, first["tribee_id"])
        assertEquals(20, first["page_size"])
        assertEquals(1, first["page_num"])
        assertEquals(333.40165, first["web_location"])
        assertEquals("""{"platform":"web","device":"pc","spmid":"333.40165"}""", first["x-bili-device-req-json"])
        assertFalse(first.containsKey("category_id"))
        assertFalse(first.containsKey("sort_type"))
        assertFalse(first.containsKey("offset"))

        val next = bubbleRequestParameters(
            123L,
            categoryId = "category-9",
            sortType = 2,
            page = 3,
            cursor = mapOf("offset" to "next-offset", "cursor" to "next-cursor"),
        )
        assertEquals("category-9", next["category_id"])
        assertEquals(2, next["sort_type"])
        assertEquals(3, next["page_num"])
        assertEquals("next-offset", next["offset"])
        assertEquals("next-cursor", next["cursor"])
    }

    @Test fun parsesHeaderTabsSortAndCardMetaFromBubbleData() {
        val page = parseBubbleResponse(json(
            """{
              "base_info":{"tribee_info":{"id":"9","title":"测试部落","sub_title":"副标题","face_url":"//i0.hdslb.com/face.jpg","jump_uri":"bilibili://tribee/9","summary":"简介"},"is_joined":true},
              "category":{"category_list":[{"id":"all","name":"全部","type":1},{"id":"c2","name":"绘画","type":2}]},
              "sort_info":{"show_sort":true,"cur_sort_type":1,"sort_items":[{"sort_type":1,"text":"最新"},{"sort_type":2,"text":"最热"}]},
              "content":{"count":"2","dyn_list":[
                {"dyn_id":"100","title":"第一条动态","meta":{"author":"甲","time_text":"刚刚","reply_count":"3","view_stat":"10"}},
                {"dyn_id":"101","title":"第二条动态"}
              ]}
            }""",
        ))
        assertEquals("测试部落", page.header.baseInfo?.tribeInfo?.title)
        assertEquals(true, page.header.baseInfo?.isJoined)
        assertEquals(listOf("全部", "绘画"), page.header.categories.map { it.name })
        assertEquals(1, page.header.sortInfo?.curSortType)
        assertEquals(listOf("最新", "最热"), page.header.sortInfo?.sortItems?.map { it.text })
        assertEquals("2", page.count)
        assertEquals(listOf("100", "101"), page.cards.map { it.dynId })
        assertEquals("第一条动态", page.cards.first().title)
        assertEquals("甲", page.cards.first().meta?.author)
        assertEquals("刚刚", page.cards.first().meta?.timeText)
        assertEquals("3", page.cards.first().meta?.replyCount)
        assertEquals("10", page.cards.first().meta?.viewStat)
        assertNull(page.cards.last().meta)
    }

    @Test fun emptyContentIsEmptyPageAndMalformedDynListFails() {
        val empty = parseBubbleResponse(json("""{"content":{"count":"0","dyn_list":[]}}"""))
        assertTrue(empty.cards.isEmpty())
        assertEquals("0", empty.count)
        assertTrue(parseBubbleResponse(json("""{"content":null}""")).cards.isEmpty())

        val malformed = runCatching { parseBubbleResponse(json("""{"content":{"dyn_list":"not-an-array"}}""")) }
        assertTrue(malformed.exceptionOrNull() is ApiException)
        val malformedEntry = runCatching { parseBubbleResponse(json("""{"content":{"dyn_list":[1]}}""")) }
        assertTrue(malformedEntry.exceptionOrNull() is ApiException)
    }

    @Test fun viewModelLoadsCardsAndAdvancesPagesUsingBaselineParameters() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"base_info":{"tribee_info":{"title":"测试部落"}},"content":{"dyn_list":[{"dyn_id":"1","title":"第一","meta":{"time_text":"刚刚"}}]}}}""",
            """{"code":0,"data":{"content":{"dyn_list":[{"dyn_id":"2","title":"第二"}]}}}""",
            """{"code":0,"data":{"content":{"dyn_list":[]}}}""",
        )
        val model = BubbleViewModel(fixture.repository, 77L)
        waitUntil { !model.state.value.loading }
        assertEquals(listOf("1"), model.state.value.cards.map { it.dynId })
        assertEquals("测试部落", model.state.value.tribeName)
        assertTrue(model.state.value.hasMore)

        model.loadMore()
        waitUntil { !model.state.value.loadingMore && model.state.value.cards.size == 2 }
        model.loadMore()
        waitUntil { !model.state.value.hasMore }

        assertEquals(3, fixture.requests.size)
        assertEquals(BiliEndpoints.bubble, fixture.requests[0].url.encodedPath)
        assertEquals("77", fixture.requests[0].url.queryParameter("tribee_id"))
        assertEquals("20", fixture.requests[0].url.queryParameter("page_size"))
        assertEquals("1", fixture.requests[0].url.queryParameter("page_num"))
        assertEquals("2", fixture.requests[1].url.queryParameter("page_num"))
        assertEquals("3", fixture.requests[2].url.queryParameter("page_num"))
        assertEquals(listOf("1", "2"), model.state.value.cards.map { it.dynId })
        assertFalse(model.state.value.loadingMore)
    }

    @Test fun viewModelKeepsEmptyStateAndExposesApiError() = runBlocking {
        val emptyFixture = Fixture("""{"code":0,"data":{"content":{"dyn_list":[]}}}""")
        val emptyModel = BubbleViewModel(emptyFixture.repository, 77L)
        waitUntil { !emptyModel.state.value.loading }
        assertTrue(emptyModel.state.value.cards.isEmpty())
        assertNull(emptyModel.state.value.error)
        assertFalse(emptyModel.state.value.hasMore)

        val errorFixture = Fixture("""{"code":-403,"message":"没有权限"}""")
        val errorModel = BubbleViewModel(errorFixture.repository, 77L)
        waitUntil { !errorModel.state.value.loading }
        assertTrue(errorModel.state.value.cards.isEmpty())
        assertEquals("没有权限", errorModel.state.value.error)
        assertFalse(errorModel.state.value.loading)
    }
}
