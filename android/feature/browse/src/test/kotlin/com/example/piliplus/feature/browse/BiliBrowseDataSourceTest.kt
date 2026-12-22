package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.util.ArrayDeque
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BiliBrowseDataSourceTest {
    private class Fixture(vararg bodies: String) {
        private val responses = ArrayDeque(bodies.toList())
        val requests = mutableListOf<Request>()
        val recommendSession = object : NetworkSession by AnonymousSession {}
        private val session = object : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession =
                if (url.toHttpUrl().encodedPath.startsWith("/x/web-interface/popular/"))
                    recommendSession else AnonymousSession
        }
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = if (request.url.encodedPath == "/x/web-interface/nav") WBI_KEYS
                else responses.removeFirst()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val source = BiliBrowseDataSource(BiliRepository(BiliApiClient(
            session = session, client = client, clock = { 1702204169L },
        )))

        fun readerRequests() = requests.filter { it.url.encodedPath != "/x/web-interface/nav" }
    }

    private fun request(route: String, page: Int = 1, number: String? = null) = BrowseRequest(
        route, emptyMap(), number?.let { mapOf("number" to it) }.orEmpty(), page, emptyMap(), null,
    )

    @Test fun preciousRetainsTheOriginalSignedRequestAccountAndPlaylistMetadata() = runBlocking {
        // Flutter video.dart popularPrecious: page_size=100, page, web_location=333.934.
        val fixture = Fixture("""{"code":0,"data":{"media_id":12345678901,"list":[$VIDEO]}}""")
        val page = fixture.source.load(request("popularPrecious", page = 3))
        val sent = fixture.readerRequests().single()
        assertEquals("/x/web-interface/popular/precious", sent.url.encodedPath)
        assertEquals("100", sent.url.queryParameter("page_size"))
        assertEquals("3", sent.url.queryParameter("page"))
        assertEquals("333.934", sent.url.queryParameter("web_location"))
        assertNotNull(sent.url.queryParameter("w_rid"))
        assertEquals("1702204169", sent.url.queryParameter("wts"))
        assertEquals(PC_USER_AGENT, sent.header("User-Agent"))
        assertEquals("https://www.bilibili.com", sent.header("Origin"))
        assertEquals("https://www.bilibili.com/v/popular/history", sent.header("Referer"))
        assertSame(fixture.recommendSession, sent.tag(NetworkSession::class.java))
        assertEquals(JsonPrimitive(12345678901L), page.header!!.raw["media_id"])
        assertEquals("BV1", page.items.single().arguments["bvid"])
        assertEquals(JsonPrimitive(42), page.items.single().raw["duration"])
        assertFalse(page.hasMore)
    }

    @Test fun weeklyKeepsTheFirstEditionSelectionAndRefreshDoesNotSwitchToANewEdition() = runBlocking {
        // PopularSeriesController loads editions once, selects first.number and retains selection.
        val fixture = Fixture(
            """{"code":0,"data":{"list":[{"number":31,"name":"第31期"},{"number":30,"name":"第30期"}]}}""",
            weeklyBody(31), weeklyBody(30), weeklyBody(30),
        )
        val first = fixture.source.load(request("/popularSeries"))
        val selected = fixture.source.load(request("popularWeekly", number = "30"))
        val refreshed = fixture.source.load(request("popularWeekly"))
        val sent = fixture.readerRequests()
        assertEquals(listOf(
            "/x/web-interface/popular/series/list", "/x/web-interface/popular/series/one",
            "/x/web-interface/popular/series/one", "/x/web-interface/popular/series/one",
        ), sent.map { it.url.encodedPath })
        assertEquals(listOf(null, "31", "30", "30"), sent.map { it.url.queryParameter("number") })
        assertEquals("https://www.bilibili.com/v/popular/weekly", sent.first().header("Referer"))
        assertEquals("https://www.bilibili.com/v/popular/weekly?num=31", sent[1].header("Referer"))
        assertEquals("https://www.bilibili.com/v/popular/weekly?num=30", sent.last().header("Referer"))
        sent.forEach {
            assertEquals("333.934", it.url.queryParameter("web_location"))
            assertNotNull(it.url.queryParameter("w_rid"))
            assertEquals(PC_USER_AGENT, it.header("User-Agent"))
            assertSame(fixture.recommendSession, it.tag(NetworkSession::class.java))
        }
        val firstHeader = requireNotNull(first.header)
        assertEquals("每周必看31", firstHeader.title)
        assertEquals("第31期", firstHeader.subtitle)
        assertEquals("每周五更新", firstHeader.content)
        assertEquals(JsonPrimitive(3100), firstHeader.raw.obj("config")["media_id"])
        assertEquals(2, firstHeader.raw.list("series_list").size)
        assertEquals("30", selected.header!!.arguments["number"])
        assertEquals("30", refreshed.header!!.arguments["number"])
        assertFalse(first.hasMore)
    }

    @Test fun emptyOrNullEditionsDoNotInventANumberAndReloadRetriesTheList() = runBlocking {
        // Flutter _getSeriesList returns Success(null), and onReload retries a missing/empty list.
        for (emptyData in listOf("""{"list":[]}""", "null")) {
            val fixture = Fixture(
                """{"code":0,"data":$emptyData}""",
                """{"code":0,"data":{"list":[{"number":31,"name":"第31期"}]}}""",
                weeklyBody(31),
            )
            assertTrue(fixture.source.load(request("popularWeekly")).items.isEmpty())
            val reloaded = fixture.source.load(request("popularWeekly"))
            assertEquals("31", reloaded.header!!.arguments["number"])
            assertEquals(2, fixture.readerRequests().count {
                it.url.encodedPath == "/x/web-interface/popular/series/list"
            })
        }
    }

    @Test fun malformedEditionNumberDoesNotBecomeASuccessfulEmptyPageOrAFallback() = runBlocking {
        for (edition in listOf("""{"name":"缺少期数"}""", """{"number":"31"}""", """{"number":31.5}""")) {
            val fixture = Fixture("""{"code":0,"data":{"list":[$edition]}}""")
            val failure = runCatching { fixture.source.load(request("popularWeekly")) }.exceptionOrNull()
            assertTrue(failure is ApiException)
            assertEquals(1, fixture.readerRequests().size)
            assertEquals("/x/web-interface/popular/series/list", fixture.readerRequests().single().url.encodedPath)
        }
    }

    @Test fun sourceApiErrorsKeepTheirMessageAndPayload() = runBlocking {
        val fixture = Fixture("""{"code":-403,"message":"原始错误文字","data":null}""")
        val failure = runCatching { fixture.source.load(request("popularPrecious")) }.exceptionOrNull()
        assertTrue(failure is ApiException)
        failure as ApiException
        assertEquals(-403, failure.code)
        assertEquals("原始错误文字", failure.message)
        assertEquals(JsonPrimitive(-403), failure.payload!!["code"])
    }

    @Test fun malformedRequiredDataOrListCannotBecomeAnEmptySuccess() = runBlocking {
        for (data in listOf(
            "null", """{"list":"invalid"}""", """{"list":[null]}""",
            """{"media_id":"123","list":[]}""", """{"list":[{"aid":1}]}""",
        )) {
            val fixture = Fixture("""{"code":0,"data":$data}""")
            val failure = runCatching { fixture.source.load(request("popularPrecious")) }.exceptionOrNull()
            assertTrue(failure is ApiException)
        }
    }

    @Test fun unimplementedRoutesFailWithoutNetworkRequestsOrAdvertisedMutations() = runBlocking {
        val fixture = Fixture()
        val failure = runCatching { fixture.source.load(request("home")) }.exceptionOrNull()
        assertTrue(failure is UnsupportedOperationException)
        assertTrue(fixture.requests.isEmpty())
        assertTrue(fixture.source.capabilities.isEmpty())
    }

    private companion object {
        const val PC_USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) " +
            "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.2 Safari/605.1.15"
        const val VIDEO = """{"aid":1,"bvid":"BV1","cid":2,"title":"真实视频","pic":"https://example.com/cover.jpg","duration":42,"owner":{"mid":3,"name":"UP"},"stat":{"view":100,"like":5}}"""
        const val WBI_KEYS = """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
        fun weeklyBody(number: Int) =
            """{"code":0,"data":{"config":{"name":"每周必看$number","label":"第${number}期","media_id":${number * 100}},"reminder":"每周五更新","list":[$VIDEO]}}"""
    }
}
