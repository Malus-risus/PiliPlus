package com.example.piliplus

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.player.PlaybackPosition
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryPauseTest {
    private val calls = CopyOnWriteArrayList<String>()
    private val started = CompletableDeferred<Unit>()
    private val release = CountDownLatch(1)

    private fun client(delayStatus: Boolean = false, pausedKey: String? = null) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val session = checkNotNull(request.tag(NetworkSession::class.java))
        val key = session.accessKey
        val path = request.url.encodedPath
        val form = request.body as? FormBody
        val fields = form?.let { (0 until it.size).associate { i -> it.name(i) to it.value(i) } }
        calls += "$key:$path:${fields?.get("switch").orEmpty()}"
        assertEquals("api.bilibili.com", request.url.host)
        assertEquals("SESSDATA=cookie-$key", session.cookieHeader(request.url.toString())?.split("; ")?.single { it.startsWith("SESSDATA=") })
        if (path == BiliEndpoints.userInfo) {
            assertEquals("GET", request.method)
            assertNull(request.url.encodedQuery)
            started.complete(Unit)
        } else if (path == "/x/v2/history/shadow") {
            assertEquals("GET", request.method)
            assertEquals("jsonp=jsonp", request.url.encodedQuery)
            if (delayStatus) {
                started.complete(Unit)
                check(release.await(30, TimeUnit.SECONDS))
            }
        } else {
            assertEquals("POST", request.method)
            assertEquals("csrf-$key", fields?.get("csrf"))
            assertEquals(fields?.size, form?.size)
            assertEquals(false, fields?.containsKey("csrf_token"))
        }
        val body = when {
            path == BiliEndpoints.userInfo && key == "101" -> """{"code":-500,"message":"测试失败"}"""
            path == BiliEndpoints.userInfo -> """{"code":0,"data":{"mid":100,"isLogin":true}}"""
            else -> """{"code":0,"data":${delayStatus || key == pausedKey}}"""
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody()).build()
    }.build()

    private suspend fun AppGraph.awaitPause(paused: Boolean) {
        withTimeout(10_000) { settings.preferences.first { it.value("historyPause") == JsonPrimitive(paused) } }
    }

    @Test fun startupAndMainRenewalRefreshPlaybackWithoutOpeningHistory() = runBlocking {
        withIsolatedAppGraphStorage(client(pausedKey = "200")) { storage ->
            storage.withGraph { graph ->
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                assertEquals(false, graph.history.syncHistoryPause(graph.api, false))
            }
            storage.withGraph { graph ->
                graph.observeHistoryPause()
                graph.awaitPause(true)
                assertNull(graph.repository.heartbeat(BVID, 42, 5))
                graph.progress.write(PlaybackPosition(BVID, 42, 5_000, 60_000, "视频", ""))
                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT, 201))
                graph.sessions.importAccounts(account(100, AccountRole.MAIN, 102))
                graph.awaitPause(false)
                graph.repository.heartbeat(BVID, 42, 10)
                assertEquals(5_000L, graph.progress.read(BVID, 42))
            }
        }
        assertEquals(listOf("200:${BiliEndpoints.pauseHistory}:false", "200:/x/v2/history/shadow:",
            "102:${BiliEndpoints.userInfo}:", "201:/x/v2/history/shadow:", "201:${BiliEndpoints.heartBeat}:"), calls.toList())
    }

    @Test fun guestStartupAndFailedLoginLookupDoNotFetchStatusOrStopTheNextLogin() = runBlocking {
        withIsolatedAppGraph(client(pausedKey = "102")) { graph ->
            graph.observeHistoryPause()
            graph.sessions.importAccounts(account(100, AccountRole.MAIN, 101))
            withTimeout(10_000) { started.await() }
            graph.sessions.importAccounts(account(100, AccountRole.MAIN, 102))
            graph.awaitPause(true)
        }
        assertEquals(listOf("101:${BiliEndpoints.userInfo}:", "102:${BiliEndpoints.userInfo}:",
            "102:/x/v2/history/shadow:"), calls.toList())
    }

    @Test fun historyFallsBackToMainButPlaybackRequiresAnActiveUnpausedWatchAccount() = runBlocking {
        withIsolatedAppGraphStorage(client()) { storage ->
            storage.withGraph { graph ->
                assertNull(graph.history.syncHistoryPause(graph.api))
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                assertEquals(false, graph.history.syncHistoryPause(graph.api))
                assertNull(graph.repository.heartbeat(BVID, 42, 5))
                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                graph.repository.heartbeat(BVID, 42, 10)
                assertEquals(true, graph.history.syncHistoryPause(graph.api, true))
                assertNull(graph.repository.heartbeat(BVID, 42, 15))
                graph.progress.write(PlaybackPosition(BVID, 42, 15_000, 60_000, "视频", ""))
            }
            storage.withGraph { graph ->
                assertEquals(15_000L, graph.progress.read(BVID, 42))
                assertNull(graph.repository.heartbeat(BVID, 42, 20))
                assertEquals(false, graph.history.syncHistoryPause(graph.api, false))
                graph.repository.heartbeat(BVID, 42, 25)
                graph.sessions.selectTemporarily(null, AccountRole.HEARTBEAT)
                assertNull(graph.repository.heartbeat(BVID, 42, 30))
                assertNull(graph.progress.read(BVID, 42))
            }
        }
        assertEquals(listOf("100:/x/v2/history/shadow:", "200:${BiliEndpoints.heartBeat}:",
            "200:${BiliEndpoints.pauseHistory}:true", "200:${BiliEndpoints.pauseHistory}:false",
            "200:${BiliEndpoints.heartBeat}:"), calls.toList())
    }

    @Test fun watchRoleRoundTripRetiresPendingStatus() = lateStatus(false)
    @Test fun sameUidNewCredentialsRetirePendingStatus() = lateStatus(true)

    private fun lateStatus(reimport: Boolean) = runBlocking {
        withIsolatedAppGraphStorage(client(delayStatus = true)) { storage ->
            storage.withGraph { graph ->
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                val pending = async { graph.history.syncHistoryPause(graph.api) }
                try {
                    withTimeout(10_000) { started.await() }
                    if (reimport) graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT, 201))
                    else {
                        graph.sessions.selectTemporarily("100", AccountRole.HEARTBEAT)
                        graph.sessions.selectTemporarily("200", AccountRole.HEARTBEAT)
                    }
                } finally { release.countDown() }
                assertNull(pending.await())
                assertNull(graph.settings.preferences.value.value("historyPause"))
            }
            storage.withGraph { assertNull(it.settings.preferences.value.value("historyPause")) }
        }
        assertEquals(listOf("200:/x/v2/history/shadow:"), calls.toList())
    }

    private fun account(mid: Int, role: AccountRole, key: Int = mid) = """{"$mid":{"type":[${role.ordinal}],
        "accessKey":"$key","cookies":{"SESSDATA":"cookie-$key","bili_jct":"csrf-$key"}}}"""

    private companion object { const val BVID = "BV17x411w7KC" }
}
