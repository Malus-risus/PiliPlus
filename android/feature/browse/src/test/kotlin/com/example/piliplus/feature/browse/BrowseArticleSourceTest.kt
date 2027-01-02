package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.core.network.WbiSigner
import java.io.IOException
import java.util.concurrent.TimeUnit.SECONDS
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BrowseArticleSourceTest {
    private lateinit var server: MockWebServer

    @Before fun startServer() {
        server = MockWebServer().apply { start() }
    }

    @After fun closeServer() = server.close()

    @Test fun initialReadProbesAnonymouslyAndUsesOnlyTheFirstLocation() = runBlocking {
        server.enqueue(MockResponse.Builder().code(302)
            .addHeader("Location", "../../opus/$OPUS_ID").addHeader("Location", "/opus/99")
            .addHeader("Set-Cookie", "probe=anonymous").build())
        enqueueKeys()
        enqueueData(opusData(
            """,{"module_type":"MODULE_TYPE_STAT","module_stat":{"like":{"count":3,"status":"STATE_LIKE"}}}""",
        ))

        val page = source().load(42, "read")

        assertEquals(OPUS_ID, page.resolvedId)
        assertEquals("opus", page.resolvedType)
        assertEquals(COMMENT_ID, page.commentId)
        assertEquals(17, page.commentType)
        assertEquals("文章标题", page.title)
        assertEquals("作者", page.author?.name)
        assertEquals(JsonPrimitive("原始作者字段"), page.author?.raw?.get("extra"))
        assertEquals(JsonPrimitive("原始段落"), page.opus?.paragraphs?.single()?.jsonObject?.get("marker"))
        assertEquals(ArticleStatCount(3L, true), page.stats?.like)
        assertNotNull(page.stats)
        assertNull(page.viewInfo)
        assertNull(page.read)
        assertHead()
        assertNav()
        assertSignedOpus()
        assertEquals(3, server.requestCount)
    }

    @Test fun directOpusFallbackLoadsReadWithoutProbingAndRetainsViewBodyAndCover() = runBlocking {
        enqueueKeys()
        enqueueData("""{"fallback":{"id":"42"},"item":{"basic":{"comment_id_str":"99","comment_type":17}}}""")
        enqueueData(READ_DATA)
        enqueueData("""{"title":"统计标题","origin_image_urls":["//example.invalid/info.jpg"],
            "favorite":true,"stats":{"reply":0,"share":4,"like":1,"favorite":7}}""")

        val page = source().load(OPUS_ID, "opus") { content -> assertNull(content.title) }

        assertEquals(42L, page.resolvedId)
        assertEquals("read", page.resolvedType)
        assertEquals(42L, page.commentId)
        assertEquals(12, page.commentType)
        assertEquals("正文标题", page.read?.title)
        assertEquals("<p>原始正文</p>", page.read?.content)
        assertEquals(JsonPrimitive("原始操作"), page.read?.ops?.single()?.jsonObject?.get("insert"))
        assertEquals(JsonPrimitive("内嵌段落"), page.read?.paragraphs?.single()?.jsonObject?.get("marker"))
        assertEquals("旧作者", page.author?.name)
        assertEquals("//example.invalid/view.jpg", page.cover)
        assertEquals("统计标题", page.title)
        assertEquals(JsonPrimitive("统计标题"), page.messageShare { error("Cover already present") }.second["headline"])
        assertNotNull(page.stats)
        assertEquals(OpusArticleStat(ArticleStatCount(0L, null), ArticleStatCount(4L, null),
            ArticleStatCount(1L, true), ArticleStatCount(7L, true)), page.stats)
        assertNull(page.opus)
        assertNav()
        assertSignedOpus()
        assertSignedRead()
        assertSignedInfo(42)
        assertEquals(4, server.requestCount)
    }

    @Test fun opusWithoutStatUsesCommentIdAndKeepsBlockedBodyOnMissingViewInfoStats() = runBlocking {
        enqueueKeys()
        enqueueData("""{"item":{"basic":{"comment_id_str":"$COMMENT_ID","comment_type":12},"modules":[
            {"module_type":"MODULE_TYPE_BLOCKED","module_blocked":{"blocked_type":1,"title":"暂不可见"}}
        ]}}""")
        enqueueData("""{"title":"降级标题","origin_image_urls":["//example.invalid/fallback.jpg"]}""")

        val page = source().load(OPUS_ID, "opus")

        assertEquals(COMMENT_ID, page.commentId)
        assertEquals(12, page.commentType)
        assertEquals("暂不可见", page.opus?.blocked?.get("title")?.jsonPrimitive?.content)
        assertNull(page.opus?.paragraphs)
        assertEquals("降级标题", page.title)
        assertEquals("//example.invalid/fallback.jpg", page.cover)
        assertNotNull(page.stats)
        assertEquals(ArticleStatCount(null, false), page.stats?.like)
        assertNav()
        assertSignedOpus()
        assertSignedInfo(COMMENT_ID)
        assertEquals(3, server.requestCount)
    }

    @Test fun readKeepsContentWhenHeadAndOptionalViewInfoFail() = runBlocking {
        server.enqueue(MockResponse.Builder().code(404).addHeader("Location", "/opus/99").build())
        enqueueKeys()
        enqueueData(READ_DATA)
        server.enqueue(MockResponse.Builder().body("""{"code":-404,"message":"统计不可用"}""").build())

        val page = source().load(42, "read") { content ->
            assertEquals("<p>原始正文</p>", content.read?.content)
            assertEquals(3, server.requestCount)
        }

        assertEquals("read", page.resolvedType)
        assertEquals("<p>原始正文</p>", page.read?.content)
        assertNull(page.title)
        assertNull(page.viewInfo)
        assertNull(page.stats)
        assertHead()
        assertNav()
        assertSignedRead()
        assertSignedInfo(42)
        assertEquals(4, server.requestCount)
    }

    @Test fun explicitCoverLookupUsesSameQueryEvenWithActionBarDisabled() = runBlocking {
        enqueueKeys()
        enqueueData(opusData())
        enqueueData("""{"origin_image_urls":["//example.invalid/click.jpg"]}""")
        val source = source(showActionBar = false)

        val page = source.load(OPUS_ID, "opus")
        assertEquals(2, server.requestCount)
        assertNull(page.cover)
        assertEquals("//example.invalid/click.jpg", source.loadViewInfo(page.commentId).cover)
        assertNav()
        assertSignedOpus()
        assertSignedInfo(COMMENT_ID)
        assertEquals(3, server.requestCount)
    }

    @Test fun contentFailureIsReturnedWithoutAnInfoRequestOrFallback() = runBlocking {
        enqueueKeys()
        server.enqueue(MockResponse.Builder().body("""{"code":-403,"message":"正文不可用"}""").build())

        val failure = runCatching { source().load(OPUS_ID, "opus") }.exceptionOrNull() as ApiException

        assertEquals(-403, failure.code)
        assertEquals("正文不可用", failure.message)
        assertNav()
        assertSignedOpus()
        assertEquals(2, server.requestCount)
    }

    @Test fun cancellingTheHeadCancelsTransportAndPreventsLoadingContent() = runBlocking {
        server.enqueue(MockResponse.Builder().headersDelay(5, SECONDS).build())
        val cancelled = CompletableDeferred<String>()
        val source = source(cancelled = cancelled)
        val pending = async(Dispatchers.IO) { source.load(42, "read") }
        assertHead()
        withTimeout(3000) {
            pending.cancelAndJoin()
            assertEquals("/read/cv42/", cancelled.await())
        }
        assertEquals(1, server.requestCount)
    }

    @Test fun optionalViewInfoCancellationPropagatesToCallerAndTransport() = runBlocking {
        enqueueKeys()
        enqueueData(opusData())
        server.enqueue(MockResponse.Builder().headersDelay(5, SECONDS).body("""{"code":0,"data":{}}""").build())
        val cancelled = CompletableDeferred<String>()
        val source = source(cancelled = cancelled)
        val completed = CompletableDeferred<Boolean>()
        val pending = async(Dispatchers.IO) {
            try {
                source.load(OPUS_ID, "opus")
                completed.complete(true)
            } finally {
                if (!completed.isCompleted) completed.complete(false)
            }
        }
        assertNav()
        assertSignedOpus()
        assertSignedInfo(COMMENT_ID)
        withTimeout(3000) {
            pending.cancelAndJoin()
            assertFalse(completed.await())
            assertEquals("/x/article/viewinfo", cancelled.await())
        }
        assertEquals(3, server.requestCount)
    }

    @Test fun readFavoriteUsesCommentIdInAddAndDeleteForms() = runBlocking {
        val source = source()
        val page = BrowseArticlePage(42, "read", COMMENT_ID, 12)
        for ((favorite, action) in listOf(true to "add", false to "del")) {
            enqueueData("null")
            source.setFavorite(page, favorite)

            val request = takeRequest("POST", "/x/article/favorites/$action")
            assertForm(request, "id=$COMMENT_ID&csrf=main-csrf")
            assertArticleAccount(request)
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun opusFavoriteUsesResolvedIdAndNumericCommunityAction() = runBlocking {
        val source = source()
        val page = BrowseArticlePage(OPUS_ID, "opus", COMMENT_ID, 17)
        for ((favorite, action) in listOf(true to 3, false to 4)) {
            enqueueData("null")
            source.setFavorite(page, favorite)

            val request = takeRequest("POST", "/x/community/cosmo/interface/simple_action")
            assertActionJson(request, """{"entity":{"object_id_str":"$OPUS_ID","type":{"biz":2}},"action":$action}""")
            assertArticleAccount(request)
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun likeUsesOpusIdAndUnlikeUsesReadDynamicId() = runBlocking {
        val source = source()
        val opus = parseOpusArticleDetail(Json.parseToJsonElement(opusData()).jsonObject)
        val readId = "9007199254740997"
        val read = parseReadArticleDetail(Json.parseToJsonElement("""{"dyn_id_str":"$readId"}""").jsonObject)
        val opusPage = BrowseArticlePage(42, "opus", COMMENT_ID, 17, opus = opus, read = read)
        val readPage = BrowseArticlePage(42, "read", COMMENT_ID, 12, read = read)
        enqueueData("null")
        enqueueData("null")

        source.setLike(opusPage, liked = true)
        source.setLike(readPage, liked = false)

        for ((id, up) in listOf(OPUS_ID.toString() to 1, readId to 2)) {
            val request = takeRequest("POST", "/x/dynamic/feed/dyn/thumb")
            assertActionJson(request, """{"dyn_id_str":"$id","up":$up,"spmid":"333.1365.0.0"}""")
            assertArticleAccount(request, referer = "https://t.bilibili.com")
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun missingDynamicIdIsSentAsNullAndServerErrorReachesCaller() = runBlocking {
        val page = BrowseArticlePage(42, "read", COMMENT_ID, 12)
        server.enqueue(MockResponse.Builder().body("""{"code":-400,"message":"动态标识无效"}""").build())

        val failure = runCatching { source().setLike(page, liked = true) }.exceptionOrNull() as ApiException

        assertEquals(-400, failure.code)
        assertEquals("动态标识无效", failure.message)
        val request = takeRequest("POST", "/x/dynamic/feed/dyn/thumb")
        assertActionJson(request, """{"dyn_id_str":null,"up":1,"spmid":"333.1365.0.0"}""")
        assertArticleAccount(request, referer = "https://t.bilibili.com")
        assertEquals(1, server.requestCount)
    }

    @Test fun historyUsesTheProvidedClientOnlyWhenAvailable() = runBlocking {
        source().reportHistory(COMMENT_ID)
        var history: BiliApiClient? = null
        val source = source(historyApi = { history })
        source.reportHistory(COMMENT_ID)
        assertEquals(0, server.requestCount)

        history = api(role = "heartbeat", mid = 84)
        enqueueData("null")
        source.reportHistory(COMMENT_ID)

        val request = takeRequest("POST", "/x/v2/history/report")
        assertForm(request, "aid=$COMMENT_ID&type=5&csrf=heartbeat-csrf")
        assertEquals("DedeUserID=84; SESSDATA=heartbeat", request.headers["Cookie"])
        assertEquals("84", request.headers["x-bili-mid"])
        assertEquals("https://www.bilibili.com", request.headers["Referer"])
        assertEquals(1, server.requestCount)
    }

    private fun assertForm(request: RecordedRequest, fields: String) {
        assertNull(request.url.encodedQuery)
        assertEquals("application/x-www-form-urlencoded", request.headers["Content-Type"])
        assertEquals(fields, request.body!!.utf8())
    }

    private fun assertActionJson(request: RecordedRequest, body: String) {
        assertEquals("csrf=main-csrf", request.url.encodedQuery)
        assertEquals("application/json; charset=utf-8", request.headers["Content-Type"])
        assertEquals(Json.parseToJsonElement(body), Json.parseToJsonElement(request.body!!.utf8()))
    }

    private fun assertArticleAccount(request: RecordedRequest, referer: String = "https://www.bilibili.com") {
        assertEquals("DedeUserID=42; SESSDATA=main", request.headers["Cookie"])
        assertEquals("42", request.headers["x-bili-mid"])
        assertEquals(referer, request.headers["Referer"])
        assertNull(request.headers["Origin"])
    }

    private fun source(
        showActionBar: Boolean = true,
        cancelled: CompletableDeferred<String>? = null,
        historyApi: (() -> BiliApiClient?)? = null,
    ) = BrowseArticleSource(BiliRepository(api(cancelled = cancelled)), showDynActionBar = { showActionBar }, historyApi = historyApi)

    private fun api(
        role: String = "main",
        mid: Long = 42,
        cancelled: CompletableDeferred<String>? = null,
    ): BiliApiClient {
        val client = OkHttpClient.Builder().callTimeout(8, SECONDS).addInterceptor { chain ->
            val request = chain.request()
            val local = server.url(request.url.encodedPath).newBuilder().encodedQuery(request.url.encodedQuery).build()
            chain.proceed(request.newBuilder().url(local).build())
        }.eventListener(object : EventListener() {
            override fun callFailed(call: Call, ioe: IOException) {
                if (call.isCanceled()) cancelled?.complete(call.request().url.encodedPath)
            }
        }).build()
        val session = object : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession = this
            override fun cookieHeader(url: String) = "DedeUserID=$mid; SESSDATA=$role"
            override fun csrfFor(url: String) = "$role-csrf"
        }
        return BiliApiClient(session = session, client = client, clock = { CLOCK })
    }

    private fun assertHead() {
        val request = takeRequest("HEAD", "/read/cv42/")
        assertNull(request.url.encodedQuery)
        assertNull(request.headers["Cookie"])
        assertNull(request.headers["x-bili-mid"])
        assertEquals("Dart/3.6 (dart:io)", request.headers["User-Agent"])
    }

    private fun assertNav() {
        takeRequest("GET", "/x/web-interface/nav")
    }

    private fun assertSignedOpus() = assertSigned("/x/polymer/web-dynamic/v1/opus/detail", mapOf(
        "timezone_offset" to "-480", "features" to OPUS_FEATURES, "id" to OPUS_ID.toString(),
    ))

    private fun assertSignedRead() = assertSigned("/x/article/view", mapOf(
        "id" to "42", "gaia_source" to "main_web", "web_location" to "333.976",
    ))

    private fun assertSignedInfo(id: Long) = assertSigned("/x/article/viewinfo", mapOf(
        "id" to id.toString(), "mobi_app" to "pc", "from" to "web", "gaia_source" to "main_web",
    ))

    private fun assertSigned(path: String, query: Map<String, String>) {
        val request = takeRequest("GET", path)
        val url = request.url
        val expected = WbiSigner.sign(query, WbiSigner.mixinKey(IMG_KEY, SUB_KEY), CLOCK)
        assertEquals(expected, url.queryParameterNames.associateWith { url.queryParameter(it) })
        assertEquals("DedeUserID=42; SESSDATA=main", request.headers["Cookie"])
        assertEquals("42", request.headers["x-bili-mid"])
        assertNull(request.headers["Origin"])
    }

    private fun takeRequest(method: String, path: String): RecordedRequest {
        val request = server.takeRequest(3, SECONDS)
        assertNotNull("Expected $method $path", request)
        requireNotNull(request)
        assertTrue(request.requestLine.startsWith("$method "))
        assertEquals(path, request.url.encodedPath)
        return request
    }

    private fun enqueueData(data: String) {
        server.enqueue(MockResponse.Builder().body("""{"code":0,"data":$data}""").build())
    }

    private fun enqueueKeys() = enqueueData("""{"wbi_img":{
        "img_url":"https://i0.hdslb.com/bfs/wbi/$IMG_KEY.png","sub_url":"https://i0.hdslb.com/bfs/wbi/$SUB_KEY.png"
    }}""")

    private fun opusData(extraModule: String = "") = """{"item":{
        "id_str":"$OPUS_ID","basic":{"comment_id_str":"$COMMENT_ID","comment_type":17},"modules":[
            {"module_type":"MODULE_TYPE_TITLE","module_title":{"text":"文章标题"}},
            {"module_type":"MODULE_TYPE_AUTHOR","module_author":{"mid":42,"name":"作者","extra":"原始作者字段"}},
            {"module_type":"MODULE_TYPE_CONTENT","module_content":{"paragraphs":[{"marker":"原始段落"}]}}$extraModule
        ]}}"""

    private companion object {
        const val OPUS_ID = 9007199254740993L
        const val COMMENT_ID = 9007199254740995L
        const val CLOCK = 1702204169L
        const val IMG_KEY = "7cd084941338484aae1ad9425b84077c"
        const val SUB_KEY = "4932caff0ff746eab6f01bf08b70ac45f"
        const val OPUS_FEATURES = "onlyfansVote,onlyfansAssetsV2,onlyfansOpusCard,decorationCard,htmlNewStyle," +
            "ugcDelete,editable,opusPrivateVisible,opusTribeeApprovedThread,opusTribeeRejectThread," +
            "opusTribeeFeatured,opusTribeeModifyCategory,opusTribeeRemoveThread,opusTribeeCoin,tribeeEdit," +
            "avatarAutoTheme,avatarTypeOpus,sunflowerStyle,articleEnhance,cardsEnhance,eva3CardOpus," +
            "eva3CardVideo,eva3CardComment,eva3CardVote,eva3CardUser"
        const val READ_DATA = """{"title":"正文标题","author":{"mid":42,"name":"旧作者"},"content":"<p>原始正文</p>",
            "origin_image_urls":["//example.invalid/view.jpg","//example.invalid/other.jpg"],"type":3,
            "ops":[{"insert":"原始操作"}],"opus":{"content":{"paragraphs":[{"marker":"内嵌段落"}]}}}"""
    }
}
