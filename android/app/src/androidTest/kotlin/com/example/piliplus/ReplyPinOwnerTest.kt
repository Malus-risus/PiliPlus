package com.example.piliplus

import androidx.activity.ComponentActivity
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
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.grpcFrame
import com.example.piliplus.core.data.grpcPayload
import com.example.piliplus.core.data.grpcProto
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.RootFeedbackHost
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.browse.BrowseScreen
import com.example.piliplus.feature.browse.BrowseViewModel
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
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

    @Test fun stalePinIsRejectedAfterMainChangesAndReturningOwnerCanPinAndUnpin() = runBlocking {
        val role = AccountRole.MAIN
        val requests = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val response = Response.Builder().request(request).code(200).message("fixture")
            when {
                request.method == "POST" && request.url.toString() == MAIN_LIST -> {
                    val target = if (request.header("authorization") == "identify_v1 fixture-pin-b") B_REPLY else TARGET
                    response.protocol(Protocol.HTTP_2).header("grpc-status", "0")
                        .body(page(target).toResponseBody()).build()
                }
                request.method == "POST" && request.url.toString() == PIN_URL -> response.protocol(Protocol.HTTP_1_1)
                    .body("""{"code":0,"data":{}}""".toResponseBody()).build()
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
            val original = checkNotNull(sessions.accountFor(role))
            assertEquals(100L, original.mid)
            try {
                compose.setContent {
                    PiliPlusTheme(darkTheme = false) {
                        val accounts by sessions.roleAccounts.collectAsStateWithLifecycle()
                        val main = accounts[role]?.takeUnless { it.needsLogin }
                        val roleKey = main?.roleKey ?: sessions.guestMainKey
                        val source = rememberReplySource(graph, roleKey)
                        val feedback = rememberRootFeedbackState()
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
                openMenu(TARGET)
                val staleClick = checkNotNull(pinAction("置顶").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
                val activity = compose.activity
                compose.runOnIdle {
                    // Observe the old ViewModel's rejection before the new page can replace it.
                    val key = "reply:${ARGS.toSortedMap()}:${original.mid}:${original.roleKey}"
                    val oldPage = ViewModelProvider(activity).get(key, BrowseViewModel::class.java)
                    val oldRows = oldPage.state.value.items
                    assertEquals(listOf("41", TARGET_ID.toString()), oldRows.map { it.id })
                    assertNull(oldPage.state.value.notice)
                    sessions.selectTemporarily("200", role)
                    assertEquals(200L, sessions.accountFor(role)?.mid)
                    assertTrue(staleClick())
                    assertEquals("操作失败：账号已切换", oldPage.state.value.notice)
                    assertEquals(oldRows, oldPage.state.value.items)
                }
                awaitText(B_REPLY)
                pinAction("置顶").assertDoesNotExist()
                assertEquals(listOf(MAIN_LIST, MAIN_LIST), requests.map { it.url.toString() })

                compose.runOnIdle { sessions.selectTemporarily("100", role) }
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
                assertEquals(listOf("a", "b", "a").map { "identify_v1 fixture-pin-$it" },
                    calls.take(3).map { it.header("authorization") })
                calls.take(3).forEach { request ->
                    val frame = Buffer().also { checkNotNull(request.body).writeTo(it) }.readByteArray()
                    assertArrayEquals(grpcProto(1 to OID, 2 to 1, 9 to 2), grpcPayload(frame))
                }
                assertPinRequest(calls[3], "1")
                assertPinRequest(calls[4], "0")
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun assertPinRequest(request: Request, action: String) {
        assertEquals("POST", request.method)
        val session = checkNotNull(request.tag(NetworkSession::class.java))
        assertEquals("fixture-pin-a", session.accessKey)
        assertTrue(session.cookieHeader(PIN_URL).orEmpty().split("; ").contains("SESSDATA=fixture-cookie-a"))
        val body = request.body as FormBody
        val expected = mapOf("oid" to OID.toString(), "type" to "1", "rpid" to TARGET_ID.toString(), "action" to action,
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
