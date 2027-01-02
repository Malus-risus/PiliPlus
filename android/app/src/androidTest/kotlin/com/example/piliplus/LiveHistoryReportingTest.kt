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
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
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
class LiveHistoryReportingTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun repeatedVisitsUseOnlyTheCurrentUnpausedWatchRole() = runBlocking {
        val entries = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val data = when (request.url.encodedPath.substringAfterLast('/')) {
                "nav" -> """{"wbi_img":{"img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
                "getH5InfoByRoom" -> """{"room_info":{"room_id":99}}"""
                "getRoomPlayInfo" -> """{"room_id":99,"live_status":0}"""
                "roomEntryAction" -> { entries += request; "{}" }
                else -> "{}"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"code":0,"data":$data}""".toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(2))), "mineTabs" to JsonArray(emptyList()),
            ))
            fun account(mid: Int, role: AccountRole, key: Int = mid) = """{"$mid":{"type":[${role.ordinal}],
                "accessKey":"$key","cookies":{"SESSDATA":"cookie-$key","bili_jct":"csrf-$key"}}}"""
            graph.sessions.importAccounts(account(100, AccountRole.MAIN))
            val incoming = mutableStateOf<AppRoute?>(null)
            val stopped = hasAnyAncestor(isDialog()) and hasText("当前直播间未开播")
            fun visit(expected: Int, key: Int? = null) {
                compose.runOnIdle { incoming.value = AppRoute("live", mapOf("roomId" to "1")) }
                compose.waitUntil("stopped live room after $expected reports", 15_000) {
                    compose.onAllNodes(stopped).fetchSemanticsNodes().size == 1 &&
                        entries.size >= expected && client.dispatcher.runningCallsCount() == 0
                }
                assertEquals(expected, entries.size)
                if (key != null) {
                    val request = entries.last()
                    assertEquals("POST", request.method)
                    assertEquals("${BiliEndpoints.roomEntryAction}?csrf=csrf-$key", request.url.toString())
                    val session = checkNotNull(request.tag(NetworkSession::class.java))
                    assertEquals(key.toString(), session.accessKey)
                    assertEquals("SESSDATA=cookie-$key", session.cookieHeader(request.url.toString())
                        ?.split("; ")?.single { it.startsWith("SESSDATA=") })
                    val body = checkNotNull(request.body)
                    assertEquals("application/json; charset=utf-8", body.contentType().toString())
                    assertEquals("""{"room_id":1,"platform":"pc"}""", Buffer().apply { body.writeTo(this) }.readUtf8())
                }
                compose.onNode(hasAnyAncestor(isDialog()) and hasText("退出")).assertIsDisplayed().performClick()
                compose.waitUntil("live room closed", 10_000) {
                    compose.onAllNodes(stopped).fetchSemanticsNodes().isEmpty() &&
                        compose.onAllNodesWithTag("player-surface").fetchSemanticsNodes().isEmpty()
                }
                compose.waitForIdle()
            }
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                visit(0)
                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                visit(1, 200)
                assertEquals(true, graph.history.syncHistoryPause(graph.api, true))
                visit(1)
                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT, 201))
                visit(1)
                assertEquals(false, graph.history.syncHistoryPause(graph.api, false))
                visit(2, 201)
                graph.sessions.selectTemporarily(null, AccountRole.HEARTBEAT)
                visit(2)
            } finally {
                compose.activityRule.scenario.close()
            }
            assertEquals(2, entries.size)
        }
    }
}
