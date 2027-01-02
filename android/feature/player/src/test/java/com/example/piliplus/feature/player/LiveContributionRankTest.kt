package com.example.piliplus.feature.player

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveContributionRankTest {
    @Test fun fourTabsUseTheBaselineGetParametersAndCanonicalIds() = runBlocking {
        val cases = listOf(
            Triple("在线榜", "online_rank", "contribution_rank"),
            Triple("日榜", "daily_rank", "today_rank"),
            Triple("周榜", "weekly_rank", "current_week_rank"),
            Triple("月榜", "monthly_rank", "current_month_rank"),
        )
        val requests = mutableListOf<Request>()
        val repo = repository({ """{"code":0,"data":{"item":[]}}""" }, requests)
        val tabs = LiveContributionRankTab.entries
        assertEquals(cases.map { it.first }, tabs.map { it.title })
        tabs.forEach { repo.liveContributionRank(4294967312L, 991L, it) }

        assertEquals(1, requests.count { it.url.encodedPath == "/x/web-interface/nav" })
        val rankRequests = requests.filterNot { it.url.encodedPath == "/x/web-interface/nav" }
        assertEquals(cases.size, rankRequests.size)
        cases.zip(rankRequests).forEach { (expected, request) ->
            val url = request.url
            assertEquals("GET", request.method)
            assertEquals(BiliEndpoints.liveContributionRank.toHttpUrl(), url.newBuilder().query(null).build())
            val params = url.queryParameterNames.associateWith { url.queryParameter(it) }
            assertEquals(mapOf(
                "ruid" to "4294967312", "room_id" to "991", "page" to "1", "page_size" to "100",
                "type" to expected.second, "switch" to expected.third, "platform" to "web", "web_location" to "444.8",
                "wts" to "1730000000",
            ), params - "w_rid")
            assertEquals(params.size, url.querySize)
            assertTrue(params["w_rid"].orEmpty().isNotEmpty())
        }
    }

    @Test fun absentNullAndEmptyItemsAreEmptyButBadItemsAndApiErrorsAreNot() = runBlocking {
        var body = ""
        val repo = repository({ body })
        suspend fun read() = repo.liveContributionRank(12, 34, LiveContributionRankTab.Online)
        for (data in listOf("{}", """{"item":null}""", """{"item":[]}""")) {
            body = """{"code":0,"data":$data}"""
            assertTrue(read().isEmpty())
        }
        for (item in listOf("{}", "[null]", """[{"name":"good"},{"name":7}]""",
            """[{"name":"good","score":"3"}]""", """[{"name":"good","uinfo":{"medal":3}}]""")) {
            body = """{"code":0,"data":{"item":$item}}"""
            assertEquals(-32700, (runCatching { read() }.exceptionOrNull() as? ApiException)?.code)
        }
        body = """{"code":-403,"message":"拒绝访问"}"""
        val error = runCatching { read() }.exceptionOrNull() as? ApiException
        assertEquals(-403, error?.code)
        assertEquals("拒绝访问", error?.message)
    }

    @Test fun keepsOrderOriginalScoreAndOptionalMedalWithoutFilteringByLight() = runBlocking {
        val body = """{"code":0,"data":{"item":[
            {"uid":4294967312,"name":"有牌","face":"//example.invalid/face","score":10001,"uinfo":{"medal":{
              "name":"牌","level":3,"is_light":0,"v2_medal_color_start":"#12345678","v2_medal_color_text":"#FFFFFF"}}},
            {"uid":12,"name":"没牌","uinfo":{"medal":null}},
            {"uid":13,"name":"不可绘制的牌","uinfo":{"medal":{"name":"不完整"}}}
        ]}}"""
        val rows = repository({ body }).liveContributionRank(12, 34, LiveContributionRankTab.Online)
        assertEquals(listOf(4294967312L, 12L, 13L), rows.map { it.uid })
        assertEquals(10001L, rows.first().score)
        assertEquals("牌", rows.first().medal?.text("name"))
        assertEquals("#12345678", rows.first().medal?.text("v2_medal_color_start"))
        assertNull(rows[1].score)
        assertNull(rows[1].medal)
        assertNull(rows[2].medal)
    }

    @Test fun firstVisitRefreshAndRetryNeverResetAnotherTabOrRefetchOnRevisit() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        val online = LiveContributionRankTab.Online
        val daily = LiveContributionRankTab.Daily
        val requests = mutableListOf<LiveContributionRankTab>()
        val first = CompletableDeferred<List<LiveContributionRankEntry>>()
        val refresh = CompletableDeferred<List<LiveContributionRankEntry>>()
        val row = LiveContributionRankEntry(12L, "名字", null, 150L, null)
        try {
            val model = modelIn(store) { tab ->
                requests += tab
                when (tab) {
                    online -> if (requests.count { it == online } == 1) first.await() else refresh.await()
                    daily -> if (requests.count { it == daily } == 1) throw ApiException(-403, "拒绝访问") else emptyList()
                    else -> error("Unvisited tab fetched: $tab")
                }
            }
            assertTrue(model.pages.value.isEmpty())
            model.visit(online)
            model.visit(online)
            model.load(online, refresh = true)
            model.visit(daily)
            runCurrent()
            assertEquals(listOf(online, daily), requests)
            assertTrue(model.pages.value.getValue(online).loading)
            assertEquals("拒绝访问", model.pages.value.getValue(daily).error)
            first.complete(listOf(row))
            runCurrent()
            model.visit(online)
            model.visit(daily)
            runCurrent()
            assertEquals(listOf(online, daily), requests)

            model.load(online, refresh = true)
            model.load(online, refresh = true)
            model.load(daily)
            assertTrue(model.pages.value.getValue(daily).loading)
            runCurrent()
            assertEquals(listOf(online, daily, online, daily), requests)
            val refreshing = model.pages.value.getValue(online)
            assertEquals(listOf(row), refreshing.entries)
            assertTrue(refreshing.refreshing)
            assertFalse(refreshing.loading)
            assertEquals(LiveContributionRankPage(), model.pages.value.getValue(daily))
            refresh.complete(emptyList())
            runCurrent()
            assertEquals(LiveContributionRankPage(), model.pages.value.getValue(online))
            assertEquals(setOf(online, daily), model.pages.value.keys)
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }

    @Test fun clearingPanelStoreCancelsInFlightLoad() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = ViewModelStore()
        var cancelled = false
        try {
            val model = modelIn(store) {
                try { awaitCancellation() } finally { cancelled = true }
            }
            val tab = LiveContributionRankTab.Monthly
            model.visit(tab)
            runCurrent()
            store.clear()
            runCurrent()
            assertTrue(cancelled)
            assertNull(model.pages.value.getValue(tab).error)
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }

    private fun modelIn(store: ViewModelStore, read: suspend (LiveContributionRankTab) -> List<LiveContributionRankEntry>) =
        ViewModelProvider.create(store, viewModelFactory { initializer { LiveContributionRankViewModel(read) } })[
            LiveContributionRankViewModel::class]

    private fun repository(rankResponse: () -> String, requests: MutableList<Request> = mutableListOf()): BiliRepository {
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = if (request.url.encodedPath == "/x/web-interface/nav") """{"code":0,"data":{"wbi_img":{
                "img_url":"https://example.invalid/${"a".repeat(32)}.png","sub_url":"https://example.invalid/${"b".repeat(32)}.png"
            }}}""" else rankResponse()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        return BiliRepository(BiliApiClient(client = transport, clock = { 1730000000L }))
    }
}
