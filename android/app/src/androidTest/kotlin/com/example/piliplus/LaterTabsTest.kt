package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.core.network.WbiSigner
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LaterTabsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val calls = AtomicInteger()
    private val requests = CopyOnWriteArrayList<String>()
    private val unexpected = CopyOnWriteArrayList<String>()
    private var count = 2

    @Test fun sortingUnfinishedReloadsOnlyThatTabAndBothOrdersSurviveSwitching() = withLater {
        openUnfinished()
        click("最近添加")
        menuItem("最近添加")
        menuItem("最早添加").performClick()
        displayed("未完最早")
        selected("未看完(1)", "最早添加")
        val sorted = listOf(ALL, UNFINISHED, OLDEST)
        assertEquals(sorted, requests.toList())

        click("全部(2)")
        selected("全部(2)", "最近添加")
        displayed("全部未完")
        displayed("已看视频")
        assertEquals(sorted, requests.toList())

        click("未看完(1)")
        selected("未看完(1)", "最早添加")
        displayed("未完最早")
        compose.onNodeWithText("未完最近").assertIsNotDisplayed()
        assertEquals(sorted, requests.toList())
    }

    @Test fun clearingWatchedRequiresConfirmationAndRefreshesBothVisitedTabs() = withLater {
        openUnfinished()
        val beforeCancel = calls.get()
        clearWatched("取消")
        selected("未看完(1)", "最近添加")
        displayed("全部(2)")
        displayed("未完最近")
        assertEquals(beforeCancel, calls.get())
        assertEquals(listOf(ALL, UNFINISHED), requests.toList())

        clearWatched("确认")
        displayed("未完刷新")
        displayed("全部(1)")
        selected("未看完(1)", "最近添加")
        // Both refreshes must happen before revisiting the other tab, in either order.
        val afterClear = requests.toList()
        assertEquals(listOf(ALL, UNFINISHED, CLEAR), afterClear.take(3))
        assertEquals(listOf(ALL, UNFINISHED).sorted(), afterClear.drop(3).sorted())
        click("全部(1)")
        selected("全部(1)", "最近添加")
        displayed("全部刷新")
        compose.onNodeWithText("已看视频").assertIsNotDisplayed()
        assertEquals(afterClear, requests.toList())
    }

    @Test fun failedInvalidClearKeepsOrderedRowsThenClearAllRefreshesOnlyTheVisitedTab() = withLater {
        fun originalRows() {
            selected("全部(2)", "最近添加")
            displayed("未看完").assertIsNotSelected()
            val rows = compose.onAllNodes(hasText("全部未完") or hasText("已看视频"))
            rows.assertCountEquals(2)
            rows[0].assertIsDisplayed().assertTextContains("全部未完")
            rows[1].assertIsDisplayed().assertTextContains("已看视频")
            compose.onAllNodesWithContentDescription("移除").assertCountEquals(2)
        }
        originalRows()
        clear("清空失效", "确定清空已失效视频吗？", listOf(ALL))
        displayed(FAILED)
        originalRows()
        val afterFailure = listOf(ALL, INVALID)
        assertEquals(afterFailure, requests.toList())

        clear("清空全部", "确定清空稍后再看列表吗？", afterFailure)
        selected("全部(0)", "最近添加")
        displayed("未看完").assertIsNotSelected()
        displayed("没有数据")
        displayed("点击重试")
        compose.onNodeWithText("全部未完").assertDoesNotExist()
        compose.onNodeWithText("已看视频").assertDoesNotExist()
        compose.onNodeWithContentDescription("移除").assertDoesNotExist()
        assertEquals(afterFailure + listOf(CLEAR_ALL, ALL), requests.toList())
    }

    @Test fun switchingTabsClearsSelectionAndKeepsSeasonTitleSeparateFromTheEpisode() = withLater(size = 3) {
        val season = displayed("测试番剧")
        season.assertTextContains("第3话").assertTextContains("番剧")
        compose.onNodeWithText("测试番剧 第3话").assertDoesNotExist()
        season.performTouchInput { longClick() }
        displayed("已选: 1")
        displayed("测试番剧").assertIsSelected()
        openUnfinished()
        compose.onNodeWithText("已选: 1").assertDoesNotExist()
        click("全部(3)")
        selected("全部(3)", "最近添加")
        displayed("测试番剧").assert(!isSelected())
        compose.onNodeWithText("已选: 1").assertDoesNotExist()
        assertEquals(listOf(ALL, UNFINISHED), requests.toList())
    }

    @Test fun eachTabRestoresItsOwnScrollPosition() = withLater(size = 20) {
        fun list(prefix: String) = displayed(hasScrollToIndexAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
            hasAnyDescendant(hasText(prefix, substring = true)))
        fun position(prefix: String, expected: Float? = null): Float {
            val grid = list(prefix)
            fun offset() = grid.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            compose.waitUntil("$prefix scroll position ${expected ?: "> 0"}", 10_000) {
                if (expected == null) offset() > 0f else offset() == expected
            }
            return offset()
        }
        list("全部条目").performScrollToIndex(15)
        displayed("全部条目16")
        val all = position("全部条目")
        assertTrue(all > 0f)
        openUnfinished()
        assertEquals(0f, position("未完条目", 0f), 0f)
        list("未完条目").performScrollToIndex(4)
        displayed("未完条目6")
        val unfinished = position("未完条目")
        assertTrue(unfinished > 0f && unfinished < all)
        click("全部(20)")
        selected("全部(20)", "最近添加")
        displayed("全部条目16")
        assertEquals(all, position("全部条目", all), 0f)
        click("未看完(19)")
        selected("未看完(19)", "最近添加")
        displayed("未完条目6")
        assertEquals(unfinished, position("未完条目", unfinished), 0f)
        assertEquals(listOf(ALL, UNFINISHED), requests.toList())
    }

    private fun withLater(size: Int = 2, verify: () -> Unit) = runBlocking {
        count = size
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(2))), "mineTabs" to JsonArray(emptyList()),
            ))
            graph.sessions.importAccounts(account(100, AccountRole.MAIN))
            graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
            assertEquals(100L, graph.sessions.accountFor(AccountRole.MAIN)?.mid)
            assertEquals(200L, graph.sessions.accountFor(AccountRole.HEARTBEAT)?.mid)
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, null) {} }
                }
                displayed("我的100")
                click("稍后再看")
                selected("全部($size)", "最近添加")
                displayed("未看完").assertIsNotSelected()
                compose.onNodeWithText("未看").assertDoesNotExist()
                compose.onNodeWithText("已看").assertDoesNotExist()
                displayed("全部未完")
                displayed("已看视频")
                assertEquals(listOf(ALL), requests.toList())
                verify()
            } finally {
                compose.activityRule.scenario.close()
            }
        }
        assertEquals(emptyList<String>(), unexpected.toList())
    }

    private fun openUnfinished() {
        click("未看完")
        selected("未看完(${count - 1})", "最近添加")
        displayed("全部($count)").assertIsNotSelected()
        displayed("未完最近")
        compose.onNodeWithText("已看视频").assertIsNotDisplayed()
        assertEquals(listOf(ALL, UNFINISHED), requests.toList())
    }

    private fun clearWatched(action: String) =
        clear("清空看完", "确定清空已看完视频吗？", listOf(ALL, UNFINISHED), action)

    private fun clear(option: String, prompt: String, before: List<String>, action: String = "确认") {
        click("清空")
        menuItem("清空失效")
        menuItem("清空看完")
        menuItem("清空全部")
        menuItem(option).performClick()
        displayed(hasAnyAncestor(isDialog()) and hasText(prompt))
        assertEquals(before, requests.toList())
        compose.onNode(hasAnyAncestor(isDialog()) and hasText(action) and hasClickAction())
            .assertIsDisplayed().performClick()
        compose.waitUntil("clear confirmation dismissed", 10_000) {
            compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun selected(tab: String, order: String) {
        displayed(hasText(tab) and isSelected()).assertIsSelected()
        displayed(order)
    }

    private fun menuItem(label: String) = displayed(hasAnyAncestor(isPopup()) and hasText(label) and hasClickAction())

    private fun click(label: String) = displayed(label).performClick()

    private fun displayed(label: String) = displayed(hasText(label))

    private fun displayed(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        compose.waitUntil("$matcher after $requests", 10_000) {
            assertEquals(emptyList<String>(), unexpected.toList())
            compose.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1 &&
                compose.onNode(matcher).isDisplayed()
        }
        return compose.onNode(matcher).assertIsDisplayed()
    }

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        calls.incrementAndGet()
        val request = chain.request()
        val url = request.url
        fun response(body: String) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK").body(body.toResponseBody()).build()
        fun reject(reason: String): Nothing {
            val message = "$reason: ${request.method} ${url.encodedPath}"
            unexpected += message
            throw IOException(message)
        }
        if (!url.isHttps || url.host != "api.bilibili.com" || url.port != 443) reject("Wrong host")
        val session = request.tag(NetworkSession::class.java) ?: reject("Missing session")
        if (session.accessKey != "key-100" || session.cookieHeader(url.toString()).orEmpty().split("; ").sorted() !=
            listOf("SESSDATA=cookie-100", "bili_jct=csrf-100")) reject("Wrong MAIN")
        val get = request.method == "GET"
        val data = when {
            get && url.encodedPath == BiliEndpoints.userInfo ->
                """{"isLogin":true,"mid":100,"uname":"我的100","wbi_img":{
                    "img_url":"https://i.invalid/$IMG.png","sub_url":"https://i.invalid/$SUB.png"}}"""
            get && url.encodedPath == BiliEndpoints.userStatOwner -> """{"dynamic_count":0}"""
            get && url.encodedPath == BiliEndpoints.seeYouLater -> {
                val viewed = url.queryParameter("viewed")
                val asc = url.queryParameter("asc")
                val wts = url.queryParameter("wts")?.toLongOrNull() ?: reject("Missing WBI timestamp")
                val expected = WbiSigner.sign(mapOf(
                    "pn" to 1, "ps" to 20, "viewed" to viewed, "key" to "", "asc" to asc,
                    "need_split" to true, "web_location" to 333.881,
                ), WbiSigner.mixinKey(IMG, SUB), wts)
                if (url.querySize != expected.size || expected.any { (k, v) -> url.queryParameterValues(k) != listOf(v) })
                    reject("Wrong list query")
                val read = "$viewed:$asc"
                if (read !in setOf(ALL, UNFINISHED, OLDEST)) reject("Unexpected tab/order $read")
                requests += read
                if (CLEAR_ALL in requests) """{"count":0,"list":[]}""" else page(read, CLEAR in requests)
            }
            request.method == "POST" && url.encodedPath == BiliEndpoints.toViewClear -> {
                val form = request.body as? FormBody ?: reject("Expected clear form")
                val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
                if (url.querySize != 0 || form.size != fields.size) reject("Unexpected query or repeated field")
                val csrf = mapOf("csrf" to "csrf-100")
                when (fields) {
                    csrf + ("clean_type" to "1") -> {
                        requests += INVALID
                        return@addInterceptor response("""{"code":-500,"message":"$FAILED"}""")
                    }
                    csrf + ("clean_type" to "2") -> requests += CLEAR
                    csrf -> requests += CLEAR_ALL
                    else -> reject("Wrong clear form")
                }
                "{}"
            }
            else -> reject("Unexpected request")
        }
        response("""{"code":0,"data":$data}""")
    }.build()

    private fun page(read: String, cleared: Boolean): String {
        val first = when {
            read == ALL -> if (cleared) "全部刷新" else "全部未完"
            cleared -> "未完刷新"
            read == OLDEST -> "未完最早"
            else -> "未完最近"
        }
        val rows = (1..count).filter { it != 2 || read == ALL && !cleared }
        return rows.joinToString(",", """{"count":${rows.size},"list":[""", "]}") { id ->
            if (id == 3 && count == 3) return@joinToString """{"aid":3,"cid":103,"title":"测试番剧 第3话",
                "is_pgc":true,"pgc_label":"番剧","bangumi":{"ep_id":33,"season":{"title":"测试番剧"}}}"""
            val title = when (id) {
                1 -> first
                2 -> "已看视频"
                else -> if (read == ALL) "全部条目$id" else "未完条目$id"
            }
            """{"aid":$id,"bvid":"BV$id","cid":${id + 100},"title":"$title","duration":60,"progress":${if (id == 2) -1 else 5}}"""
        }
    }

    private companion object {
        const val ALL = "0:false"
        const val UNFINISHED = "2:false"
        const val OLDEST = "2:true"
        const val INVALID = "clear:1"
        const val CLEAR = "clear:2"
        const val CLEAR_ALL = "clear:all"
        const val FAILED = "清空失效视频失败"
        const val IMG = "7cd084941338484aae1ad9425b84077c"
        const val SUB = "4932caff0ff746eab6f01bf08b70ac45"

        fun account(mid: Int, role: AccountRole) = """{"$mid":{"name":"夹具$mid","type":[${role.ordinal}],
            "accessKey":"key-$mid","cookies":{"SESSDATA":"cookie-$mid","bili_jct":"csrf-$mid"}}}"""
    }
}
