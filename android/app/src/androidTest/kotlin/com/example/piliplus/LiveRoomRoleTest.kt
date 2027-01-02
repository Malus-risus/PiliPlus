package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.NetworkSession
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class LiveRoomRoleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun account(mid: Int, role: AccountRole, key: Int = mid) = """{"$mid":{"type":[${role.ordinal}],
        "accessKey":"$key","cookies":{"SESSDATA":"cookie-$key","bili_jct":"csrf-$key"}}}"""

    @Test fun renewedAndReselectedLiveRolesRetireOldRequestsAndTheirResponses() = runBlocking {
        withIsolatedAppGraph(OkHttpClient.Builder().addInterceptor { error("Unexpected network") }.build()) { graph ->
            val sessions = graph.sessions
            val url = "https://api.live.bilibili.com/xlive/web-room/v1/index/getDanmuInfo"
            for (role in listOf(AccountRole.MAIN, AccountRole.HEARTBEAT)) {
                sessions.importAccounts(account(100, role))
                fun client() = graph.apiWhileRole(role, sessions.accountFor(role)?.roleKey).session
                val original = client()
                val first = original.bind(url)
                assertEquals("100", first.accessKey)
                sessions.importAccounts(account(100, role, 101))
                assertNull(first.cookieHeader(url))
                assertEquals("账号已切换", runCatching { original.bind(url) }.exceptionOrNull()?.message)
                val renewed = client()
                val pending = renewed.bind(url)
                assertEquals("csrf-101", pending.csrf)
                sessions.selectTemporarily(null, role)
                val guest = client()
                assertNull(guest.bind(url).cookieHeader(url))
                sessions.selectTemporarily("100", role)
                assertNull(pending.accessKey)
                assertEquals("账号已切换", runCatching { guest.bind(url) }.exceptionOrNull()?.message)
                assertEquals("账号已切换", runCatching { renewed.bind(url) }.exceptionOrNull()?.message)
                pending.onAuthenticationExpired()
                sessions.select("100", role)
                assertEquals("101", client().bind(url).accessKey)
            }
        }
    }

    private val tokens = CopyOnWriteArrayList<Pair<Call, String?>>()
    private val sends = CopyOnWriteArrayList<Pair<Call, String?>>()
    private val release = CountDownLatch(1)

    private suspend fun withRoom(server: MockWebServer? = null, block: suspend (AppGraph, OkHttpClient) -> Unit) {
        // Keep Media3 buffering locally while the room is open. No live server or TLS credentials.
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { media ->
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                if (request.url.encodedPath == "/sub") {
                    return@addInterceptor chain.proceed(request.newBuilder().url(checkNotNull(server).url("/sub")).build())
                }
                val key = request.tag(NetworkSession::class.java)?.accessKey
                val data = when (request.url.encodedPath.substringAfterLast('/')) {
                    "nav" -> """{"wbi_img":{"img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
                    "getH5InfoByRoom" -> """{"room_info":{"room_id":99,"uid":71,"title":"直播测试"}}"""
                    "getRoomPlayInfo" -> """{"room_id":99,"uid":71,"live_status":1,"playurl_info":{"playurl":{"stream":[{"protocol_name":"http_hls","format":[{"format_name":"ts","codec":[{"codec_name":"avc","current_qn":400,"base_url":"/live.m3u8","url_info":[{"host":"https://127.0.0.1:${media.localPort}"}]}]}]}]}}}"""
                    "getDanmuInfo" -> {
                        tokens += chain.call() to key
                        if (server != null) {
                            """{"token":"$key-${tokens.size}","host_list":[{"host":"first.invalid"},{"host":"second.invalid"}]}"""
                        } else {
                            check(release.await(45, TimeUnit.SECONDS))
                            """{"token":"","host_list":[]}"""
                        }
                    }
                    "send" -> {
                        sends += chain.call() to key
                        check(release.await(45, TimeUnit.SECONDS))
                        "{}"
                    }
                    else -> "{}"
                }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("""{"code":0,"data":$data}""".toResponseBody()).build()
            }.build()
            withIsolatedAppGraph(client) { graph ->
                graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                    "mineTabs" to JsonArray(emptyList())))
                val sessions = graph.sessions
                sessions.importAccounts(account(100, AccountRole.MAIN))
                sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                val incoming = mutableStateOf<AppRoute?>(AppRoute("live", mapOf("roomId" to "1")))
                try {
                    compose.setContent {
                        val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                        PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                    }
                    block(graph, client)
                } finally {
                    release.countDown()
                    compose.activityRule.scenario.close()
                }
            }
        }
    }

    @Test fun openRoomRetiresPendingTokensAndSendsWithoutLosingTheNewDraft() = runBlocking {
        withRoom { graph, client ->
            val sessions = graph.sessions
            fun draft(text: String) {
                compose.onNodeWithText("发送弹幕").performClick()
                compose.onNode(hasSetTextAction()).performTextInput(text)
            }
            compose.waitUntil("live token", 15_000) { tokens.isNotEmpty() }
            sessions.importAccounts(account(200, AccountRole.HEARTBEAT, 201))
            compose.waitUntil("renewed watch role", 10_000) { tokens.size >= 2 && tokens[0].first.isCanceled() }
            sessions.selectTemporarily("100", AccountRole.HEARTBEAT)
            compose.waitUntil("other watch role", 10_000) { tokens.size >= 3 && tokens[1].first.isCanceled() }
            sessions.selectTemporarily("200", AccountRole.HEARTBEAT)
            compose.waitUntil("returned watch role", 10_000) { tokens.size >= 4 && tokens[2].first.isCanceled() }
            assertEquals(listOf("200", "201", "100", "201"), tokens.map { it.second })
            draft("旧账号草稿")
            compose.onNodeWithContentDescription("发送").performClick()
            compose.waitUntil("old send", 10_000) { sends.isNotEmpty() }
            sessions.importAccounts(account(100, AccountRole.MAIN, 101))
            compose.waitUntil("retired main", 10_000) {
                sends[0].first.isCanceled() && compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty()
            }
            assertFalse(tokens.last().first.isCanceled())
            draft("新账号草稿")
            release.countDown()
            compose.waitUntil("old responses released", 10_000) { client.dispatcher.runningCallsCount() == 0 }
            compose.onNode(hasSetTextAction()).assertTextContains("新账号草稿")
            compose.onNodeWithContentDescription("发送").performClick()
            compose.waitUntil("renewed send", 10_000) {
                sends.size >= 2 && compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty()
            }
            assertEquals(listOf("100", "101"), sends.map { it.second })
        }
    }

    @Test fun liveRouteShowsExhaustionThenReplacesEstablishedSocketsForEachWatchGeneration() = runBlocking {
        MockWebServer().use { server ->
            val frames = LinkedBlockingQueue<Pair<WebSocket, ByteString>>()
            val retired = LinkedBlockingQueue<WebSocket>()
            val listener = object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) { frames.add(webSocket to bytes) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { retired.add(webSocket) }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { retired.add(webSocket) }
            }
            repeat(2) { server.enqueue(MockResponse.Builder().code(403).build()) }
            repeat(3) { server.enqueue(MockResponse.Builder().webSocketUpgrade(listener).build()) }
            server.start()
            fun packet(op: Int, body: String): ByteArray {
                val data = body.encodeToByteArray()
                return ByteBuffer.allocate(16 + data.size).putInt(16 + data.size).putShort(16).putShort(1)
                    .putInt(op).putInt(1).put(data).array()
            }
            fun connected(mid: Int, key: Int, index: Int): WebSocket {
                val (peer, bytes) = checkNotNull(frames.poll(10, TimeUnit.SECONDS)) { "missing auth $index" }
                assertEquals(7, ByteBuffer.wrap(bytes.toByteArray()).getInt(8))
                assertEquals(Json.parseToJsonElement("""{"roomid":99,"uid":$mid,"protover":3,"platform":"web","type":2,"key":"$key-$index"}"""),
                    Json.parseToJsonElement(bytes.substring(16).utf8()))
                val ready = packet(8, """{"code":0}""")
                val event = packet(5, """{"cmd":"WATCHED_CHANGE","data":{"text_large":"观看$index"}}""")
                assertTrue(peer.send((ready + event).toByteString()))
                compose.waitUntil("watch frame $index", 10_000) { compose.onAllNodesWithText("观看$index").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("观看$index").assertIsDisplayed()
                return peer
            }
            withRoom(server) { graph, _ ->
                val failure = "弹幕地址链接失败: Exception: all servers connect failed"
                compose.waitUntil("host exhaustion", 15_000) { compose.onAllNodesWithText(failure).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText(failure).assertIsDisplayed()
                assertEquals(2, server.requestCount)
                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT, 201))
                var peer = connected(200, 201, 2)
                for ((index, mid) in listOf(100, 200).withIndex()) {
                    graph.sessions.selectTemporarily(mid.toString(), AccountRole.HEARTBEAT)
                    assertSame(peer, retired.poll(5, TimeUnit.SECONDS))
                    peer = connected(mid, if (mid == 100) 100 else 201, index + 3)
                }
                assertEquals(listOf("200", "201", "100", "201"), tokens.map { it.second })
                androidx.test.espresso.Espresso.pressBack()
                assertSame(peer, retired.poll(5, TimeUnit.SECONDS))
                assertEquals(5, server.requestCount)
                repeat(5) { assertNull(checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)).headers["Cookie"]) }
            }
        }
    }
}
