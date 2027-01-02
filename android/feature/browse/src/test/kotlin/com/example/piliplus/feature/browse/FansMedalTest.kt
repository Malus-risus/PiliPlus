package com.example.piliplus.feature.browse

import androidx.compose.ui.graphics.Color
import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.util.ArrayDeque
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FansMedalTest {
    @Before fun setUp() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun waitUntil(timeoutMillis: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        while (!condition()) {
            if (System.nanoTime() >= deadline) throw AssertionError("wait timed out")
            Thread.sleep(5)
        }
    }

    private fun endpointOf(expected: String, request: Request): String =
        if (expected.startsWith("http")) request.url.newBuilder().query(null).build().toString()
        else request.url.encodedPath

    private class Fixture(vararg bodies: String, beforeResponse: (Request) -> Unit = {}) {
        private val responses = ArrayDeque(bodies.toList())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        private val session = object : NetworkSession by AnonymousSession {
            override val csrf: String = "test-csrf"
            override fun bind(url: String): NetworkSession = this
            override fun csrfFor(url: String): String = csrf
            override fun cookieHeader(url: String): String = "DedeUserID=42; SESSDATA=test-cookie"
        }
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            beforeResponse(request)
            val body = synchronized(responses) { responses.removeFirst() }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toByteArray(Charsets.UTF_8).toResponseBody("application/json".toMediaType())).build()
        }.build()
        val repository = BiliRepository(BiliApiClient(session = session, client = client, clock = { 1702204169L }))

        fun form(request: Request): Map<String, String> {
            val body = request.body as FormBody
            return (0 until body.size).associate { body.name(it) to body.value(it) }
        }
    }

    private fun panel(
        total: Int = 40,
        hasMore: Boolean = true,
        vararg items: String = arrayOf(
            medalJson(101, 501, "主播甲", 1),
            medalJson(102, 502, "主播乙", 0),
        ),
    ): String = """{"code":0,"data":{"special_list":[${items.first()}],"list":[${items.drop(1).joinToString(",")}],"total_number":$total,"page_info":{"has_more":$hasMore}}}"""

    private fun medalJson(id: Long, ruid: Long, name: String, wearing: Int, roomId: Long? = null): String {
        val room = roomId?.let { ""","room_id":$it""" }.orEmpty()
        return """{"medal":{"intimacy":1000,"next_intimacy":2000,"today_feed":100,"day_limit":300,"wearing_status":$wearing},"anchor_info":{"nick_name":"$name","ruid":$ruid$room},"uinfo_medal":{"id":$id,"ruid":$ruid,"name":"勋章$id","level":12,"v2_medal_color_start":"#11223344","v2_medal_color_text":"#FFFFFF"}}"""
    }

    private fun item(id: Long, wearing: Int = 0, roomId: Long? = null) =
        FansMedalParser.item(Json.parseToJsonElement(medalJson(id, 500 + id, "主播$id", wearing, roomId)).jsonObject)

    @Test fun panelParsesSpecialListThenListAndPaginationMetadata() {
        val data = Json.parseToJsonElement(
            """{"special_list":[${medalJson(1, 10, "置顶", 1)}],"list":[${medalJson(2, 20, "普通", 0)}],"total_number":2,"page_info":{"has_more":false}}""",
        ).jsonObject
        val page = FansMedalParser.page(data)
        assertEquals(listOf(1L, 2L), page.items.map { it.id })
        assertEquals("置顶", page.items[0].anchorName)
        assertEquals(1, page.items[0].medal.wearingStatus)
        assertEquals(2, page.totalNumber)
        assertEquals(false, page.hasMore)
        assertEquals(12, page.items[0].level)
        assertEquals("#11223344", page.items[0].colorStart)
    }

    @Test fun panelDefaultsMissingFieldsAndRejectsMalformedItems() {
        val data = Json.parseToJsonElement(
            """{"list":[{"medal":{},"anchor_info":{"nick_name":"主播"},"uinfo_medal":{"id":9,"name":"牌子"}}]}""",
        ).jsonObject
        val page = FansMedalParser.page(data)
        assertEquals(9L, page.items.single().id)
        assertEquals(0, page.items.single().medal.intimacy)
        assertEquals(0, page.items.single().medal.wearingStatus)
        assertNull(page.totalNumber)
        assertNull(page.hasMore)
        assertTrue(runCatching { FansMedalParser.page(Json.parseToJsonElement("""{"list":[{"medal":{}}]}""").jsonObject) }.isFailure)
    }

    @Test fun wearSendsBaselineFormAndClearsPreviousWearingMedal() = runBlocking {
        val fixture = Fixture(panel(), """{"code":0,"data":{}}""")
        val model = FansMedalViewModel(fixture.repository)
        waitUntil { !model.state.value.loading && model.state.value.items.size == 2 }
        val target = model.state.value.items[1]
        model.wear(target)
        waitUntil { fixture.requests.size >= 2 && model.state.value.items[1].medal.wearingStatus == 1 }
        assertEquals(BiliEndpoints.fansMedalPanel, endpointOf(BiliEndpoints.fansMedalPanel, fixture.requests[0]))
        assertEquals("1", fixture.requests[0].url.queryParameter("page"))
        assertEquals("20", fixture.requests[0].url.queryParameter("page_size"))
        val request = fixture.requests[1]
        assertEquals(BiliEndpoints.wearFansMedal, endpointOf(BiliEndpoints.wearFansMedal, request))
        val form = fixture.form(request)
        assertEquals("102", form["medal_id"])
        assertEquals("0", form["target_id"])
        assertEquals("0", form["room_id"])
        assertEquals("test-csrf", form["csrf"])
        assertEquals("test-csrf", form["csrf_token"])
        assertEquals(0, model.state.value.items[0].medal.wearingStatus)
        assertEquals(1, model.state.value.items[1].medal.wearingStatus)
    }

    @Test fun takeOffSendsBaselineFormAndUpdatesLocalStatus() = runBlocking {
        val fixture = Fixture(panel(), """{"code":0,"data":{}}""")
        val model = FansMedalViewModel(fixture.repository)
        waitUntil { !model.state.value.loading && model.state.value.items.size == 2 }
        val target = model.state.value.items[0]
        model.takeOff(target)
        waitUntil { fixture.requests.size >= 2 && model.state.value.items[0].medal.wearingStatus == 0 }
        val request = fixture.requests[1]
        assertEquals(BiliEndpoints.takeOffFansMedal, endpointOf(BiliEndpoints.takeOffFansMedal, request))
        val form = fixture.form(request)
        assertEquals("0", form["target_id"])
        assertEquals("0", form["room_id"])
        assertFalse(form.containsKey("medal_id"))
        assertEquals("test-csrf", form["csrf"])
        assertEquals("test-csrf", form["csrf_token"])
        assertEquals(0, model.state.value.items[0].medal.wearingStatus)
    }

    @Test fun livePickerNotifiesOnlySuccessfulChanges() {
        val fixture = Fixture(panel(), """{"code":0,"data":{}}""", """{"code":0,"data":{}}""",
            """{"code":-500,"message":"佩戴被拒绝"}""")
        val model = FansMedalViewModel(fixture.repository)
        val changes = Collections.synchronizedList(mutableListOf<Long?>())
        waitUntil { !model.state.value.loading }

        model.toggleWearing(model.state.value.items[1]) { changes.add(it) }
        waitUntil { changes.size == 1 }
        assertEquals(listOf<Long?>(102L), changes.toList())
        assertEquals(listOf(0, 1), model.state.value.items.map { it.medal.wearingStatus })

        model.toggleWearing(model.state.value.items[1]) { changes.add(it) }
        waitUntil { changes.size == 2 }
        assertEquals(listOf(102L, null), changes.toList())
        assertEquals(listOf(0, 0), model.state.value.items.map { it.medal.wearingStatus })

        model.toggleWearing(model.state.value.items[0]) { changes.add(it) }
        waitUntil { model.state.value.notice == "佩戴被拒绝" }
        assertEquals(listOf(102L, null), changes.toList())
        assertEquals(listOf(0, 0), model.state.value.items.map { it.medal.wearingStatus })
    }

    @Test fun livePickerDismissesSilentlyAfterOneEmptyOrFailedPanel() {
        assertFalse(FansMedalState().shouldDismissLivePicker())
        for (response in listOf(
            """{"code":0,"data":{"list":[],"total_number":0}}""",
            """{"code":-500,"message":"加载失败"}""",
        )) {
            val fixture = Fixture(response)
            val model = FansMedalViewModel(fixture.repository)
            waitUntil { !model.state.value.loading }
            assertTrue(model.state.value.shouldDismissLivePicker())
            assertNull(model.state.value.notice)
            assertEquals(1, fixture.requests.size)
            val request = fixture.requests.single()
            assertEquals("GET", request.method)
            assertEquals("1", request.url.queryParameter("page"))
        }
    }

    @Test fun livePickerDoesNotDismissWhileSettingsAreLoading() {
        for (success in listOf(true, false)) {
            val release = CountDownLatch(1)
            val response = if (success) """{"code":0,"data":{"configs":{}}}"""
                else """{"code":-500,"message":"展示设置不可用"}"""
            val fixture = Fixture(panel(), response) { request ->
                if (endpointOf(BiliEndpoints.liveConfigPlugs, request) == BiliEndpoints.liveConfigPlugs) {
                    check(release.await(5, TimeUnit.SECONDS))
                }
            }
            val model = FansMedalViewModel(fixture.repository)
            waitUntil { !model.state.value.loading }
            val list = model.state.value
            try {
                model.openSettings()
                val pending = model.state.value
                assertFalse(list.shouldDismissLivePicker())
                assertTrue(pending.configLoading)
                assertFalse(pending.showSettings)
                assertFalse(pending.shouldDismissLivePicker())
            } finally {
                release.countDown()
            }
            waitUntil { !model.state.value.configLoading }
            val result = model.state.value
            assertEquals(success, result.showSettings)
            assertEquals(!success, result.shouldDismissLivePicker())
            assertEquals(if (success) null else "展示设置不可用", result.notice)
        }
    }

    @Test fun deleteSendsMedalIdAndRemovesLocalItem() = runBlocking {
        val fixture = Fixture(panel(), """{"code":0,"data":{}}""")
        val model = FansMedalViewModel(fixture.repository)
        waitUntil { !model.state.value.loading && model.state.value.items.size == 2 }
        val target = model.state.value.items[0]
        model.delete(target)
        waitUntil { fixture.requests.size >= 2 && model.state.value.items.size == 1 }
        val request = fixture.requests[1]
        assertEquals(BiliEndpoints.delFansMedal, endpointOf(BiliEndpoints.delFansMedal, request))
        val form = fixture.form(request)
        assertEquals("101", form["medal_id"])
        assertEquals("test-csrf", form["csrf"])
        assertEquals("test-csrf", form["csrf_token"])
        assertEquals(listOf(102L), model.state.value.items.map { it.id })
    }

    @Test fun deleteConfirmationRequiresCheckAndHonorsCancelAction() = runBlocking {
        val fixture = Fixture(panel(), """{"code":0,"data":{}}""")
        val model = FansMedalViewModel(fixture.repository)
        waitUntil { !model.state.value.loading && model.state.value.items.size == 2 }
        val target = model.state.value.items[0]
        model.requestDelete(target)
        assertNotNull(model.state.value.pendingDelete)
        model.confirmDelete()
        assertNotNull(model.state.value.pendingDelete)
        model.setDeleteChecked(true)
        model.confirmDelete()
        assertNull(model.state.value.pendingDelete)
        assertNotNull(model.state.value.pendingDeleteSnackbar)
        model.resolveDeleteSnackbar(cancelled = true)
        Thread.sleep(50)
        assertEquals(1, fixture.requests.size)
        assertEquals(2, model.state.value.items.size)
        model.requestDelete(target)
        model.setDeleteChecked(true)
        model.confirmDelete()
        model.resolveDeleteSnackbar(cancelled = false)
        waitUntil { fixture.requests.size >= 2 && model.state.value.items.size == 1 }
        assertEquals(BiliEndpoints.delFansMedal, endpointOf(BiliEndpoints.delFansMedal, fixture.requests[1]))
        assertEquals(listOf(102L), model.state.value.items.map { it.id })
    }

    @Test fun paginationAppendsNextPageAndStopsAtTotal() = runBlocking {
        val fixture = Fixture(
            panel(total = 3, hasMore = true),
            """{"code":0,"data":{"list":[${medalJson(103, 503, "主播丙", 0)}],"total_number":3,"page_info":{"has_more":false}}}""",
        )
        val model = FansMedalViewModel(fixture.repository)
        waitUntil { !model.state.value.loading && model.state.value.items.size == 2 }
        model.loadMore()
        waitUntil { !model.state.value.loadingMore && model.state.value.items.size == 3 }
        assertEquals("2", fixture.requests[1].url.queryParameter("page"))
        assertEquals("20", fixture.requests[1].url.queryParameter("page_size"))
        assertEquals(listOf(101L, 102L, 103L), model.state.value.items.map { it.id })
        model.loadMore()
        Thread.sleep(50)
        assertEquals(2, fixture.requests.size)
    }

    @Test fun appendFailurePreservesItemsAndAllowsRetry() = runBlocking {
        val fixture = Fixture(
            panel(total = 3, hasMore = true),
            """{"code":-500,"message":"暂时失败"}""",
            """{"code":0,"data":{"list":[${medalJson(103, 503, "主播丙", 0)}],"total_number":3,"page_info":{"has_more":false}}}""",
        )
        val model = FansMedalViewModel(fixture.repository)
        waitUntil { !model.state.value.loading && model.state.value.items.size == 2 }
        model.loadMore()
        waitUntil { !model.state.value.loadingMore && fixture.requests.size >= 2 }
        assertEquals(2, model.state.value.items.size)
        model.loadMore()
        waitUntil { !model.state.value.loadingMore && model.state.value.items.size == 3 }
        assertEquals("2", fixture.requests[2].url.queryParameter("page"))
        assertEquals(3, model.state.value.items.size)
    }

    @Test fun settingsLoadAndEditUseBaselineConfigKeys() = runBlocking {
        val fixture = Fixture(
            panel(),
            """{"code":0,"data":{"configs":{"close_space_medal":{"status":1},"only_show_wearing":{"status":0}}}}""",
            """{"code":0,"data":{}}""",
            """{"code":0,"data":{}}""",
        )
        val model = FansMedalViewModel(fixture.repository)
        waitUntil { !model.state.value.loading && model.state.value.items.size == 2 }
        model.openSettings()
        waitUntil { !model.state.value.configLoading && model.state.value.config != null }
        assertEquals(BiliEndpoints.liveConfigPlugs, endpointOf(BiliEndpoints.liveConfigPlugs, fixture.requests[1]))
        assertTrue(model.state.value.showSettings)
        assertTrue(model.state.value.config!!.closeSpaceMedal)
        model.setWallShowAll(false)
        waitUntil { model.state.value.notice != null }
        assertEquals(2, fixture.requests.size)
        assertTrue(model.state.value.notice!!.contains("需先开启"))
        model.clearNotice()
        model.setPublicSpace(true)
        waitUntil { fixture.requests.size >= 3 && !model.state.value.config!!.closeSpaceMedal }
        val edit = fixture.requests[2]
        assertEquals(BiliEndpoints.liveEditPlugs, endpointOf(BiliEndpoints.liveEditPlugs, edit))
        val form = fixture.form(edit)
        assertEquals("close_space_medal", form["key"])
        assertEquals("0", form["status"])
        assertFalse(model.state.value.config!!.closeSpaceMedal)
        model.setWallShowAll(false)
        waitUntil { fixture.requests.size >= 4 }
        val wall = fixture.form(fixture.requests[3])
        assertEquals("only_show_wearing", wall["key"])
        assertEquals("1", wall["status"])
    }

    @Test fun medalNavigationUsesRoomIdAndFallsBackToMemberSpace() {
        assertEquals("live" to mapOf("roomId" to "777"), fansMedalDestination(item(1, roomId = 777)))
        assertEquals("member" to mapOf("mid" to "501"), fansMedalDestination(item(1)))
        assertNull(fansMedalDestination(item(1).copy(ruid = 0)))
    }

    @Test fun medalColorsFollowBaselineArgbAndFallback() {
        assertEquals(Color(17, 34, 51, 68), parseFansMedalColor("#11223344", medalBackground = true))
        assertEquals(Color(0xFFAABBCC), parseFansMedalColor("#AABBCC", medalBackground = false))
        assertNotNull(parseFansMedalColor("bad", medalBackground = true))
    }
}
