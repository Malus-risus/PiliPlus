package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.core.network.avToBv
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryRemovalNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val requests = CopyOnWriteArrayList<String>()
    private val status = CopyOnWriteArrayList<String>()
    private val releaseDelete = CountDownLatch(1)
    private val menu = hasContentDescription("功能菜单")
    private val row = hasText("记录甲") or hasText("记录乙")
    private val progress = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
    private val firstPages = listOf("all:0:0", "all:101:700")
    private val videoPages = listOf("archive:0:0", "archive:101:700")
    private var failFirstAppend = false

    @Test fun listRowResolvesTheArchiveBeforeOpeningThePlayer() = withHistory {
        compose.onNodeWithText("记录乙").assertIsDisplayed().performClick()
        await(hasText(avToBv(101L)))
        compose.waitUntil("history video introduction", 10_000) { "intro" in requests }
        assertEquals(firstPages + listOf("pages", "intro"), requests.toList())
    }

    @Test fun historyDeletionRejectsStaleMainAndWatchRolesBeforeDispatch() = runBlocking {
        withIsolatedAppGraph(client) { graph ->
            val sessions = graph.sessions
            fun mainKey() = checkNotNull(sessions.accountFor(AccountRole.MAIN)).roleKey
            fun page() = graph.apiWhileMain(mainKey(), sessions.accountFor(AccountRole.HEARTBEAT)?.roleKey ?: mainKey())
            suspend fun rejectOld(api: BiliApiClient) {
                val error = runCatching { BiliRepository(api).deleteHistory(listOf("archive_11")) }.exceptionOrNull()
                assertEquals("账号已切换", error?.message)
                assertEquals(emptyList<String>(), requests.toList())
            }

            sessions.importAccounts(account(100, AccountRole.MAIN))
            val originalMain = mainKey()
            val fallback = page()
            val ordinary = graph.apiWhileMain(mainKey())
            assertEquals(true, sessions.ownsPage(originalMain, originalMain))
            sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
            assertEquals(false, sessions.ownsPage(originalMain, originalMain))
            assertEquals(true, sessions.ownsPage(originalMain))
            rejectOld(fallback)
            val original = page()
            val watch = checkNotNull(sessions.accountFor(AccountRole.HEARTBEAT)).roleKey
            assertEquals(true, sessions.ownsPage(originalMain, watch))
            sessions.importAccounts(account(200, AccountRole.HEARTBEAT).replace("key-200", "key-new"))
            assertEquals(false, sessions.ownsPage(originalMain, watch))
            rejectOld(original)
            assertEquals("key-100", ordinary.session.bind("https://api.bilibili.com/").accessKey)
            val replaced = page()
            val renewed = checkNotNull(sessions.accountFor(AccountRole.HEARTBEAT)).roleKey
            assertEquals(true, sessions.ownsPage(originalMain, renewed))
            sessions.selectTemporarily("200", AccountRole.MAIN)
            assertEquals(false, sessions.ownsPage(originalMain, renewed))
            rejectOld(replaced)
            sessions.selectTemporarily("100", AccountRole.MAIN)
            assertEquals(false, sessions.ownsPage(originalMain, renewed))
            assertEquals(true, sessions.ownsPage(mainKey(), renewed))
            rejectOld(replaced)
            val url = "https://api.bilibili.com" + BiliEndpoints.delHistory
            assertEquals("key-new", page().session.bind(url).accessKey)
        }
    }

    @Test fun failedLastDuplicateStaysUntilUserRetriesAndKeepsTheOriginalCursor() {
        failFirstAppend = true
        val firstAttempt = firstPages + "delete:archive_11"
        withHistory {
            deleteFromMenu(2)
            await(hasText("删除未成功"))
            assertRows("记录甲", "记录乙", "记录甲")
            assertEquals(firstAttempt, requests.toList())

            deleteFromMenu(2)
            await(hasText("已删除"))
            assertRows("记录甲", "记录乙")
            // The cursor still belongs to the deleted A, even though B is now last.
            awaitPages(firstAttempt + listOf("delete:archive_11", "all:101:700"))
            assertRows("记录甲", "记录乙")
            compose.onNodeWithText("加载更多").assertDoesNotExist()
            compose.onNodeWithText("已经到底了").assertDoesNotExist()
        }
        assertEquals(firstAttempt + listOf("delete:archive_11", "all:101:700"), requests.toList())
    }

    private fun chooseAction(text: String) {
        compose.onNodeWithContentDescription("更多").assertIsDisplayed().performClick()
        await(hasText(text))
        compose.onNodeWithText(text).assertIsDisplayed().performClick()
        await(hasText(text), 0)
    }

    @Test fun pauseRequiresConfirmationAndRestoresFromTheBannerOnlyAfterSuccess() = withHistory {
        fun pause(confirm: String) {
            chooseAction("暂停观看记录")
            await(hasText("啊叻？你要暂停历史记录功能吗？"))
            compose.onNodeWithText(confirm).assertIsDisplayed().performClick()
            await(hasText("确认暂停"), 0)
        }
        pause("取消")
        assertEquals(listOf("jsonp=jsonp"), status.toList())
        pause("确认暂停")
        await(hasText("暂停未成功"))
        compose.onNodeWithText("历史记录功能已关闭").assertDoesNotExist()
        pause("确认暂停")
        await(hasText("历史记录功能已关闭"))
        compose.onNodeWithText("点击开启").assertIsDisplayed().performClick()
        await(hasText("啊叻？要恢复历史记录功能吗？"))
        compose.onNodeWithText("确认恢复").assertIsDisplayed().performClick()
        await(hasText("确认恢复"), 0)
        await(hasText("历史记录功能已关闭"), 0)
        assertEquals(listOf("jsonp=jsonp", "true", "true", "false"), status.toList())
        assertEquals(firstPages, requests.toList())
        assertRows("记录甲", "记录乙", "记录甲")
    }

    @Test fun deleteViewedOnlySendsTheTwoCompletedOccurrencesOnce() = withHistory {
        chooseAction("删除已看记录")
        assertRows("记录乙")
        chooseAction("删除已看记录")
        await(hasText("无已看记录"))
        assertEquals(firstPages + "delete:archive_11,archive_11", requests.toList())
    }

    @Test fun batchDeletionUsesDisplayOrderAndLeavesTheFirstIdenticalRow() = withHistory {
        compose.onAllNodes(row)[2].performTouchInput { longClick() }
        await(hasText("已选: 1"))
        compose.onAllNodes(row)[0].assert(!isSelected())
        compose.onAllNodes(row)[2].assertIsSelected()
        compose.onAllNodes(row)[1].performClick()
        await(hasText("已选: 2"))
        fun prompt() {
            compose.onNode(hasText("移除") and hasClickAction()).assertIsDisplayed().performClick()
            await(hasText("确认删除所选历史记录吗？"))
        }
        prompt()
        compose.onNodeWithText("取消").performClick()
        await(hasText("确认删除所选历史记录吗？"), 0)
        assertEquals(firstPages, requests.toList())
        compose.onNodeWithText("已选: 2").assertIsDisplayed()
        prompt()
        compose.onNodeWithText("确认").performClick()
        await(hasText("已删除"))
        assertRows("记录甲")
        compose.onNode(row).assert(!isSelected())
        assertEquals(firstPages + "delete:archive_22,archive_11", requests.toList())
    }

    @Test fun clearingHistoryRequiresConfirmationAndKeepsAllRowsOnFailure() {
        withHistory {
            fun choose(label: String) {
                chooseAction("清空观看记录")
                await(hasText("啊叻？你要清空历史记录功能吗？"))
                compose.onNodeWithText("提示").assertIsDisplayed()
                compose.onNodeWithText(label).performClick()
                await(hasText("确认清空"), 0)
            }
            choose("取消")
            assertEquals(firstPages, requests.toList())
            assertRows("记录甲", "记录乙", "记录甲")
            openVideo()
            compose.onNodeWithText("全部").performClick()
            assertRows("记录甲", "记录乙", "记录甲")
            choose("确认清空")
            await(hasText("清空未成功"))
            assertEquals(firstPages + videoPages + "clear", requests.toList())
            assertRows("记录甲", "记录乙", "记录甲")
            compose.onNodeWithText("视频").performClick()
            assertRows("记录乙", "记录甲")
            choose("确认清空")
            await(hasText("清空观看历史"))
            fun assertEmptyTab(label: String) {
                compose.onNodeWithText(label).assertIsSelected()
                assertRows()
                // The pager can retain a second, offscreen empty grid.
                val messages = compose.onAllNodes(hasText("没有数据") and hasAnyAncestor(hasScrollToIndexAction()))
                compose.waitUntil("one visible empty history message on $label", 10_000) {
                    messages.fetchSemanticsNodes().indices.count { messages[it].isDisplayed() } == 1
                }
                compose.onNodeWithText("加载更多").assertDoesNotExist()
            }
            assertEmptyTab("视频")
            compose.onNodeWithText("全部").performClick()
            assertEmptyTab("全部")
        }
        assertEquals(firstPages + videoPages + listOf("clear", "clear"), requests.toList())
    }

    @Test fun lateDeleteFromAllLeavesTheSameRecordInTheVideoCategory() {
        val expected = firstPages + "delete:archive_22" + videoPages
        withHistory {
            deleteFromMenu(1)
            compose.waitUntil("history deletion sent", 10_000) { requests.size >= 3 }
            assertEquals(expected.take(3), requests.toList())
            openVideo()
            assertEquals(expected, requests.toList())
            // Once the new rows are visible only the old deletion keeps the progress bar active.
            compose.onNodeWithText("请求中").assertIsDisplayed()
            compose.onNode(progress).assertIsDisplayed()
            releaseDelete.countDown()
            await(progress, 0)
            compose.onNodeWithText("视频").assertIsSelected()
            assertRows("记录乙", "记录甲")
            compose.onNodeWithText("已删除").assertDoesNotExist()
            compose.onNodeWithText("全部").performClick()
            await(hasText("记录乙"), 0)
            assertRows("记录甲", "记录甲")
        }
        assertEquals(expected, requests.toList())
    }

    private fun openVideo() {
        compose.onNodeWithText("视频").assertIsDisplayed().performClick()
        assertRows("记录乙", "记录甲")
        compose.onNodeWithText("视频").assertIsSelected()
        compose.waitUntil("both video pages and status", 10_000) {
            requests.takeLast(2) == videoPages && status.size >= 2
        }
        assertEquals(listOf("jsonp=jsonp", "jsonp=jsonp"), status.toList())
    }

    private fun awaitPages(expected: List<String>) {
        compose.waitUntil("history pages $expected", 10_000) {
            requests.size >= expected.size && client.dispatcher.runningCallsCount() == 0
        }
        assertEquals(expected, requests.toList())
    }

    private fun withHistory(verify: () -> Unit) = runBlocking {
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()),
            ))
            graph.sessions.importAccounts(account(100, AccountRole.MAIN))
            graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
            assertEquals(100L, graph.sessions.accountFor(AccountRole.MAIN)?.mid)
            assertEquals(200L, graph.sessions.accountFor(AccountRole.HEARTBEAT)?.mid)
            val incoming = mutableStateOf<AppRoute?>(AppRoute("history"))
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                assertRows("记录甲", "记录乙", "记录甲")
                compose.onNodeWithTag("page-frame-title").assertIsDisplayed().assertTextEquals("观看记录")
                compose.waitUntil("history status saved", 10_000) { graph.settings.preferences.value.value("historyPause") == JsonPrimitive(false) }
                assertEquals(listOf("jsonp=jsonp"), status.toList())
                compose.onNodeWithText("全部").assertIsSelected()
                compose.onNodeWithText("其他分类").assertIsNotSelected()
                compose.onNodeWithText("直播").assertDoesNotExist()
                awaitPages(firstPages)
                verify()
            } finally {
                releaseDelete.countDown()
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun await(matcher: SemanticsMatcher, count: Int = 1) {
        compose.waitUntil("$count nodes matching $matcher", 10_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).size == count
        }
    }

    private fun assertRows(vararg titles: String) {
        await(row, titles.size)
        compose.onAllNodes(menu).assertCountEquals(titles.size)
        val rows = compose.onAllNodes(row)
        titles.forEachIndexed { index, title -> rows[index].assertIsDisplayed().assertTextContains(title) }
    }

    private fun deleteFromMenu(index: Int) {
        compose.onAllNodes(menu)[index].performScrollTo().assertIsDisplayed().performClick()
        await(hasText("删除记录"))
        compose.onNodeWithText("删除记录").assertIsDisplayed().performClick()
        await(hasText("删除记录"), 0)
    }

    private val client = OkHttpClient.Builder().readTimeout(65, TimeUnit.SECONDS).addInterceptor { chain ->
        val request = chain.request()
        val url = request.url
        val path = url.encodedPath
        val get = request.method == "GET"
        val body = when {
            !url.isHttps || url.host != "api.bilibili.com" || url.port != 443 -> reject(request)
            get && path == BiliEndpoints.userInfo ->
                """{"code":0,"data":{"isLogin":true,"mid":100,"uname":"主账号","wbi_img":{
                    "img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png",
                    "sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
            get && path == BiliEndpoints.userStatOwner -> """{"code":0,"data":{"dynamic_count":0}}"""
            !request.usesHeartbeat() -> reject(request, "Wrong history account")
            get && path == "/x/v2/history/shadow" -> {
                status += url.encodedQuery.orEmpty()
                """{"code":0,"data":false}"""
            }
            request.method == "POST" && path == BiliEndpoints.pauseHistory -> {
                val form = request.body as? FormBody ?: reject(request)
                val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
                val paused = fields["switch"] ?: reject(request)
                if (url.querySize != 0 || form.size != 3 || fields != mapOf("switch" to paused,
                        "jsonp" to "jsonp", "csrf" to "csrf-200")) reject(request, "Wrong pause form")
                status += paused
                if (status.size == 2) """{"code":-500,"message":"暂停未成功"}""" else OK
            }
            get && path == BiliEndpoints.ab2c -> {
                if (url.querySize != 2 || url.queryParameter("aid") != "101" ||
                    url.queryParameter("bvid") != avToBv(101L)) reject(request, "Wrong page lookup")
                requests += "pages"
                """{"code":0,"data":[{"cid":111},{"cid":222}]}"""
            }
            get && path == BiliEndpoints.videoIntro -> {
                if (url.queryParameterValues("bvid") != listOf(avToBv(101L))) reject(request, "Wrong archive")
                requests += "intro"
                """{"code":-400,"message":"测试视频"}"""
            }
            get && path == BiliEndpoints.historyList -> {
                if (url.querySize != 4 || url.queryParameter("ps") != "20") reject(request, "Wrong history query")
                val key = "${url.queryParameter("type")}:${url.queryParameter("max")}:${url.queryParameter("view_at")}"
                requests += key
                when (key) {
                    "all:0:0" -> page(A, B, A)
                    "all:101:700" -> if (failFirstAppend && requests.count { it == key } == 1)
                        """{"code":-500,"message":"续页失败"}""" else page()
                    "archive:0:0" -> page(B, A)
                    "archive:101:700" -> page()
                    else -> reject(request, "Wrong cursor $key")
                }
            }
            request.method == "POST" && path == BiliEndpoints.clearHistory -> {
                val form = request.body as? FormBody ?: reject(request, "Expected clear form")
                val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
                if (url.querySize != 0 || form.size != 2 || fields != mapOf("jsonp" to "jsonp", "csrf" to "csrf-200"))
                    reject(request, "Wrong clear form")
                requests += "clear"
                if (requests.count { it == "clear" } == 1) """{"code":-500,"message":"清空未成功"}""" else OK
            }
            request.method == "POST" && path == BiliEndpoints.delHistory -> {
                val form = request.body as? FormBody ?: reject(request, "Expected history form")
                val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
                val kid = fields["kid"] ?: reject(request, "Missing kid")
                val expected = mapOf("kid" to kid, "jsonp" to "jsonp", "csrf" to "csrf-200")
                if (url.querySize != 0 || fields.size != form.size || fields != expected) reject(request, "Wrong history form")
                requests += "delete:$kid"
                when (kid) {
                    "archive_11,archive_11", "archive_22,archive_11" -> OK
                    "archive_11" -> if (requests.count { it == "delete:$kid" } == 1)
                        """{"code":-500,"message":"删除未成功"}""" else OK
                    "archive_22" -> {
                        if (!releaseDelete.await(60, TimeUnit.SECONDS)) reject(request, "Delete gate timed out")
                        if (chain.call().isCanceled()) reject(request, "Delete cancelled")
                        OK
                    }
                    else -> reject(request, "Wrong kid $kid")
                }
            }
            else -> reject(request)
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody()).build()
    }.build()

    private fun Request.usesHeartbeat(): Boolean {
        val session = tag(NetworkSession::class.java) ?: return false
        val cookies = session.cookieHeader(url.toString()).orEmpty().split("; ").sorted()
        return session.accessKey == "key-200" && cookies == listOf("SESSDATA=cookie-200", "bili_jct=csrf-200")
    }

    private fun reject(request: Request, reason: String = "Unexpected request"): Nothing {
        val message = "$reason: ${request.method} ${request.url.encodedPath}"
        requests += message
        throw IOException(message)
    }

    private companion object {
        const val OK = """{"code":0,"data":{}}"""
        const val A = """{"title":"记录甲","kid":11,"view_at":700,"progress":-1,"history":{"oid":101,"business":"archive"}}"""
        const val B = """{"title":"记录乙","kid":22,"view_at":800,"history":{"oid":101,"business":"archive"}}"""

        fun page(vararg rows: String) = """{"code":0,"data":{"list":[${rows.joinToString(",")}],
            "tab":[{"type":"archive","name":"视频"},{"type":"custom","name":"其他分类"}]}}"""

        fun account(mid: Int, role: AccountRole) = """{"$mid":{"name":"夹具$mid","type":[${role.ordinal}],
            "accessKey":"key-$mid","cookies":{"SESSDATA":"cookie-$mid","bili_jct":"csrf-$mid"}}}"""
    }
}
