package com.example.piliplus

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BlacklistNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private data class Sent(val request: Request, val key: String?, val cookies: List<String>)
    private val requests = CopyOnWriteArrayList<Sent>()
    private val unexpected = CopyOnWriteArrayList<String>()
    private var retrySecondPage = false
    private var replaceCredentials = false

    @Test fun guestManagesLocalUidsAndExportsTheMergedListWithoutRequests() = withBlacklist(loggedIn = false) { graph ->
        selectTab("在线")
        awaitText("账号未登录")
        compose.onNodeWithText("点击重试").assertIsDisplayed()
        selectTab("本地")
        for (uid in listOf("99", "42")) {
            compose.onNodeWithContentDescription("添加").performClick()
            awaitText("屏蔽用户")
            awaitText("UID")
            enter(uid, "确认")
            awaitText(uid)
        }
        for (choice in listOf("取消", "确认")) {
            compose.onNodeWithText("42").assertIsDisplayed().performTouchInput { longClick() }
            awaitText("确定移除该用户？")
            dialogButton(choice)
            if (choice == "取消") assertEquals(setOf(99L, 42L), graph.settings.preferences.value.blackMids)
        }
        await("local removal") { graph.settings.preferences.value.blackMids == setOf(99L) }
        compose.onNodeWithText("42").assertDoesNotExist()
        compose.onNodeWithText("99").assertIsDisplayed()

        transfer("输入")
        awaitText("输入黑名单")
        enter("[73,73]", "确定")
        awaitText("73")
        compose.onNodeWithText("99").assertIsDisplayed()
        val activity = compose.activity
        val clipboard = compose.runOnUiThread { checkNotNull(activity.getSystemService(ClipboardManager::class.java)) }
        val empty = ClipData.newPlainText("blacklist", "")
        try {
            compose.runOnUiThread { clipboard.setPrimaryClip(empty) }
            transfer("导出至剪贴板")
            await("blacklist copied") {
                compose.runOnUiThread { clipboard.primaryClip?.getItemAt(0)?.text?.isNotEmpty() == true }
            }
            compose.runOnUiThread {
                val clip = checkNotNull(clipboard.primaryClip)
                assertTrue(clip.description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN))
                assertEquals(1, clip.itemCount)
                assertEquals("[\n    99,\n    73\n]", clip.getItemAt(0).text.toString())
            }
        } finally {
            compose.runOnUiThread { clipboard.setPrimaryClip(empty) }
        }
    }

    @Test fun shortOnlinePagesAndFailedThenSuccessfulUnblockMergeOnlySurvivorsOnExit() = withBlacklist(loggedIn = true) { graph ->
        awaitText("42")
        awaitText("99")
        await("first page while still on local tab") { requests.isNotEmpty() }
        assertEquals("1", requests.first().request.url.queryParameter("pn"))
        compose.onNodeWithText("本地").assertIsSelected()
        selectTab("在线")
        awaitText("用户甲")
        awaitText("用户乙")
        assertEquals(2, requests.size)
        unblock("取消")
        assertEquals(2, requests.size)
        unblock("确认")
        await("rejected unblock processed") {
            requests.size == 3 && client.dispatcher.runningCallsCount() == 0 && client.dispatcher.queuedCallsCount() == 0 &&
                compose.onAllNodes(hasText("移除") and isEnabled()).fetchSemanticsNodes().size == 2
        }
        compose.onNodeWithText("用户甲").assertIsDisplayed()
        compose.onNodeWithText("用户乙").assertIsDisplayed()
        selectTab("本地")
        awaitText("42")
        compose.onNodeWithText("99").assertIsDisplayed()
        assertEquals(setOf(42L, 99L), graph.settings.preferences.value.blackMids)

        selectTab("在线")
        unblock("确认")
        awaitText("移除成功")
        await("unblocked UID removed locally before exit") { graph.settings.preferences.value.blackMids == setOf(99L) }
        compose.onNodeWithText("用户甲").assertDoesNotExist()
        compose.onNodeWithText("用户乙").assertIsDisplayed()
        compose.onAllNodesWithText("移除").assertCountEquals(1)
        selectTab("本地")
        awaitText("99")
        compose.onNodeWithText("42").assertDoesNotExist()
        compose.onNodeWithText("73").assertDoesNotExist()
        assertEquals(setOf(99L), graph.settings.preferences.value.blackMids)
    }

    @Test fun sameUidReimportDropsTheOldConfirmationAndMergesOnlyTheNewList() {
        replaceCredentials = true
        withBlacklist(loggedIn = true) { graph ->
            selectTab("在线")
            awaitText("用户乙")
            compose.onAllNodesWithText("移除").onFirst().performClick()
            awaitText("确定将 用户甲 移出黑名单？")
            val confirm = compose.onNode(hasAnyAncestor(isDialog()) and hasText("确认"))
            val oldClick = checkNotNull(confirm.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
            assertEquals(2, requests.size)
            val owner = checkNotNull(graph.sessions.accountFor(AccountRole.MAIN)).roleKey
            // The old button must still be attached when the new credentials become active.
            compose.mainClock.autoAdvance = false
            try {
                graph.sessions.importAccounts("""{"100":{"name":"新凭据","type":[0],"accessKey":"key-300",
                    "cookies":{"SESSDATA":"cookie-300","bili_jct":"csrf-300"}}}""")
                val next = checkNotNull(graph.sessions.accountFor(AccountRole.MAIN))
                assertEquals(100L, next.mid)
                assertTrue(owner != next.roleKey)
                requests.take(2).forEach { (request) ->
                    val old = checkNotNull(request.tag(NetworkSession::class.java))
                    assertNull(old.accessKey)
                    assertNull(old.cookieHeader(request.url.toString()))
                }
                compose.runOnUiThread { assertTrue(oldClick()) }
            } finally {
                compose.mainClock.autoAdvance = true
            }
            await("new owner loaded") { requests.size == 3 }
            selectTab("在线")
            awaitText("用户丙")
            confirm.assertDoesNotExist()
            compose.waitForIdle()
            compose.onNodeWithText("用户丙").assertIsDisplayed()
            compose.onNodeWithText("用户乙").assertDoesNotExist()
            assertEquals(setOf(42L, 99L), graph.settings.preferences.value.blackMids)
        }
    }

    @Test fun onlineLastRowReentryRetriesPageTwoAndKeepsDuplicateRowsWithoutATotal() {
        retrySecondPage = true
        withBlacklist(loggedIn = true) {
            selectTab("在线")
            awaitText("用户1")
            val list = compose.onNode(hasScrollToIndexAction() and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                hasAnyDescendant(hasText("移除")))
            list.performScrollToIndex(19)
            awaitText("用户20")
            await("page two failed") { requests.size == 2 && client.dispatcher.runningCallsCount() == 0 }
            compose.onNodeWithText("点击重试").assertDoesNotExist()
            list.performScrollToIndex(0)
            awaitText("用户1")
            assertEquals(listOf("1", "2"), requests.map { it.request.url.queryParameter("pn") })
            list.performScrollToIndex(19)
            await("page two retried") { requests.size >= 3 }
            await("appended rows") {
                val range = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
                range.value() < range.maxValue() || compose.onNodeWithText("用户73").isDisplayed()
            }
            list.performScrollToIndex(21)
            awaitText("用户73")
            compose.onAllNodesWithText("用户20").assertCountEquals(2).apply {
                onFirst().assertIsDisplayed()
                onLast().assertIsDisplayed()
            }
            await("empty third page") { requests.size == 4 && client.dispatcher.runningCallsCount() == 0 }
        }
    }

    private fun selectTab(label: String) {
        compose.onNodeWithText(label).performClick().assertIsSelected()
    }

    private fun enter(text: String, button: String) {
        compose.onNode(hasAnyAncestor(isDialog()) and hasSetTextAction()).performTextInput(text)
        dialogButton(button)
    }

    private fun dialogButton(label: String) {
        compose.onNode(hasAnyAncestor(isDialog()) and hasText(label)).performClick()
        await("dialog closed") { compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
    }

    private fun transfer(option: String) {
        compose.onNodeWithContentDescription("导入/导出").performClick()
        awaitText("导入/导出黑名单")
        compose.onNode(hasAnyAncestor(isDialog()) and hasText(option)).performClick()
    }

    private fun unblock(choice: String) {
        val buttons = compose.onAllNodesWithText("移除")
        buttons.assertCountEquals(2)
        buttons.onFirst().assertIsEnabled().performClick()
        awaitText("确定将 用户甲 移出黑名单？")
        dialogButton(choice)
    }

    private fun await(reason: String, ready: () -> Boolean) = compose.waitUntil(reason, 10_000) {
        assertEquals("Unexpected HTTP", emptyList<String>(), unexpected.toList())
        ready()
    }

    private fun awaitText(text: String) {
        await(text) {
            compose.onAllNodesWithText(text, useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
        }
        compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun withBlacklist(loggedIn: Boolean, verify: suspend (AppGraph) -> Unit) = runBlocking {
        val expected = when {
            replaceCredentials -> listOf(42L, 99L, 84L)
            retrySecondPage -> listOf(42L, 99L) + (1L..20L) + 73L
            else -> listOf(99L, 73L)
        }
        suspend fun visit(graph: AppGraph) {
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()),
            ))
            if (loggedIn) {
                graph.settings.restoreBlockedUsers(JsonArray(listOf(JsonPrimitive(42), JsonPrimitive(99))))
                graph.sessions.importAccounts("""{"100":{"name":"夹具","type":[0],"accessKey":"key-100",
                    "cookies":{"SESSDATA":"cookie-100","bili_jct":"csrf-100"}}}""")
            }
            assertEquals(if (loggedIn) 100L else null, graph.sessions.accountFor(AccountRole.MAIN)?.mid)
            val entry = routeFromTarget("/blackListPage")
            val incoming = mutableStateOf<AppRoute?>(entry)
            val consumed = mutableListOf<String>()
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme {
                        PiliPlusApp(graph, preferences, incoming.value) {
                            consumed += it
                            incoming.value = null
                        }
                    }
                }
                awaitText("黑名单管理")
                compose.onNodeWithText("本地").assertIsDisplayed().assertIsSelected()
                compose.onNodeWithText("在线").assertIsDisplayed().assertIsNotSelected()
                verify(graph)
                compose.onNodeWithContentDescription("返回").performClick()
                compose.onNodeWithTag("mine-identity").assertIsDisplayed()
                compose.onNodeWithText("黑名单管理").assertDoesNotExist()
                await("only surviving UIDs in preferences after popping the page") {
                    graph.settings.preferences.value.blackMids == expected.toSet()
                }
                assertEquals(JsonArray(expected.map(::JsonPrimitive)),
                    graph.settings.preferences.value.value("blackMids"))
                compose.runOnIdle { assertEquals(listOf(entry.instanceId), consumed) }
            } finally {
                compose.activityRule.scenario.close()
            }
        }
        withIsolatedAppGraphStorage(client) { storage ->
            storage.withGraph(::visit)
            // For a logged-in user the new online UID appears only after the exit write commits.
            if (loggedIn) storage.withGraph { graph ->
                assertEquals(expected, graph.settings.preferences.value.blackMids.toList())
            }
        }
        assertEquals(emptyList<String>(), unexpected.toList())
        if (loggedIn) assertOnlineRequests() else assertTrue(requests.isEmpty())
    }

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val endpoint = request.method + " " + request.url.toString().substringBefore('?')
        // Reimport invalidates the live session tag. Capture what was sent before delivering the response.
        val session = request.tag(NetworkSession::class.java)
        val credential = session?.accessKey
        fun record() {
            requests += Sent(request, credential, session?.cookieHeader(request.url.toString()).orEmpty().split("; ").sorted())
        }
        if (credential != "key-100" && !(replaceCredentials && credential == "key-300")) {
            unexpected += "Unexpected account: $endpoint"
            throw IOException(endpoint)
        }
        val body = when (endpoint) {
            "GET https://api.bilibili.com/x/web-interface/nav" ->
                """{"code":0,"data":{"isLogin":true,"mid":100,"uname":"夹具"}}"""
            "GET https://api.bilibili.com/x/web-interface/nav/stat" -> """{"code":0,"data":{"dynamic_count":0}}"""
            "GET https://api.bilibili.com/x/relation/blacks" -> {
                record()
                val pn = request.url.queryParameter("pn")
                fun row(mid: Int, name: String = "用户$mid") =
                    """{"mid":$mid,"uname":"$name","mtime":1700000000,"face":""}"""
                when {
                    credential == "key-300" -> """{"code":0,"data":{"total":1,"list":[${row(84, "用户丙")}]}}"""
                    !retrySecondPage -> {
                        val user = if (pn == "1") row(42, "用户甲") else row(73, "用户乙")
                        """{"code":0,"data":{"total":2,"list":[$user]}}"""
                    }
                    pn == "1" -> """{"code":0,"data":{"total":21,"list":[${(1..20).joinToString(",") { row(it) }}]}}"""
                    pn == "2" && requests.size == 2 -> """{"code":-500,"message":"续页失败"}"""
                    pn == "2" -> """{"code":0,"data":{"list":[${row(20)},${row(73)}]}}"""
                    else -> """{"code":0,"data":{"list":[]}}"""
                }
            }
            "POST https://api.bilibili.com/x/relation/modify" -> {
                record()
                if (requests.count { it.request.method == "POST" } == 1) """{"code":-500,"message":"移除失败"}"""
                else """{"code":0,"data":{}}"""
            }
            else -> {
                unexpected += endpoint
                throw IOException(endpoint)
            }
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody()).build()
    }.build()

    private fun assertOnlineRequests() {
        val pages = when {
            replaceCredentials -> listOf("1", "2", "1")
            retrySecondPage -> listOf("1", "2", "2", "3")
            else -> listOf("1", "2")
        }
        val methods = List(pages.size) { "GET" } + if (retrySecondPage || replaceCredentials) emptyList() else listOf("POST", "POST")
        assertEquals(methods, requests.map { it.request.method })
        requests.forEachIndexed { index, (request, key, cookies) ->
            val credential = if (replaceCredentials && index == 2) 300 else 100
            assertEquals("key-$credential", key)
            assertEquals(listOf("SESSDATA=cookie-$credential", "bili_jct=csrf-$credential"), cookies)
            val query = if (index < pages.size) {
                assertNull(request.body)
                mapOf("pn" to pages[index], "ps" to "50", "re_version" to "0", "jsonp" to "jsonp", "csrf" to "csrf-$credential")
            } else {
                assertEquals("https://space.bilibili.com", request.header("Origin"))
                assertEquals("https://space.bilibili.com/42/dynamic", request.header("Referer"))
                val pc = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.2 Safari/605.1.15"
                assertEquals(pc, request.header("User-Agent"))
                val form = request.body as FormBody
                val expected = mapOf("fid" to "42", "act" to "6", "re_src" to "11", "gaia_source" to "web_main",
                    "spmid" to "333.1387", "extend_content" to """{"entity":"user","entity_id":42,"fp":"$pc"}""", "csrf" to "csrf-100")
                assertEquals(expected.size, form.size)
                assertEquals(expected, (0 until form.size).associate { form.name(it) to form.value(it) })
                mapOf("statistics" to """{"appId":100,"platform":5}""",
                    "x-bili-device-req-json" to """{"platform":"web","device":"pc","spmid":"333.1387"}""")
            }
            assertEquals(query.size, request.url.querySize)
            assertEquals(query, request.url.queryParameterNames.associateWith { request.url.queryParameter(it) })
        }
    }
}
