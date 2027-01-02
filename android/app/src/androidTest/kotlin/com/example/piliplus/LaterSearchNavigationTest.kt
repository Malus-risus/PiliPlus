package com.example.piliplus

import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.core.network.WbiSigner
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LaterSearchNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val requests = CopyOnWriteArrayList<String>()
    private val unexpected = CopyOnWriteArrayList<String>()
    private var episodeRows = false
    private val row = hasText("命中", substring = true)
    private val remove = hasContentDescription("移除")
    private val search = hasContentDescription("搜索")

    @Test fun shortPagesIgnoreCountAndRemovalUsesDisplayOrderAfterSingleDelete() = withLaterSearch {
        openSingle(1)
        click("取消")
        assertRows(100, 44, 11, 33, 22)
        assertEquals(reads(100), requests.toList())

        openSingle(1)
        assertEquals(reads(100), requests.toList())
        click("确认移除")
        assertRows(100, 44, 33, 22)
        val afterSingle = reads(100) + "100:delete:11"
        assertEquals(afterSingle, requests.toList())

        openBatch()
        assertEquals(afterSingle, requests.toList())
        click("确认")
        assertRows(100, 33)
        afterSingle + "100:delete:44,22"
    }

    @Test fun temporaryMainDropsSingleConfirmation() = changeOwner(reimport = false, batch = false)

    @Test fun temporaryMainDropsBatchConfirmation() = changeOwner(reimport = false, batch = true)

    @Test fun sameMidNewCredentialsDropSingleConfirmation() = changeOwner(reimport = true, batch = false)

    @Test fun sameMidNewCredentialsDropBatchConfirmation() = changeOwner(reimport = true, batch = true)

    @Test fun videoKeepsItsPlaceButDropsTheOldQueueWhenMainChanges() = checkQueues(reimport = false)

    @Test fun renewedCredentialsCannotInheritTheOldVideoQueue() = checkQueues(reimport = true)

    @Test fun laterListResolvesEpisodesAndCoursesWithoutAQueue() = checkEpisodeRows(searching = false)

    @Test fun laterSearchResolvesEpisodesAndCoursesWithoutAQueue() = checkEpisodeRows(searching = true)

    @Test fun laterSearchOpensTheNextEpisodeAndCourseWithTheKeyboardVisibleAfterReturn() =
        checkEpisodeRows(searching = true, keepImeOpen = true)

    private fun checkEpisodeRows(searching: Boolean, keepImeOpen: Boolean = false) {
        episodeRows = true
        withLater {
            val expected = mutableListOf("100:list")
            val grid = hasScrollToIndexAction() and hasAnyDescendant(remove) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
            val invalid = if (searching) "无效跳转" else "列表100"
            if (searching) {
                enterQuery()
                await(hasText(invalid))
                compose.onNode(grid).performScrollToIndex(4)
                expected += listOf("100:search:1", "100:search:2")
                compose.waitUntil("empty second page", 10_000) {
                    assertEquals(emptyList<String>(), unexpected.toList())
                    "100:search:2" in requests && client.dispatcher.runningCallsCount() == 0
                }
                compose.onNode(grid).performScrollToIndex(0)
            }
            click(invalid)
            compose.onNodeWithText(invalid).assertIsDisplayed()
            compose.onNodeWithText("BV4").assertDoesNotExist()
            assertEquals(expected, requests.toList())

            fun open(
                title: String, query: String, season: Int, episode: Int, kind: String = "pgc",
                withIme: Boolean = keepImeOpen,
            ) {
                if (withIme) tapWithKeyboard(compose.onNode(grid), title) else {
                    compose.onNode(grid).performScrollToNode(hasText(title))
                    click(title)
                }
                val path = "200:/$kind/view/web/season?"
                expected += path + query
                expected += path + "season_id=$season&ep_id=$episode"
                await(grid, 0)
                compose.waitUntil("player metadata for $title", 10_000) {
                    assertEquals(emptyList<String>(), unexpected.toList())
                    compose.onAllNodesWithText("测试剧集$episode").fetchSemanticsNodes().isNotEmpty()
                }
                if (kind == "pgc") {
                    await(hasText("BV$episode"))
                    compose.onNodeWithText("BV$episode").assertIsDisplayed()
                }
                compose.onNodeWithText("稍后再看").assertDoesNotExist()
                assertEquals(expected, requests.toList())
                compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
                await(grid)
                compose.onNode(if (searching) hasSetTextAction() else hasTestTag("page-frame-title")).assertIsDisplayed()
                if (keepImeOpen) {
                    val input = compose.onNode(hasSetTextAction()).fetchSemanticsNode()
                    assertEquals(QUERY, input.config[SemanticsProperties.EditableText].text)
                } else if (searching) closeSoftKeyboard()
            }
            open("剧集跳转", "ep_id=12", 42, 12, withIme = false)
            open("整季跳转", "season_id=42", 42, 13)
            open("直接集号", "ep_id=11", 42, 11)
            open("课程跳转", "season_id=5", 5, 52, "pugv")
            if (keepImeOpen) {
                compose.onNode(grid).performScrollToIndex(0)
                compose.onNodeWithText(invalid).assertIsDisplayed()
            }
            expected
        }
    }

    private fun tapWithKeyboard(grid: SemanticsNodeInteraction, title: String) = withInteractiveWindows { automation ->
        fun imeVisible() = automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        // The search field's initial autofocus does not guarantee the IME will reopen on return.
        if (!imeVisible()) compose.onNode(hasSetTextAction()).performTouchInput { click() }
        await(hasSetTextAction() and isFocused())

        fun awaitStable(target: SemanticsNodeInteraction) {
            var previous: Pair<Rect, Rect>? = null
            compose.waitUntil("visible IME and stable search grid for $title", 10_000) {
                val viewport = grid.fetchSemanticsNode().boundsInRoot
                val bounds = target.fetchSemanticsNode().boundsInRoot
                val current = if (imeVisible() && !bounds.isEmpty && bounds.center in viewport) {
                    viewport to bounds
                } else null
                val stable = current != null && current == previous
                previous = current
                stable
            }
        }
        awaitStable(grid)
        grid.performScrollToNode(hasText(title))
        val row = compose.onNodeWithText(title)
        awaitStable(row)
        row.assertIsDisplayed().performTouchInput { click() }
    }

    private fun checkQueues(reimport: Boolean) = withLaterSearch { graph ->
        fun open(credential: Int, aid: Int) {
            compose.onNodeWithText("命中$credential-$aid").performClick()
            await(hasText("BV$aid"))
            await(hasText("稍后再看"))
            compose.waitUntil("media list for $credential", 10_000) {
                assertEquals(emptyList<String>(), unexpected.toList())
                "$credential:queue:$aid" in requests
            }
        }
        open(100, 11)
        val first = reads(100) + "100:queue:11"
        assertEquals(first, requests.toList())
        if (reimport) graph.sessions.importAccounts(account(100, AccountRole.MAIN, credential = 300))
        else graph.sessions.selectTemporarily("200", AccountRole.MAIN)
        await(hasText("稍后再看"), 0)
        compose.onNodeWithText("BV11").assertIsDisplayed()
        assertEquals(first, requests.toList())
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        val next = if (reimport) 300 else 200
        awaitLater(next)
        submitSearch(next)
        open(next, 33)
        first + reads(next) + "$next:queue:33"
    }

    private fun changeOwner(reimport: Boolean, batch: Boolean) = withLaterSearch { graph ->
        if (batch) openBatch() else openSingle(1)
        val sessions = graph.sessions
        val role = AccountRole.MAIN
        val old = checkNotNull(sessions.accountFor(role))
        if (reimport) sessions.importAccounts(account(100, role, credential = 300))
        else sessions.selectTemporarily("200", role)
        val current = checkNotNull(sessions.accountFor(role))
        assertNotEquals(old.roleKey, current.roleKey)
        assertEquals(if (reimport) 100L else 200L, current.mid)
        val credential = if (reimport) 300 else 200
        awaitLater(credential)
        await(hasText(if (batch) BATCH else SINGLE), 0)
        compose.onNodeWithText(if (batch) "确认" else "确认移除").assertDoesNotExist()
        compose.onNode(row).assertDoesNotExist()
        assertEquals(reads(100) + "$credential:list", requests.toList())

        submitSearch(credential)
        val beforeDelete = reads(100) + reads(credential)
        if (batch) openBatch() else openSingle(2)
        assertEquals(beforeDelete, requests.toList())
        if (batch) {
            click("确认")
            assertRows(credential, 11, 33)
            beforeDelete + "$credential:delete:44,22"
        } else {
            click("确认移除")
            assertRows(credential, 44, 11, 22)
            beforeDelete + "$credential:delete:33"
        }
    }

    @Test fun clearAllCannotUseTheNewMainFromAnOldDialog() = staleClear(false)

    @Test fun clearAllCannotUseNewCredentialsForTheSameMidFromAnOldDialog() = staleClear(true)

    private fun staleClear(reimport: Boolean) = withLater { graph ->
        val confirm = compose.onNode(hasAnyAncestor(isDialog()) and hasText("确认") and hasClickAction())
        fun open() {
            click("清空")
            click("清空全部")
            await(hasText("确定清空稍后再看列表吗？"))
            confirm.assertIsDisplayed()
        }
        open()
        val staleClick = checkNotNull(confirm.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        val role = AccountRole.MAIN
        val previous = checkNotNull(graph.sessions.accountFor(role)).roleKey
        compose.mainClock.autoAdvance = false
        try {
            if (reimport) graph.sessions.importAccounts(account(100, role, credential = 300))
            else graph.sessions.selectTemporarily("200", role)
            assertNotEquals(previous, checkNotNull(graph.sessions.accountFor(role)).roleKey)
            compose.runOnUiThread { assertTrue(staleClick()) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
        val next = if (reimport) 300 else 200
        awaitLater(next)
        confirm.assertDoesNotExist()
        val reads = listOf("100:list", "$next:list")
        assertEquals(reads, requests.toList())
        open()
        confirm.performClick()
        await(hasText("全部(0)"))
        compose.onNodeWithText("列表$next").assertDoesNotExist()
        reads + listOf("$next:clear", "$next:list")
    }

    private fun withLaterSearch(verify: suspend (AppGraph) -> List<String>) = withLater { graph ->
        submitSearch(100)
        assertEquals(reads(100), requests.toList())
        verify(graph)
    }

    private fun withLater(verify: suspend (AppGraph) -> List<String>) = runBlocking {
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()),
            ))
            if (episodeRows) graph.settings.setBoolean("enablePlayAll", true)
            graph.sessions.importAccounts(account(100, AccountRole.MAIN))
            graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
            assertEquals(100L, graph.sessions.accountFor(AccountRole.MAIN)?.mid)
            assertEquals(200L, graph.sessions.accountFor(AccountRole.HEARTBEAT)?.mid)
            val expected = try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, null) {} }
                }
                await(hasText("我的100"))
                click("稍后再看")
                awaitLater(100)
                assertEquals(listOf("100:list"), requests.toList())
                verify(graph)
            } finally {
                compose.activityRule.scenario.close()
            }
            assertEquals(expected, requests.toList())
        }
        assertEquals(emptyList<String>(), unexpected.toList())
    }

    private fun awaitLater(credential: Int) {
        await(hasText("列表$credential"))
        await(hasSetTextAction(), 0)
        compose.onNodeWithTag("page-frame-title").assertIsDisplayed().assertTextEquals("稍后再看")
        compose.onNodeWithText("列表$credential").assertIsDisplayed()
    }

    private fun enterQuery() {
        compose.onNode(search).assertIsDisplayed().performClick()
        await(hasSetTextAction() and isFocused())
        val input = compose.onNode(hasSetTextAction()).assertIsDisplayed()
        assertEquals("", input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        input.performTextInput(QUERY)
        assertEquals(QUERY, input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        compose.onNode(search).assertIsDisplayed().performClick()
    }

    private fun submitSearch(credential: Int) {
        enterQuery()
        compose.waitUntil("empty third page for $credential after two short pages", 10_000) {
            assertEquals(emptyList<String>(), unexpected.toList())
            "$credential:search:3" in requests && client.dispatcher.runningCallsCount() == 0
        }
        assertRows(credential, 44, 11, 33, 22)
    }

    private fun assertRows(credential: Int, vararg aids: Int) {
        await(row, aids.size)
        await(remove, aids.size)
        await(hasText(SINGLE) or hasText(BATCH), 0)
        val rows = compose.onAllNodes(row)
        aids.forEachIndexed { index, aid -> rows[index].assertIsDisplayed().assertTextContains("命中$credential-$aid") }
        compose.onNodeWithText("点击重试").assertDoesNotExist()
    }

    private fun openSingle(index: Int) {
        compose.onAllNodes(remove)[index].assertIsDisplayed().performClick()
        await(hasText(SINGLE))
        compose.onNodeWithText(SINGLE).assertIsDisplayed()
        compose.onNodeWithText("确认移除").assertIsDisplayed()
    }

    private fun openBatch() {
        // Click 22 before 44 so neither click order nor numeric order matches the expected resources.
        compose.onAllNodes(row).onLast().assertIsDisplayed().performTouchInput { longClick() }
        await(hasText("已选: 1"))
        compose.onAllNodes(row).onFirst().performClick()
        await(hasText("已选: 2"))
        compose.onNode(hasText("移除") and hasClickAction()).assertIsDisplayed().assertIsEnabled().performClick()
        await(hasText(BATCH))
        compose.onNodeWithText(BATCH).assertIsDisplayed()
        compose.onNodeWithText("确认").assertIsDisplayed()
    }

    private fun click(text: String) {
        compose.onNodeWithText(text).assertIsDisplayed().performClick()
    }

    private fun await(matcher: SemanticsMatcher, count: Int = 1) {
        compose.waitUntil("$count nodes matching $matcher after $requests", 10_000) {
            assertEquals(emptyList<String>(), unexpected.toList())
            compose.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).size == count
        }
    }

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val url = request.url
        fun reject(reason: String): Nothing {
            val message = "$reason: ${request.method} ${url.encodedPath}"
            unexpected += message
            throw IOException(message)
        }
        if (!url.isHttps || url.host != "api.bilibili.com" || url.port != 443) reject("Unexpected host")
        fun response(body: String) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK").body(body.toResponseBody()).build()
        // Exercise the player queue without fetching any media or starting playback.
        if (request.method == "GET" && url.encodedPath == BiliEndpoints.videoIntro) {
            if (episodeRows) reject("Unexpected UGC video")
            return@addInterceptor response("""{"code":-400,"message":"测试视频"}""")
        }
        val session = request.tag(NetworkSession::class.java) ?: reject("Missing session")
        val credential = when (session.accessKey) {
            "key-100" -> 100
            "key-200" -> 200
            "key-300" -> 300
            else -> reject("Unknown credential")
        }
        val mid = if (credential == 300) 100 else credential
        if (session.cookieHeader(url.toString()).orEmpty().split("; ").sorted() !=
            listOf("SESSDATA=cookie-$credential", "bili_jct=csrf-$credential")) reject("Wrong cookies")
        val get = request.method == "GET"
        val data = when {
            get && url.encodedPath == BiliEndpoints.userInfo ->
                """{"isLogin":true,"mid":$mid,"uname":"我的$credential","wbi_img":{
                    "img_url":"https://i.invalid/$IMG.png","sub_url":"https://i.invalid/$SUB.png"}}"""
            get && url.encodedPath == BiliEndpoints.userStatOwner -> """{"dynamic_count":0}"""
            episodeRows && get && (url.encodedPath == BiliEndpoints.pgcInfo || url.encodedPath == BiliEndpoints.pugvInfo) -> {
                requests += "$credential:${url.encodedPath}?${url.encodedQuery}"
                // The player re-reads the resolved season and episode. Stop there, before any stream request.
                if (url.querySize == 2) {
                    val ep = url.queryParameter("ep_id") ?: reject("Missing player episode")
                    return@addInterceptor response("""{"code":-400,"message":"测试剧集$ep"}""")
                }
                if (url.encodedPath == BiliEndpoints.pgcInfo) return@addInterceptor response(
                    """{"code":0,"result":{"season_id":42,"user_status":{"progress":{"last_ep_id":13}},"episodes":[
                        {"ep_id":11,"cid":110,"bvid":"BV11"},{"ep_id":12,"cid":120,"bvid":"BV12"},
                        {"ep_id":13,"cid":130,"bvid":"BV13"}]}}""")
                """{"season_id":5,"user_status":{"progress":{"last_ep_id":52}},"episodes":[
                    {"id":51,"aid":5,"cid":510},{"id":52,"aid":170001,"cid":520}]}"""
            }
            get && url.encodedPath == BiliEndpoints.mediaList -> {
                if (episodeRows) reject("Unexpected watch-later queue")
                val aid = if (credential == 100) 11 else 33
                val expected = mapOf("mobi_app" to "web", "type" to "2", "biz_id" to mid.toString(),
                    "oid" to aid.toString(), "ps" to "20", "direction" to "false", "desc" to "false",
                    "sort_field" to "1", "tid" to "0", "with_current" to "true")
                if (url.querySize != expected.size || expected.any { (k, v) -> url.queryParameterValues(k) != listOf(v) })
                    reject("Wrong queue parameters")
                requests += "$credential:queue:$aid"
                """{"media_list":[{"type":2,"id":$aid,"bv_id":"BV$aid","pages":[{"id":${aid + 100}}]}]}"""
            }
            get && url.encodedPath == BiliEndpoints.seeYouLater -> {
                val key = url.queryParameter("key") ?: reject("Missing key")
                val pn = url.queryParameter("pn") ?: reject("Missing page")
                val wts = url.queryParameter("wts")?.toLongOrNull() ?: reject("Missing WBI timestamp")
                val fields = WbiSigner.sign(mapOf(
                    "pn" to pn, "ps" to 20, "viewed" to 0, "key" to key, "asc" to false,
                    "need_split" to true, "web_location" to 333.881,
                ), WbiSigner.mixinKey(IMG, SUB), wts)
                if (url.querySize != fields.size || fields.any { (k, v) -> url.queryParameterValues(k) != listOf(v) })
                    reject("Wrong watch later query")
                if (key.isEmpty() && pn == "1") {
                    requests += "$credential:list"
                    if ("$credential:clear" in requests) """{"count":0,"list":[]}"""
                    else if (episodeRows) episodePage("列表$credential")
                    else """{"count":1,"list":[{"aid":91,"bvid":"BV91","cid":901,"title":"列表$credential"}]}"""
                } else {
                    if (key != QUERY) reject("Unexpected keyword")
                    requests += "$credential:search:$pn"
                    if (episodeRows) when (pn) {
                        "1" -> episodePage("无效跳转")
                        "2" -> page(credential)
                        else -> reject("Unexpected search page $pn")
                    } else when (pn) {
                        "1" -> page(credential, 44)
                        "2" -> page(credential, 11, 33, 22)
                        "3" -> page(credential)
                        else -> reject("Unexpected search page $pn")
                    }
                }
            }
            request.method == "POST" && url.encodedPath == BiliEndpoints.toViewClear -> {
                val form = request.body as? FormBody ?: reject("Missing clear form")
                if (url.querySize != 0 || form.size != 1 || form.name(0) != "csrf" || form.value(0) != "csrf-$credential")
                    reject("Wrong clear form")
                requests += "$credential:clear"
                "{}"
            }
            request.method == "POST" && url.encodedPath == BiliEndpoints.toViewDel -> {
                val form = request.body as? FormBody ?: reject("Expected removal form")
                val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
                val resources = fields["resources"] ?: reject("Missing resources")
                if (url.querySize != 0 || form.size != 2 || fields["csrf"] != "csrf-$credential")
                    reject("Wrong removal form")
                requests += "$credential:delete:$resources"
                "{}"
            }
            else -> reject("Unexpected request")
        }
        response("""{"code":0,"data":$data}""")
    }.build()

    private companion object {
        const val QUERY = "稍后 + 甲"
        const val SINGLE = "即将移除该视频，确定是否移除"
        const val BATCH = "确认删除所选稍后再看吗？"
        const val IMG = "7cd084941338484aae1ad9425b84077c"
        const val SUB = "4932caff0ff746eab6f01bf08b70ac45"

        fun reads(id: Int) = listOf("$id:list", "$id:search:1", "$id:search:2", "$id:search:3")

        fun episodePage(invalid: String) = """{"count":5,"list":[
            {"aid":4,"cid":40,"bvid":"BV4","title":"$invalid","is_pgc":true,"redirect_url":"https://www.bilibili.com/video/av4"},
            {"aid":2,"cid":20,"title":"剧集跳转","is_pgc":true,"redirect_url":"https://www.bilibili.com/bangumi/play/ep12"},
            {"aid":3,"cid":30,"title":"整季跳转","is_pgc":true,"redirect_url":"https://www.bilibili.com/bangumi/play/ss42"},
            {"aid":1,"cid":10,"title":"直接集号 第1话","is_pgc":true,"bangumi":{"ep_id":11,"season":{"title":"直接集号"}},"redirect_url":"/play/ep99"},
            {"aid":5,"cid":50,"title":"课程跳转","is_pugv":true}]}"""

        fun page(credential: Int, vararg aids: Int) = aids.joinToString(",", """{"count":1,"list":[""", "]}") { aid ->
            """{"aid":$aid,"bvid":"BV$aid","cid":${aid + 100},"title":"命中$credential-$aid"}"""
        }

        fun account(mid: Int, role: AccountRole, credential: Int = mid) = """{"$mid":{"name":"夹具$mid","type":[${role.ordinal}],
            "accessKey":"key-$credential","cookies":{"SESSDATA":"cookie-$credential","bili_jct":"csrf-$credential"}}}"""
    }
}
