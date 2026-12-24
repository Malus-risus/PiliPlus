package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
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
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MemberExtraScreensTest {
    @Before fun main() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @After fun clear() { Dispatchers.resetMain() }

    private fun waitUntil(timeoutMillis: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        while (!condition()) {
            if (System.nanoTime() >= deadline) throw AssertionError("wait timed out")
            Thread.sleep(5)
        }
    }

    private class Fixture(vararg bodies: String) {
        private val responses = ArrayDeque(bodies.toList())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        private val session = object : NetworkSession by AnonymousSession {
            override val csrf: String = "csrf-test"
            override fun bind(url: String): NetworkSession = this
            override fun csrfFor(url: String) = csrf
        }
        val repository = BiliRepository(BiliApiClient(session = session, client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request(); requests += request
            val body = synchronized(responses) { responses.removeFirst() }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toByteArray(Charsets.UTF_8).toResponseBody("application/json".toMediaType())).build()
        }.build()))
    }

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    @Test fun upowerParsesRowsLevelsAndStopsAfterSingleBaselinePage() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"has_more":1,"rank_info":[{"mid":7,"nickname":"UP","avatar":"//i0.hdslb.com/a.jpg","day":12}],"level_info":[{"privilege_type":0,"name":"全部","member_total":2},{"privilege_type":1,"name":"舰长","member_total":1}]}}""")
        val vm = MemberPagerViewModel<UpowerRankItem>(null) { page, privilege -> loadUpowerPage(fixture.repository, 42, page, privilege) }
        waitUntil { !vm.state.value.loading && vm.state.value.items.size == 1 }
        assertEquals(listOf(7L), vm.state.value.items.map { it.mid })
        assertEquals("https://i0.hdslb.com/a.jpg", vm.state.value.items.single().avatar)
        assertEquals(2, vm.state.value.levels.size)
        assertFalse(vm.state.value.hasMore)
        vm.loadMore(); Thread.sleep(50); waitUntil { !vm.state.value.loadingMore }
        assertEquals(1, fixture.requests.size)
        val request = fixture.requests.single()
        assertEquals(BiliEndpoints.upowerRank, request.url.encodedPath)
        assertEquals("42", request.url.queryParameter("up_mid")); assertEquals("100", request.url.queryParameter("ps"))
        assertEquals("csrf-test", request.url.queryParameter("csrf"))
        assertTrue(request.url.queryParameter("privilege_type") == null)
    }

    @Test fun upowerEmptyAndPrivilegeParameterArePreserved() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"rank_info":[]}}""")
        val vm = MemberPagerViewModel<UpowerRankItem>(2) { page, privilege -> loadUpowerPage(fixture.repository, 42, page, privilege) }
        waitUntil { !vm.state.value.loading && fixture.requests.isNotEmpty() }
        assertTrue(vm.state.value.items.isEmpty()); assertFalse(vm.state.value.hasMore)
        assertEquals("2", fixture.requests.single().url.queryParameter("privilege_type"))
        assertEquals("1", fixture.requests.single().url.queryParameter("pn"))
    }

    @Test fun seasonSeriesCombinesSeasonsAndSeriesAndPaginatesByTotal() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"items_lists":{"page":{"total":3},"seasons_list":[{"meta":{"season_id":11,"name":"合集A","cover":"//i0.hdslb.com/s.jpg","ptime":170,"total":2}}],"series_list":[{"meta":{"series_id":22,"name":"列表B","cover":"http://i0.hdslb.com/l.jpg","ptime":171,"total":5}}]}}}""",
            """{"code":0,"data":{"items_lists":{"page":{"total":3},"seasons_list":[{"meta":{"season_id":33,"name":"合集C","cover":"","ptime":172,"total":1}}],"series_list":[]}}}""",
            """{"code":0,"data":{"items_lists":{"page":{"total":3},"seasons_list":[],"series_list":[]}}}""",
        )
        val vm = MemberPagerViewModel<SeasonSeriesItem> { page, _ -> loadSeasonSeriesPage(fixture.repository, 42, page) }
        waitUntil { !vm.state.value.loading && vm.state.value.items.size == 2 }
        assertEquals(listOf(11L, null), vm.state.value.items.map { it.seasonId })
        assertEquals("列表B", vm.state.value.items[1].name)
        assertEquals("https://i0.hdslb.com/l.jpg", vm.state.value.items[1].cover)
        assertTrue(vm.state.value.hasMore)
        vm.loadMore(); waitUntil { !vm.state.value.loadingMore && vm.state.value.items.size == 3 }
        assertEquals(3, vm.state.value.items.size); assertFalse(vm.state.value.hasMore)
        vm.loadMore(); Thread.sleep(50); waitUntil { !vm.state.value.loadingMore }
        assertEquals(2, fixture.requests.size)
        assertEquals(listOf("1", "2"), fixture.requests.map { it.url.queryParameter("page_num") })
        assertEquals(listOf("42", "42"), fixture.requests.map { it.url.queryParameter("mid") })
        assertEquals("10", fixture.requests.first().url.queryParameter("page_size"))
    }

    @Test fun seasonSeriesEmptyPageStopsAndNullMetaIsIgnored() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"items_lists":{"page":{"total":9},"seasons_list":[{"meta":null}],"series_list":[]}}}""")
        val vm = MemberPagerViewModel<SeasonSeriesItem> { page, _ -> loadSeasonSeriesPage(fixture.repository, 42, page) }
        waitUntil { !vm.state.value.loading && fixture.requests.isNotEmpty() }
        assertTrue(vm.state.value.items.isEmpty()); assertFalse(vm.state.value.hasMore)
    }

    @Test fun seasonAndSeriesArchivesUseBaselinePathsParametersHeadersAndSort() = runBlocking {
        val season = SeasonSeriesItem(11, null, "合集", "", 0, 1)
        val series = SeasonSeriesItem(null, 22, "列表", "", 0, 1)
        val body = """{"code":0,"data":{"page":{"total":1},"archives":[{"aid":5,"bvid":"BV1","title":"<em>视频</em>","pic":"//i0.hdslb.com/v.jpg","pubdate":170,"duration":61,"stat":{"view":12000,"danmaku":3}}]}}"""
        val fixture = Fixture(body, body)
        val a = loadArchivePage(fixture.repository, 42, season, 2, 1)
        val b = loadArchivePage(fixture.repository, 42, series, 3, 0)
        assertEquals("视频", a.items.single().title); assertEquals(12000L, a.items.single().views)
        assertEquals("https://i0.hdslb.com/v.jpg", a.items.single().cover); assertTrue(a.hasMore)
        assertEquals(BiliEndpoints.seasonArchives, fixture.requests[0].url.encodedPath)
        assertEquals("true", fixture.requests[0].url.queryParameter("sort_reverse"))
        assertEquals("2", fixture.requests[0].url.queryParameter("page_num")); assertEquals("30", fixture.requests[0].url.queryParameter("page_size"))
        assertEquals(BiliEndpoints.seriesArchives, fixture.requests[1].url.encodedPath)
        assertEquals("desc", fixture.requests[1].url.queryParameter("sort")); assertEquals("3", fixture.requests[1].url.queryParameter("pn"))
        assertEquals("https://space.bilibili.com/42", fixture.requests[0].header("Referer"))
        assertTrue(fixture.requests[0].header("User-Agent")!!.contains("Version/15.2"))
        assertTrue(b.hasMore); assertEquals(1, b.total); assertTrue(b.items.single().title.isNotEmpty())
    }

    @Test fun archivePaginationHonorsTotalAndStopsOnEmptyTail() = runBlocking {
        val season = SeasonSeriesItem(11, null, "合集", "", 0, 1)
        val fixture = Fixture(
            """{"code":0,"data":{"page":{"total":2},"archives":[{"aid":1,"bvid":"BV1","title":"A","pic":"","stat":{}}]}}""",
            """{"code":0,"data":{"page":{"total":2},"archives":[{"aid":2,"bvid":"BV2","title":"B","pic":"","stat":{}}]}}""",
        )
        val vm = MemberPagerViewModel<MemberArchive>(0) { page, sort -> loadArchivePage(fixture.repository, 42, season, page, sort) }
        waitUntil { !vm.state.value.loading && vm.state.value.items.size == 1 }
        assertTrue(vm.state.value.hasMore); vm.loadMore(); waitUntil { !vm.state.value.loadingMore && vm.state.value.items.size == 2 }
        assertEquals(listOf("BV1", "BV2"), vm.state.value.items.map { it.bvid }); assertFalse(vm.state.value.hasMore)
        vm.loadMore(); Thread.sleep(50); waitUntil { !vm.state.value.loadingMore }; assertEquals(2, fixture.requests.size)
    }

    @Test fun memberGuardSplitsTopThreeAndStopsWhenHasMoreIsZero() = runBlocking {
        val rows = (1..5).joinToString(",") { """{"uid":$it,"username":"U$it","face":"//i0.hdslb.com/$it.jpg","guard_level":${it % 4}}""" }
        val fixture = Fixture("""{"code":0,"data":{"has_more":0,"guard_top_list":[$rows]}}""")
        val first = loadMemberGuardPage(fixture.repository, 42, 1)
        assertEquals(listOf(1L, 2L, 3L), first.leading.map { it.uid })
        assertEquals(listOf(4L, 5L), first.items.map { it.uid })
        assertFalse(first.hasMore)
        assertEquals("https://i0.hdslb.com/1.jpg", first.leading.first().face)
        val req = fixture.requests.single()
        assertTrue(req.url.encodedPath.endsWith("/xlive/app-ucenter/v1/guard/MainGuardCardAll"))
        assertEquals("42", req.url.queryParameter("ruid")); assertEquals("20", req.url.queryParameter("page_size"))
    }

    @Test fun memberGuardKeepsNextPageRowsAndHonorsHasMoreOne() = runBlocking {
        val rows = (1..4).joinToString(",") { """{"uid":$it,"username":"U$it","face":"","guard_level":1}""" }
        val nextRows = (5..6).joinToString(",") { """{"uid":$it,"username":"U$it","face":"","guard_level":2}""" }
        val fixture = Fixture("""{"code":0,"data":{"has_more":1,"guard_top_list":[$rows]}}""", """{"code":0,"data":{"has_more":1,"guard_top_list":[$nextRows]}}""")
        val first = loadMemberGuardPage(fixture.repository, 42, 1)
        assertTrue(first.hasMore); assertEquals(listOf(4L), first.items.map { it.uid })
        val second = loadMemberGuardPage(fixture.repository, 42, 2)
        assertEquals(listOf(5L, 6L), second.items.map { it.uid }); assertTrue(second.leading.isEmpty())
        assertEquals("2", fixture.requests[1].url.queryParameter("page"))
    }

    @Test fun pagerFailureDoesNotAdvanceAndRetriesSamePage() = runBlocking {
        val calls = mutableListOf<Int>()
        var fail = true
        val vm = MemberPagerViewModel<Int> { page, _ ->
            calls += page
            if (page == 1) MemberPage(listOf(1), hasMore = true) else if (fail) { fail = false; error("offline") } else MemberPage(listOf(2), hasMore = false)
        }
        waitUntil { !vm.state.value.loading && vm.state.value.items.size == 1 }; vm.loadMore(); waitUntil { !vm.state.value.loadingMore && vm.state.value.error == "offline" }
        assertEquals(1, vm.state.value.items.size); assertEquals("offline", vm.state.value.error)
        vm.retry(); waitUntil { !vm.state.value.loadingMore && vm.state.value.items.size == 2 }
        assertEquals(listOf(1, 2, 2), calls); assertEquals(listOf(1, 2), vm.state.value.items); assertFalse(vm.state.value.hasMore)
    }

    @Test fun pageBoundaryRequiresNonEmptyAppendAndRespectsTotal() {
        assertTrue(pageHasMore(MemberPage(listOf(1), hasMore = true, total = 2), 1, false))
        assertFalse(pageHasMore(MemberPage(emptyList<Int>(), hasMore = true), 1, false))
        assertFalse(pageHasMore(MemberPage(emptyList<Int>(), hasMore = true), 2, true, 1))
        assertFalse(pageHasMore(MemberPage(listOf(2), hasMore = true, total = 2), 2, true, 1))
        assertFalse(pageHasMore(MemberPage(listOf(1, 2), hasMore = false, total = 9), 1, false))
    }
}