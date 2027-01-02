package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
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
class HistorySearchPagingTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val search = hasContentDescription("搜索")
    private val menu = hasContentDescription("功能菜单")
    private val row = hasText("记录甲") or hasText("记录乙")

    @Test fun historySearchResolvesAnEpisodeBeforeOpeningThePlayer() {
        val episode = """{"title":"记录甲","kid":11,"history":{"oid":101,"business":"pgc","epid":12}}"""
        val fixture = Fixture(page(episode), page(), heartbeat = true)
        withHistorySearch(fixture) {
            fixture.releaseSecond.countDown()
            compose.waitUntil("empty second page returned", 10_000) { fixture.client.dispatcher.runningCallsCount() == 0 }
            assertRows("记录甲")
            compose.onNode(row).performClick()
            await(hasText("BV12"))
            compose.waitUntil("history player season", 10_000) { "season_id=42&ep_id=12" in fixture.requests }
        }
        assertEquals(listOf("history", "pn1", "pn2", "ep_id=12", "season_id=42&ep_id=12"), fixture.requests.toList())
    }

    @Test fun deletingTheOnlyRowKeepsBothPendingResultsOnTheHistoryAccount() {
        val fixture = Fixture(page(A), page(B, B), heartbeat = true)
        withHistorySearch(fixture) {
            assertRows("记录甲")
            deleteFromMenu(0)
            await(hasText("没有数据"))
            assertRows()
            assertEquals(listOf("history", "pn1", "pn2", "delete:archive_11"), fixture.requests.toList())

            fixture.releaseSecond.countDown()
            awaitEmptyPage(fixture)
            assertRows("记录乙", "记录乙")
            compose.onNode(hasText("记录甲")).assertDoesNotExist()
        }
        assertEquals(listOf("history", "pn1", "pn2", "delete:archive_11", "pn3"), fixture.requests.toList())
    }

    @Test fun lastIdenticalRowCanBeSelectedCancelledAndDeletedOnMainWithoutHeartbeat() {
        val fixture = Fixture(page(A, B), page(A), heartbeat = false)
        withHistorySearch(fixture) {
            assertRows("记录甲", "记录乙")
            fixture.releaseSecond.countDown()
            awaitEmptyPage(fixture)
            assertRows("记录甲", "记录乙", "记录甲")
            compose.onAllNodes(row)[2].performTouchInput { longClick() }
            await(hasText("已选: 1"))
            val checks = compose.onAllNodes(row)
            checks.assertCountEquals(3)
            checks[0].assert(!isSelected())
            checks[1].assert(!isSelected())
            checks[2].assertIsSelected()
            compose.onNode(hasContentDescription("取消")).performClick()
            assertRows("记录甲", "记录乙", "记录甲")
            compose.onAllNodes(row and isSelected()).assertCountEquals(0)
            assertEquals(listOf("history", "pn1", "pn2", "pn3"), fixture.requests.toList())

            deleteFromMenu(2)
            assertRows("记录甲", "记录乙")
        }
        assertEquals(listOf("history", "pn1", "pn2", "pn3", "delete:archive_11"), fixture.requests.toList())
    }

    private fun withHistorySearch(fixture: Fixture, verify: () -> Unit) = runBlocking {
        withIsolatedAppGraph(fixture.client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()),
            ))
            graph.sessions.importAccounts(account(100, AccountRole.MAIN))
            if (fixture.heartbeat) graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
            assertEquals(100L, graph.sessions.accountFor(AccountRole.MAIN)?.mid)
            assertEquals(if (fixture.heartbeat) 200L else null, graph.sessions.accountFor(AccountRole.HEARTBEAT)?.mid)
            val incoming = mutableStateOf<AppRoute?>(AppRoute("history"))
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                await(hasText("没有数据"))
                compose.onNodeWithText("全部").assertDoesNotExist()
                compose.onNodeWithText("点击重试").assertIsDisplayed()
                compose.onNodeWithTag("page-frame-title").assertIsDisplayed().assertTextEquals("观看记录")
                compose.waitUntil("history status saved", 10_000) { graph.settings.preferences.value.value("historyPause") == JsonPrimitive(true) }
                compose.onNodeWithText("历史记录功能已关闭").assertDoesNotExist()
                compose.onNodeWithContentDescription("更多").performClick()
                await(hasText("恢复观看记录"))
                compose.onNodeWithText("恢复观看记录").performClick()
                await(hasText("确认恢复"))
                compose.onNodeWithText("取消").performClick()
                await(hasText("确认恢复"), 0)
                assertEquals(listOf("jsonp=jsonp"), fixture.status.toList())
                compose.onNode(search).assertIsDisplayed().performClick()
                await(hasSetTextAction() and isFocused())
                compose.onNode(hasSetTextAction()).performTextReplacement(KEYWORD)
                compose.onNode(search).assertIsDisplayed().performClick()
                compose.waitUntil("second history search request", 10_000) { "pn2" in fixture.requests }
                assertEquals(listOf("history", "pn1", "pn2"), fixture.requests.toList())
                verify()
            } finally {
                fixture.releaseSecond.countDown()
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun awaitEmptyPage(fixture: Fixture) {
        compose.waitUntil("empty third page returned", 10_000) {
            "pn3" in fixture.requests && fixture.client.dispatcher.runningCallsCount() == 0
        }
        compose.onNode(hasText("点击重试")).assertDoesNotExist()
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
        compose.onAllNodes(menu)[index].assertIsDisplayed().performClick()
        val delete = hasText("删除记录")
        await(delete)
        compose.onNode(delete).assertIsDisplayed().performClick()
    }

    private class Fixture(first: String, second: String, val heartbeat: Boolean) {
        val releaseSecond = CountDownLatch(1)
        val status = CopyOnWriteArrayList<String>()
        val requests = CopyOnWriteArrayList<String>()
        private val owner = if (heartbeat) 200 else 100

        val client = OkHttpClient.Builder().readTimeout(65, TimeUnit.SECONDS).addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            val get = request.method == "GET"
            val path = url.encodedPath
            val body = when {
                url.host != "api.bilibili.com" -> reject(request)
                get && path == BiliEndpoints.userInfo ->
                    """{"code":0,"data":{"isLogin":true,"mid":100,"uname":"主账号"}}"""
                get && path == BiliEndpoints.userStatOwner -> """{"code":0,"data":{"dynamic_count":0}}"""
                !request.belongsToOwner() -> reject(request, "Wrong history account")
                get && path == "/x/v2/history/shadow" -> {
                    status += url.encodedQuery.orEmpty()
                    """{"code":0,"data":true}"""
                }
                get && path == BiliEndpoints.pgcInfo -> {
                    val query = url.encodedQuery ?: reject(request)
                    requests += query
                    when (query) {
                        "ep_id=12" -> """{"code":0,"result":{"season_id":42,"episodes":[{"ep_id":12,"cid":120,"bvid":"BV12"}]}}"""
                        "season_id=42&ep_id=12" -> """{"code":-400,"message":"测试剧集"}"""
                        else -> reject(request, "Wrong episode")
                    }
                }
                get && path == BiliEndpoints.historyList -> {
                    requests += "history"
                    page()
                }
                get && path == BiliEndpoints.searchHistory -> {
                    if (url.queryParameterValues("keyword") != listOf(KEYWORD) ||
                        url.queryParameterValues("business") != listOf("all")) reject(request, "Wrong search")
                    val pn = url.queryParameterValues("pn").singleOrNull()
                    requests += "pn$pn"
                    when (pn) {
                        "1" -> first
                        "2" -> {
                            if (!releaseSecond.await(60, TimeUnit.SECONDS)) reject(request, "Second page gate timed out")
                            if (chain.call().isCanceled()) reject(request, "Second page cancelled")
                            second
                        }
                        "3" -> page()
                        else -> reject(request, "Unexpected page")
                    }
                }
                request.method == "POST" && path == BiliEndpoints.delHistory -> {
                    val form = request.body as? FormBody ?: reject(request, "Expected history form")
                    val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
                    if (form.size != 3 || fields.keys != setOf("kid", "jsonp", "csrf") ||
                        fields["csrf"] != "csrf-$owner" || fields["jsonp"] != "jsonp")
                        reject(request, "Invalid history form")
                    requests += "delete:${fields["kid"]}"
                    """{"code":0,"data":{}}"""
                }
                else -> reject(request)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()

        private fun Request.belongsToOwner(): Boolean {
            val session = tag(NetworkSession::class.java) ?: return false
            val cookies = session.cookieHeader(url.toString()).orEmpty().split("; ")
            return session.accessKey == "key-$owner" &&
                cookies.toSet() == setOf("SESSDATA=cookie-$owner", "bili_jct=csrf-$owner")
        }

        private fun reject(request: Request, reason: String = "Unexpected request"): Nothing {
            val message = "$reason: ${request.method} ${request.url.encodedPath}"
            requests += message
            throw IOException(message)
        }
    }

    private companion object {
        const val KEYWORD = "记录"
        const val A = """{"title":"记录甲","kid":11,"history":{"oid":101,"business":"archive"}}"""
        const val B = """{"title":"记录乙","kid":22,"history":{"oid":102,"business":"archive"}}"""

        fun page(vararg rows: String) = """{"code":0,"data":{"list":[${rows.joinToString(",")}]}}"""

        fun account(mid: Int, role: AccountRole) = """{"$mid":{"name":"夹具$mid","type":[${role.ordinal}],
            "accessKey":"key-$mid","cookies":{"SESSDATA":"cookie-$mid","bili_jct":"csrf-$mid"}}}"""
    }
}
