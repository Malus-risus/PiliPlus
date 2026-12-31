package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.data.grpcPayload
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SystemNoticeNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val fixture = Fixture()

    @Test fun inboxOpensSystemNoticesAndClearsOnlyTheirBadge() = withNotices(inbox = true) {
        awaitText(" 17 ")
        awaitText(" 23 ")
        compose.onNodeWithText(" 31 ", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("收到的赞").performClick()
        awaitText("已禁用")
        assertEquals(emptyList<String>(), fixture.pages.toList())
        compose.onNodeWithText("系统通知").performClick()
        await("system list and acknowledgement") { fixture.pages.size == 3 && fixture.reads.size == 1 }
        assertRows("甲", "乙", "丙")
        compose.onNodeWithContentDescription("返回").performClick()
        awaitText("回复我的")
        awaitText(" 17 ")
        compose.onNodeWithText(" 23 ", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(listOf("100:500"), fixture.reads.toList())
        assertEquals(listOf(100), fixture.badges.toList())
    }

    @Test fun pullRefreshStartsWithoutTheOldCursorAndAcknowledgesOnlyTheNewHead() = withNotices {
        await("initial pagination and read") { fixture.pages.size == 3 && fixture.reads.size == 1 && fixture.idle() }
        assertRows("甲", "乙", "丙")
        compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("通知甲")))
            .performTouchInput { swipeDown() }
        await("refreshed pagination and read") { fixture.pages.size >= 5 && fixture.reads.size >= 2 && fixture.idle() }
        assertRows("丁")
        assertEquals(listOf("100:first", "100:400", "100:300", "100:first", "100:600"), fixture.pages.toList())
        assertEquals(listOf("100:500", "100:600"), fixture.reads.toList())
    }

    @Test fun reachingTheLastRowAgainRetriesTheSameCursorWithoutReAcknowledgingTheHead() {
        fixture.failAppend = true
        withNotices {
            awaitText("通知甲")
            val list = compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("12:00")))
            list.performScrollToIndex(19)
            await("failed continuation") { fixture.pages.size == 2 && fixture.reads.size == 1 && fixture.idle() }
            awaitText("通知乙")
            compose.onNodeWithText("点击重试").assertDoesNotExist()
            list.performScrollToIndex(0)
            awaitText("通知甲")
            assertEquals(listOf("100:first", "100:400"), fixture.pages.toList())
            list.performScrollToIndex(19)
            await("retried continuation and empty last page") { fixture.pages.size >= 4 && fixture.idle() }
            list.performScrollToIndex(20)
            awaitText("通知丙")
            assertEquals(listOf("100:first", "100:400", "100:400", "100:300"), fixture.pages.toList())
            assertEquals(listOf("100:500"), fixture.reads.toList())
        }
    }

    @Test fun aNoticeLinkNavigatesOnTapButOnlyOffersDeletionOnLongPress() {
        fixture.link = true
        withNotices {
            awaitText("查看缓存")
            val link = compose.onNodeWithText("查看缓存", useUnmergedTree = true)
            link.performTouchInput { click() }
            awaitText("离线缓存")
            compose.onNodeWithContentDescription("返回").performClick()
            awaitText("查看缓存")
            link.performTouchInput { longClick() }
            awaitText("确定删除该通知?")
            compose.onNode(hasAnyAncestor(isDialog()) and hasText("取消")).performClick()
            compose.onNodeWithTag("page-frame-title").assertIsDisplayed().assertTextEquals("系统通知")
            link.assertIsDisplayed()
            assertEquals(emptyList<Int>(), fixture.deletes.toList())
        }
    }

    @Test fun failedRefreshClearsTheOldRowsAndRetryReadsOnlyTheNewHead() {
        fixture.failRefresh = true
        withNotices {
            await("initial cursor and acknowledgement") { fixture.pages.size == 3 && fixture.reads.size == 1 && fixture.idle() }
            assertRows("甲", "乙", "丙")
            compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("通知甲")))
                .performTouchInput { swipeDown() }
            awaitText("通知刷新失败")
            assertRows()
            assertEquals(listOf("100:500"), fixture.reads.toList())
            compose.onNodeWithText("点击重试").performClick()
            await("fresh head after retry") { fixture.pages.size >= 6 && fixture.reads.size >= 2 && fixture.idle() }
            assertRows("丁")
            awaitText("null")
            assertEquals(listOf("100:first", "100:400", "100:300", "100:first", "100:first", "100:600"), fixture.pages.toList())
            assertEquals(listOf("100:500", "100:600"), fixture.reads.toList())
        }
    }

    @Test fun lastRowPagesAutomaticallyAndOnlyTheConfirmedOccurrenceIsRemovedOnSuccess() = withNotices {
        await("empty page and first-row acknowledgement") {
            fixture.pages.size >= 3 && fixture.reads.isNotEmpty() && fixture.idle()
        }
        assertRows("甲", "乙", "丙")
        deleteThird("取消")
        assertRows("甲", "乙", "丙")
        assertEquals(0, fixture.deletes.size)

        deleteThird("确认")
        awaitText(DELETE_ERROR)
        assertRows("甲", "乙", "丙")
        assertEquals(listOf(100), fixture.deletes.toList())

        deleteThird("确认")
        awaitText("删除成功")
        assertRows("甲", "乙")
        compose.onNodeWithText("通知丙").assertDoesNotExist()
        assertEquals(listOf("100:first", "100:400", "100:300"), fixture.pages.toList())
        assertEquals(listOf("100:500"), fixture.reads.toList())
        assertEquals(listOf(100, 100), fixture.deletes.toList())
    }

    @Test fun identicalNotificationAcrossPagesCanBeRemovedByPosition() {
        fixture.repeatFirst = true
        withNotices {
            await("repeated notice and final cursor") { fixture.pages.size >= 3 && fixture.reads.isNotEmpty() && fixture.idle() }
            assertRows("甲", "乙", "甲")
            deleteThird("确认", "甲")
            awaitText("删除成功")
            assertRows("甲", "乙")
            assertEquals(listOf("100:first", "100:400", "100:500"), fixture.pages.toList())
            assertEquals(listOf("100:500"), fixture.reads.toList())
            assertEquals(listOf(100), fixture.deletes.toList())
        }
    }

    @Test fun lateFirstPageCannotReplaceTheNewMainListOrAcknowledgeItsCursorAsTheNewMain() =
        withNotices(holdFirst = true) { graph ->
            await("first MAIN request blocked") { fixture.pages.isNotEmpty() }
            assertEquals(listOf("100:first"), fixture.pages.toList())
            graph.sessions.selectTemporarily("200", AccountRole.MAIN)
            assertEquals(200L, graph.sessions.accountFor(AccountRole.MAIN)?.mid)
            await("new MAIN page, continuation and acknowledgement") {
                "200:800" in fixture.pages && fixture.reads.isNotEmpty()
            }
            assertRows("丁")
            assertEquals(listOf("200:800"), fixture.reads.toList())

            fixture.releaseFirst.countDown()
            // The retained entry's old VM must finish parsing as A before checking B's screen.
            await("original MAIN acknowledgement") { fixture.reads.size >= 2 && fixture.idle() }
            compose.waitForIdle()
            assertRows("丁")
            assertEquals(listOf("100:first", "200:first", "200:800"), fixture.pages.toList())
            assertEquals(listOf("200:800", "100:500"), fixture.reads.toList())
            assertEquals(0, fixture.deletes.size)
        }

    private fun withNotices(holdFirst: Boolean = false, inbox: Boolean = false, verify: (AppGraph) -> Unit) = runBlocking {
        if (!holdFirst) fixture.releaseFirst.countDown()
        withIsolatedAppGraph(fixture.client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()),
                "disableLikeMsg" to JsonPrimitive(true),
            ))
            graph.sessions.importAccounts(account(100, AccountRole.MAIN))
            graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
            assertEquals(100L, graph.sessions.accountFor(AccountRole.MAIN)?.mid)
            val entry = routeFromTarget(if (inbox) "/whisper" else "/sysMsg")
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
                await("system notice page title") {
                    compose.onAllNodes(hasTestTag("page-frame-title") and hasText(if (inbox) "消息" else "系统通知"))
                        .fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
                }
                verify(graph)
                compose.runOnIdle { assertEquals(listOf(entry.instanceId), consumed) }
            } finally {
                fixture.releaseFirst.countDown()
                compose.activityRule.scenario.close()
            }
        }
        assertEquals("Unexpected HTTP requests", emptyList<String>(), fixture.unexpected.toList())
    }

    private fun await(reason: String, ready: () -> Boolean) = compose.waitUntil(reason, 10_000) {
        assertEquals("Unexpected HTTP requests", emptyList<String>(), fixture.unexpected.toList())
        ready()
    }

    private fun awaitText(text: String) {
        await(text) {
            compose.onAllNodesWithText(text, useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
        }
        compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
    }

    private fun assertRows(vararg content: String) {
        compose.onNodeWithTag("page-frame-title").assertIsDisplayed().assertTextEquals("系统通知")
        val rows = compose.onAllNodes(hasText("甲") or hasText("乙") or hasText("丙") or hasText("丁"),
            useUnmergedTree = true)
        await("notice rows " + content.joinToString()) {
            rows.fetchSemanticsNodes(atLeastOneRootRequired = false).size == content.size
        }
        val titles = compose.onAllNodes(hasText("通知甲") or hasText("通知乙") or hasText("通知丙") or hasText("通知丁"),
            useUnmergedTree = true)
        content.forEachIndexed { index, text ->
            rows[index].assertIsDisplayed().assertTextEquals(text)
            titles[index].assertIsDisplayed().assertTextEquals("通知$text")
        }
    }

    private fun deleteThird(button: String, title: String = "丙") {
        compose.onAllNodesWithText("通知$title", useUnmergedTree = true).onLast().assertIsDisplayed().performTouchInput { longClick() }
        awaitText("确定删除该通知?")
        val dialog = hasAnyAncestor(isDialog())
        compose.onNode(dialog and hasText("取消")).assertIsDisplayed()
        compose.onNode(dialog and hasText("确认")).assertIsDisplayed()
        compose.onNode(dialog and hasText(button)).performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
    }

    private class Fixture {
        var repeatFirst = false
        var failRefresh = false
        val badges = CopyOnWriteArrayList<Int>()
        val pages = CopyOnWriteArrayList<String>()
        val reads = CopyOnWriteArrayList<String>()
        val deletes = CopyOnWriteArrayList<Int>()
        val unexpected = CopyOnWriteArrayList<String>()
        val releaseFirst = CountDownLatch(1)
        var failAppend = false
        var link = false

        val client = OkHttpClient.Builder().readTimeout(65, TimeUnit.SECONDS).addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            val session = request.tag(NetworkSession::class.java) ?: reject(request, "Missing session")
            val mid = when (session.accessKey) {
                "key-100" -> 100
                "key-200" -> 200
                else -> reject(request, "Unexpected account")
            }
            val cookies = session.cookieHeader(url.toString()).orEmpty().split("; ").sorted()
            if (cookies != listOf("SESSDATA=cookie-$mid", "bili_jct=csrf-$mid")) reject(request, "Wrong cookies")
            val endpoint = url.toString().substringBefore('?')
            val body = when (request.method + " " + endpoint) {
                "GET https://api.bilibili.com" + BiliEndpoints.userInfo ->
                    """{"code":0,"data":{"isLogin":true,"mid":$mid,"uname":"夹具$mid"}}"""
                "GET https://api.bilibili.com" + BiliEndpoints.userStatOwner -> """{"code":0,"data":{"dynamic_count":0}}"""
                "GET " + BiliEndpoints.sessionList -> """{"code":0,"data":{"session_list":[],"has_more":0}}"""
                "POST https://app.bilibili.com/bilibili.im.interface.v1.ImInterface/GetTotalUnread" -> {
                    val bytes = Buffer().also { request.body!!.writeTo(it) }.readByteArray()
                    if (request.header("authorization") != "identify_v1 key-$mid" ||
                        !grpcPayload(bytes).contentEquals(byteArrayOf(8, 2, 16, 1))) reject(request, "Wrong unread request")
                    badges += mid
                    val feed = grpcProto(1 to grpcProto(1 to "reply", 2 to 17),
                        1 to grpcProto(1 to "sys_msg", 2 to 23), 1 to grpcProto(1 to "like", 2 to 31))
                    return@addInterceptor Response.Builder().request(request).protocol(Protocol.HTTP_2)
                        .code(200).message("OK").header("grpc-status", "0")
                        .body(grpcFrame(grpcProto(2 to feed)).toResponseBody()).build()
                }
                "GET ${SYS}query_notify_list" -> {
                    val cursor = url.queryParameter("cursor")
                    request.checkQuery(buildMap {
                        put("page_size", "20")
                        put("mobi_app", "web")
                        put("build", "0")
                        put("web_location", "333.40164")
                        if (cursor != null) put("cursor", cursor)
                    })
                    val key = "$mid:${cursor ?: "first"}"
                    pages += key
                    when (mid to cursor) {
                        100 to null -> {
                            if (!releaseFirst.await(60, TimeUnit.SECONDS)) reject(request, "First page timed out")
                            when (pages.count { it == key }) {
                                1 -> when {
                                    failAppend -> page(row(11, 500, "甲"),
                                        *(1..18).map { row(100 + it, 500 - it, "中间$it") }.toTypedArray(),
                                        row(22, 400, "乙"))
                                    link -> page(row(11, 500, "#{查看缓存}{bilibili://download}"), row(22, 400, "乙"))
                                    else -> page(row(11, 500, "甲"), row(22, 400, "乙"))
                                }
                                2 -> if (failRefresh) """{"code":-500,"message":"通知刷新失败"}""" else page(row(33, 600, "丁"))
                                else -> page("""{"id":33,"cursor":600,"title":"通知丁","content":"丁"}""")
                            }
                        }
                        100 to "400" -> when {
                            failAppend && pages.count { it == key } == 1 -> """{"code":-500,"message":"续页失败"}"""
                            repeatFirst -> page(row(11, 500, "甲"))
                            else -> page(row(11, 300, "丙"))
                        }
                        100 to "500" -> if (repeatFirst) page() else reject(request, "Unexpected page $key")
                        200 to null -> page(row(11, 800, "丁"))
                        100 to "300", 100 to "600", 200 to "800" -> page()
                        else -> reject(request, "Unexpected page $key")
                    }
                }
                "GET ${SYS}update_cursor" -> {
                    val cursor = if (mid == 200) "800" else if (pages.count { it == "100:first" } > 1) "600" else "500"
                    request.checkQuery(mapOf("csrf" to "csrf-$mid", "cursor" to cursor))
                    reads += "$mid:$cursor"
                    OK
                }
                "POST ${SYS}del_notify_list" -> {
                    request.checkQuery(mapOf("csrf" to "csrf-$mid", "mobi_app" to "android"))
                    val payload = request.body ?: reject(request, "Missing JSON")
                    if (payload.contentType()?.toString()?.substringBefore(';') != "application/json")
                        reject(request, "Expected JSON")
                    val raw = Buffer().also { payload.writeTo(it) }.readUtf8()
                    val expected = Json.parseToJsonElement(
                        """{"csrf":"csrf-$mid","ids":[11],"station_ids":[],"type":4,"mobi_app":"android"}""")
                    if (runCatching { Json.parseToJsonElement(raw) }.getOrNull() != expected)
                        reject(request, "Wrong deletion JSON")
                    deletes += mid
                    if (!repeatFirst && deletes.size == 1) """{"code":-500,"message":"$DELETE_ERROR"}""" else OK
                }
                else -> reject(request, "Unexpected endpoint")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()

        fun idle() = client.dispatcher.runningCallsCount() == 0 && client.dispatcher.queuedCallsCount() == 0

        private fun Request.checkQuery(expected: Map<String, String>) {
            if (url.querySize != expected.size || expected.any { (key, value) -> url.queryParameterValues(key) != listOf(value) })
                reject(this, "Wrong query fields " + url.queryParameterNames)
        }

        private fun reject(request: Request, reason: String): Nothing {
            val message = "$reason: ${request.method} ${request.url.encodedPath}"
            unexpected += message
            throw IOException(message)
        }
    }

    private companion object {
        const val SYS = "https://message.bilibili.com/x/sys-msg/"
        const val OK = """{"code":0,"data":{}}"""
        const val DELETE_ERROR = "通知删除失败"

        fun account(mid: Int, role: AccountRole) = """{"$mid":{"name":"夹具$mid","type":[${role.ordinal}],
            "accessKey":"key-$mid","cookies":{"SESSDATA":"cookie-$mid","bili_jct":"csrf-$mid"}}}"""

        fun row(id: Int, cursor: Int, text: String) =
            """{"id":$id,"cursor":$cursor,"title":"通知$text","content":"$text","time_at":"12:00"}"""

        fun page(vararg rows: String) = """{"code":0,"data":[${rows.joinToString(",")}]}"""
    }
}
