package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.Account
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.data.grpcPayload
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.RootFeedbackHost
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.browse.BrowseScreen
import com.example.piliplus.feature.browse.BrowseViewModel
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ReplyPinOwnerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun stalePinIsRejectedAfterMainChangesAndReturningOwnerCanPinAndUnpin() = withReplyList { graph, requests, _ ->
        val sessions = graph.sessions
        val role = AccountRole.MAIN
        val original = checkNotNull(sessions.accountFor(role))
        openMenu(TARGET)
        val staleClick = checkNotNull(pinAction("置顶").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        val activity = compose.activity
        compose.runOnIdle {
            // Observe the old ViewModel's rejection before the new page can replace it.
            val oldPage = ViewModelProvider(activity).replyPage(original)
            val oldRows = oldPage.state.value.items
            assertEquals(listOf("41", TARGET_ID.toString()), oldRows.map { it.id })
            assertNull(oldPage.state.value.notice)
            runBlocking { sessions.selectTemporarily("200", role) }
            assertEquals(200L, sessions.accountFor(role)?.mid)
            assertTrue(staleClick())
            assertEquals("操作失败：账号已切换", oldPage.state.value.notice)
            assertEquals(oldRows, oldPage.state.value.items)
        }
        awaitText(B_REPLY)
        pinAction("置顶").assertDoesNotExist()
        assertEquals(listOf(MAIN_LIST, MAIN_LIST), requests.map { it.url.toString() })

        compose.runOnIdle { runBlocking { sessions.selectTemporarily("100", role) } }
        val returned = checkNotNull(sessions.accountFor(role))
        assertEquals(original.mid, returned.mid)
        assertNotEquals(original.roleKey, returned.roleKey)
        awaitText(TARGET)
        assertOrder("TOP $FIRST", TARGET)
        openMenu(TARGET)
        pinAction("置顶").performClick()
        awaitText("置顶成功")
        assertOrder("TOP $TARGET", FIRST)

        openMenu("TOP $TARGET")
        pinAction("取消置顶").performClick()
        awaitText("取消置顶成功")
        assertOrder(TARGET, FIRST)

        val calls = requests.toList()
        assertEquals(listOf(MAIN_LIST, MAIN_LIST, MAIN_LIST, PIN_URL, PIN_URL), calls.map { it.url.toString() })
        listOf("a", "b", "a").forEachIndexed { index, owner -> assertListRequest(calls[index], owner) }
        assertPinRequest(calls[3], "1")
        assertPinRequest(calls[4], "0")
    }

    @Test fun latePinSuccessAfterMainRoundTrip() = latePin(unpin = false, success = true, reimport = false)
    @Test fun latePinFailureAfterMainRoundTrip() = latePin(unpin = false, success = false, reimport = false)
    @Test fun lateUnpinSuccessAfterMainRoundTrip() = latePin(unpin = true, success = true, reimport = false)
    @Test fun lateUnpinFailureAfterMainRoundTrip() = latePin(unpin = true, success = false, reimport = false)
    @Test fun latePinSuccessAfterSameUidReimport() = latePin(unpin = false, success = true, reimport = true)
    @Test fun latePinFailureAfterSameUidReimport() = latePin(unpin = false, success = false, reimport = true)
    @Test fun lateUnpinSuccessAfterSameUidReimport() = latePin(unpin = true, success = true, reimport = true)
    @Test fun lateUnpinFailureAfterSameUidReimport() = latePin(unpin = true, success = false, reimport = true)

    private fun latePin(unpin: Boolean, success: Boolean, reimport: Boolean) {
        val posted = CountDownLatch(1)
        val release = CountDownLatch(1)
        val newRow = "新会话评论"
        withReplyList(returnedTarget = newRow, pinResponse = {
            posted.countDown()
            if (!release.await(45, TimeUnit.SECONDS)) throw IOException("Pin gate timed out")
            if (success) OK else """{"code":-400,"message":"旧会话请求失败"}"""
        }) { graph, requests, feedback ->
            val sessions = graph.sessions
            val role = AccountRole.MAIN
            val original = checkNotNull(sessions.accountFor(role))
            val label = if (unpin) "取消置顶" else "置顶"
            val id = if (unpin) 41L else TARGET_ID
            val activity = compose.activity
            try {
                openMenu(if (unpin) "TOP $FIRST" else TARGET)
                val (oldPage, scope) = compose.runOnIdle {
                    val models = ViewModelProvider(activity)
                    val menu = models.get("reply-menu-${original.roleKey}-$id", ViewModel::class.java)
                    models.replyPage(original) to menu.viewModelScope.coroutineContext.job
                }
                assertTrue(scope.children.none())
                assertNull(oldPage.state.value.notice)
                pinAction(label).performClick()
                assertTrue("Missing replyTop POST", posted.await(10, TimeUnit.SECONDS))
                val oldAction = scope.children.single()
                assertEquals(listOf(MAIN_LIST, PIN_URL), requests.map { it.url.toString() })
                // Reimport invalidates the old request's bound credentials, so inspect them now.
                assertListRequest(requests[0], "a")
                assertPinRequest(requests[1], if (unpin) "0" else "1", id)
                if (reimport) {
                    sessions.importAccounts("""{"100":{"name":"合成账号 A","accessKey":"fixture-pin-new","type":[0],
                        "cookies":{"SESSDATA":"fixture-cookie-new","bili_jct":"fixture-csrf-new"}}}""")
                } else {
                    sessions.selectTemporarily("200", role)
                    assertEquals(200L, sessions.accountFor(role)?.mid)
                    awaitText(B_REPLY)
                    assertListRequest(requests[2], "b")
                    sessions.selectTemporarily("100", role)
                }
                val current = checkNotNull(sessions.accountFor(role))
                assertEquals(original.mid, current.mid)
                assertNotEquals(original.roleKey, current.roleKey)
                awaitText(newRow)
                assertListRequest(requests.last(), if (reimport) "new" else "a")
                assertOrder("TOP $FIRST", newRow)
                openMenu(if (unpin) "TOP $FIRST" else newRow)
                pinAction(label).assertIsDisplayed()
                compose.runOnIdle { feedback.showNotice("新会话提示") }
                awaitText("新会话提示")

                // Keep the toast visible until act has run its result handler and finally on Main.
                compose.mainClock.autoAdvance = false
                assertTrue(oldAction.isActive)
                release.countDown()
                withTimeout(10_000) { oldAction.join() }
                assertTrue(!oldAction.isCancelled)
                // The detached page has no notice collector. A transport error must not pass either case.
                assertEquals(if (success) "${label}成功" else "操作失败：旧会话请求失败", oldPage.state.value.notice)
                compose.mainClock.autoAdvance = true
                compose.waitForIdle()
                assertOrder("TOP $FIRST", newRow)
                pinAction(label).assertIsDisplayed()
                pinAction(if (unpin) "置顶" else "取消置顶").assertDoesNotExist()
                comment("新会话提示").assertIsDisplayed()
                comment("置顶成功").assertDoesNotExist()
                comment("取消置顶成功").assertDoesNotExist()
                compose.onNodeWithText("操作失败：", substring = true, useUnmergedTree = true).assertDoesNotExist()
                val expected = if (reimport) listOf(MAIN_LIST, PIN_URL, MAIN_LIST)
                    else listOf(MAIN_LIST, PIN_URL, MAIN_LIST, MAIN_LIST)
                assertEquals(expected, requests.map { it.url.toString() })
            } finally {
                release.countDown()
                compose.mainClock.autoAdvance = true
            }
        }
    }

    private fun withReplyList(
        returnedTarget: String = TARGET,
        pinResponse: () -> String = { OK },
        verify: suspend (AppGraph, List<Request>, RootFeedbackState) -> Unit,
    ) = runBlocking {
        val role = AccountRole.MAIN
        val requests = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val response = Response.Builder().request(request).code(200).message("fixture")
            when {
                request.method == "POST" && request.url.toString() == MAIN_LIST -> {
                    val target = when {
                        request.header("authorization") == "identify_v1 fixture-pin-b" -> B_REPLY
                        requests.size == 1 -> TARGET
                        else -> returnedTarget
                    }
                    response.protocol(Protocol.HTTP_2).header("grpc-status", "0")
                        .body(page(target).toResponseBody()).build()
                }
                request.method == "POST" && request.url.toString() == PIN_URL -> response.protocol(Protocol.HTTP_1_1)
                    .body(pinResponse().toResponseBody()).build()
                else -> throw IOException("Unexpected request: ${request.method} ${request.url.encodedPath}")
            }
        }.build()

        withIsolatedAppGraph(client) { graph ->
            val sessions = graph.sessions
            sessions.importAccounts("""{
                "100":{"name":"合成账号 A","accessKey":"fixture-pin-a","type":[0],
                    "cookies":{"SESSDATA":"fixture-cookie-a","bili_jct":"fixture-csrf-a"}},
                "200":{"name":"合成账号 B","accessKey":"fixture-pin-b","type":[1],
                    "cookies":{"SESSDATA":"fixture-cookie-b","bili_jct":"fixture-csrf-b"}}
            }""")
            assertEquals(100L, sessions.accountFor(role)?.mid)
            lateinit var host: RootFeedbackState
            try {
                compose.setContent {
                    PiliPlusTheme(darkTheme = false) {
                        val accounts by sessions.roleAccounts.collectAsStateWithLifecycle()
                        val main = accounts[role]?.takeUnless { it.needsLogin }
                        val roleKey = main?.roleKey ?: sessions.guestMainKey
                        val source = rememberReplySource(graph, roleKey)
                        val feedback = rememberRootFeedbackState()
                        SideEffect { host = feedback }
                        RootFeedbackHost(feedback) {
                            BrowseScreen("reply", ARGS, { route, _ -> error("Unexpected destination: $route") },
                                graph.api, currentMid = main?.mid, dataSource = source, showTopBar = false,
                                showRouteLinks = false, searchSettings = graph.settings, searchFeedback = feedback,
                                sessionKey = roleKey)
                        }
                    }
                }

                awaitText(TARGET)
                assertOrder("TOP $FIRST", TARGET)
                verify(graph, requests, host)
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun ViewModelProvider.replyPage(owner: Account) =
        get("reply:${ARGS.toSortedMap()}:${owner.mid}:${owner.roleKey}", BrowseViewModel::class.java)

    private fun assertListRequest(request: Request, owner: String) {
        assertEquals("POST", request.method)
        assertEquals("identify_v1 fixture-pin-$owner", request.header("authorization"))
        assertCredentials(request, owner)
        val frame = Buffer().also { checkNotNull(request.body).writeTo(it) }.readByteArray()
        assertArrayEquals(grpcProto(1 to OID, 2 to 1, 9 to 2), grpcPayload(frame))
    }

    private fun assertCredentials(request: Request, owner: String) {
        val session = checkNotNull(request.tag(NetworkSession::class.java))
        assertEquals("fixture-pin-$owner", session.accessKey)
        assertEquals("fixture-csrf-$owner", session.csrf)
        assertEquals(setOf("SESSDATA=fixture-cookie-$owner", "bili_jct=fixture-csrf-$owner"),
            session.cookieHeader(request.url.toString()).orEmpty().split("; ").toSet())
    }

    private fun assertPinRequest(request: Request, action: String, id: Long = TARGET_ID) {
        assertEquals("POST", request.method)
        assertCredentials(request, "a")
        val body = request.body as FormBody
        val expected = mapOf("oid" to OID.toString(), "type" to "1", "rpid" to id.toString(), "action" to action,
            "csrf" to "fixture-csrf-a")
        assertEquals(expected.size, body.size)
        assertEquals(expected, (0 until body.size).associate { body.name(it) to body.value(it) })
    }

    private fun pinAction(label: String) = compose.onNode(hasText(label) and hasClickAction())

    private fun openMenu(text: String) {
        comment(text).assertIsDisplayed().performTouchInput { longClick() }
    }

    private fun comment(text: String) = compose.onNodeWithText(text, useUnmergedTree = true)

    private fun assertOrder(first: String, second: String) {
        val top = comment(first).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        val bottom = comment(second).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        assertTrue("Expected $first above $second", top < bottom)
    }

    private fun awaitText(text: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text, useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        comment(text).assertIsDisplayed()
    }

    private fun page(target: String): ByteArray {
        fun reply(id: Long, text: String, pinned: Boolean) = grpcProto(
            2 to id, 3 to OID, 4 to 1, 5 to 300,
            12 to grpcProto(1 to text), 13 to grpcProto(1 to 300, 2 to "合成评论作者"),
            14 to if (pinned) grpcProto(12 to 1) else null,
        )
        return grpcFrame(grpcProto(1 to grpcProto(4 to 1), 2 to reply(TARGET_ID, target, false),
            3 to grpcProto(1 to 100, 16 to 2), 4 to reply(41L, FIRST, true)))
    }

    private companion object {
        const val OK = """{"code":0,"data":{}}"""
        const val MAIN_LIST = "https://app.bilibili.com/bilibili.main.community.reply.v1.Reply/MainList"
        const val PIN_URL = "https://api.bilibili.com" + BiliEndpoints.replyTop
        const val OID = 123L
        const val TARGET_ID = 9007199254740993L
        const val FIRST = "原置顶评论"
        const val TARGET = "待置顶评论"
        const val B_REPLY = "账号 B 的列表已加载"
        val ARGS = mapOf("oid" to OID.toString(), "type" to "1", "sort" to "0")
    }
}
