package com.example.piliplus

import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.clearIndependentStores
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.player.PlaybackPosition
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryPauseTest {
    private val calls = CopyOnWriteArrayList<String>()
    private val started = CompletableDeferred<Unit>()

    private class PendingResponse {
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)

        fun hold() {
            started.complete(Unit)
            check(release.await(30, TimeUnit.SECONDS))
        }
    }

    private fun client(
        pausedKey: String? = null,
        beforeResponse: (String) -> Unit = {},
    ) = OkHttpClient.Builder().addInterceptor { chain ->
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
        } else {
            assertEquals("POST", request.method)
            assertEquals("csrf-$key", fields?.get("csrf"))
            assertEquals(fields?.size, form?.size)
            assertEquals(false, fields?.containsKey("csrf_token"))
        }
        beforeResponse(path)
        val body = when {
            path == BiliEndpoints.userInfo && key == "101" -> """{"code":-500,"message":"测试失败"}"""
            path == BiliEndpoints.userInfo -> """{"code":0,"data":{"mid":100,"isLogin":true}}"""
            else -> """{"code":0,"data":${key == pausedKey}}"""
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
                graph.awaitPause(false)
                graph.assertPlaybackReporting(false, "201")
                assertEquals(true, graph.history.syncHistoryPause(graph.api, true))
                graph.sessions.importAccounts(account(100, AccountRole.MAIN, 102))
                graph.awaitPause(false)
                graph.repository.heartbeat(BVID, 42, 10)
                assertEquals(5_000L, graph.progress.read(BVID, 42))
            }
        }
        assertEquals(listOf("200:${BiliEndpoints.pauseHistory}:false", "200:/x/v2/history/shadow:",
            "100:${BiliEndpoints.userInfo}:", "201:/x/v2/history/shadow:", "201:${BiliEndpoints.heartBeat}:",
            "201:${BiliEndpoints.pauseHistory}:true", "102:${BiliEndpoints.userInfo}:", "201:/x/v2/history/shadow:", "201:${BiliEndpoints.heartBeat}:"), calls.toList())
    }

    @Test fun explicitWatchImportsRefreshBothDirectionsWhileManualSelectionKeepsTheCache() = runBlocking {
        withIsolatedAppGraphStorage(client(pausedKey = "200")) { storage ->
            storage.withGraph { graph ->
                val sessions = graph.sessions
                sessions.importAccounts(account(100, AccountRole.MAIN))
                sessions.importAccounts(account(300, AccountRole.HEARTBEAT))
                val owner = sessions.accountFor(AccountRole.MAIN)?.roleKey
                graph.observeHistoryPause()
                graph.awaitPause(false)
                sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                graph.awaitPause(true)
                graph.assertPlaybackReporting(true)
                val revision = sessions.mainLoginRevision.value
                sessions.select("300", AccountRole.HEARTBEAT)
                assertEquals(revision, sessions.mainLoginRevision.value)
                graph.assertPlaybackReporting(true)
                sessions.importAccounts(account(300, AccountRole.HEARTBEAT, 301))
                graph.awaitPause(false)
                graph.assertPlaybackReporting(false, "301")
                assertEquals(owner, sessions.accountFor(AccountRole.MAIN)?.roleKey)
            }
            storage.withGraph { it.assertPlaybackReporting(false, "301") }
        }
        assertEquals(listOf("300:/x/v2/history/shadow:",
            "100:${BiliEndpoints.userInfo}:", "200:/x/v2/history/shadow:",
            "100:${BiliEndpoints.userInfo}:", "301:/x/v2/history/shadow:",
            "301:${BiliEndpoints.heartBeat}:", "301:${BiliEndpoints.heartBeat}:"), calls.toList())
    }

    @Test fun mainOnlyImportRecomputesTemporaryAnonymityFromAnExistingHeartbeat() = runBlocking {
        withIsolatedAppGraphStorage(client(pausedKey = null)) { storage ->
            storage.withGraph { graph ->
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                graph.sessions.selectTemporarily(null, AccountRole.HEARTBEAT)
                graph.sessions.importAccounts(account(100, AccountRole.MAIN, 101))

                assertEquals("100", graph.sessions.accountFor(AccountRole.MAIN)?.id)
                assertEquals("200", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                val exported = Json.parseToJsonElement(graph.sessions.exportAccounts()).jsonObject
                assertEquals(JsonPrimitive(AccountRole.HEARTBEAT.ordinal),
                    exported.getValue("200").jsonObject.getValue("type").jsonArray.single())
                assertTrue(graph.repository.canReportPlayback())
                assertEquals(false, graph.history.syncHistoryPause(graph.api))
                assertNotNull(graph.repository.heartbeat(BVID, 42, 10))
            }
            storage.withGraph { graph ->
                assertEquals("200", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                assertTrue(graph.repository.canReportPlayback())
                assertNotNull(graph.repository.heartbeat(BVID, 42, 15))
            }
        }
        assertEquals(listOf("200:/x/v2/history/shadow:", "200:${BiliEndpoints.heartBeat}:",
            "200:${BiliEndpoints.heartBeat}:"), calls.toList())
    }

    @Test fun failedWatchImportLeavesTheTemporaryGuestAndPreviousRolesIntact() = runBlocking {
        val failImport = AtomicBoolean(false)
        withIsolatedAppGraphStorage(client()) { storage ->
            storage.withGraph(beforeSettingsCommit = null, beforeAccountsCommit = {
                if (failImport.get()) throw IOException("account import failed")
            }) { graph ->
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                graph.sessions.selectTemporarily(null, AccountRole.HEARTBEAT)
                failImport.set(true)
                val failure = runCatching { graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT)) }
                    .exceptionOrNull()
                assertEquals("account import failed", failure?.message)
                assertEquals("100", graph.sessions.accountFor(AccountRole.MAIN)?.id)
                assertNull(graph.sessions.accountFor(AccountRole.HEARTBEAT))
                assertFalse(graph.repository.canReportPlayback())
                assertNull(graph.repository.heartbeat(BVID, 42, 5))
                val exported = Json.parseToJsonElement(graph.sessions.exportAccounts()).jsonObject
                assertFalse("200" in exported)
            }
            storage.withGraph { graph ->
                assertEquals("100", graph.sessions.accountFor(AccountRole.MAIN)?.id)
                assertNull(graph.sessions.accountFor(AccountRole.HEARTBEAT))
                assertFalse(graph.repository.canReportPlayback())
            }
        }
    }

    @Test fun temporaryGuestSelectedDuringAccountCommitSurvivesTheStaleImport() = runBlocking {
        val committing = AtomicBoolean(false)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        withIsolatedAppGraphStorage(client()) { storage ->
            storage.withGraph(beforeSettingsCommit = null, beforeAccountsCommit = {
                if (committing.get()) {
                    entered.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }) { graph ->
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                committing.set(true)
                val pending = async { graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT)) }
                try {
                    withContext(Dispatchers.IO) { assertTrue(entered.await(10, TimeUnit.SECONDS)) }
                    graph.sessions.selectTemporarily(null, AccountRole.HEARTBEAT)
                } finally {
                    release.countDown()
                }
                pending.await()

                assertEquals("100", graph.sessions.accountFor(AccountRole.MAIN)?.id)
                assertNull(graph.sessions.accountFor(AccountRole.HEARTBEAT))
                val exported = Json.parseToJsonElement(graph.sessions.exportAccounts()).jsonObject
                assertEquals(JsonPrimitive(AccountRole.HEARTBEAT.ordinal),
                    exported.getValue("200").jsonObject.getValue("type").jsonArray.single())
                assertFalse(graph.repository.canReportPlayback())
                assertNull(graph.repository.heartbeat(BVID, 42, 5))
                graph.sessions.selectTemporarily("200", AccountRole.HEARTBEAT)
                assertEquals("200", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
            }
            storage.withGraph { graph ->
                assertEquals("200", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
            }
        }
    }

    @Test fun removalStartedDuringAccountCommitWinsAndKeepsTheTemporaryGuest() = runBlocking {
        val committing = AtomicBoolean(false)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        withIsolatedAppGraphStorage(client()) { storage ->
            storage.withGraph(beforeSettingsCommit = null, beforeAccountsCommit = {
                if (committing.get()) {
                    entered.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }) { graph ->
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                graph.sessions.selectTemporarily(null, AccountRole.HEARTBEAT)
                assertEquals("SESSDATA=cookie-200; bili_jct=csrf-200",
                    graph.sessions.sessionForAccount("200").cookieHeader("https://api.bilibili.com/"))
                committing.set(true)
                val pendingImport = async { graph.sessions.importAccounts(account(300, AccountRole.HEARTBEAT)) }
                var pendingRemoval: Deferred<Unit>? = null
                try {
                    withContext(Dispatchers.IO) { assertTrue(entered.await(10, TimeUnit.SECONDS)) }
                    pendingRemoval = async { graph.sessions.removeAccounts(setOf("200")) }
                    withTimeout(10_000) {
                        while (graph.sessions.sessionForAccount("200").cookieHeader("https://api.bilibili.com/") != null) {
                            delay(10)
                        }
                    }
                } finally {
                    release.countDown()
                }
                pendingImport.await()
                pendingRemoval?.await()

                assertEquals("100", graph.sessions.accountFor(AccountRole.MAIN)?.id)
                assertNull(graph.sessions.accountFor(AccountRole.HEARTBEAT))
                assertFalse(graph.repository.canReportPlayback())
                assertNull(graph.repository.heartbeat(BVID, 42, 5))
                val exported = Json.parseToJsonElement(graph.sessions.exportAccounts()).jsonObject
                assertFalse("200" in exported)
                assertEquals(JsonPrimitive(AccountRole.HEARTBEAT.ordinal),
                    exported.getValue("300").jsonObject.getValue("type").jsonArray.single())
            }
            storage.withGraph { graph ->
                assertEquals("300", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                assertTrue(graph.repository.canReportPlayback())
            }
        }
    }

    @Test fun resetQueuedAfterSingleFileImportClearsTheImportedRoles() = runBlocking {
        val importing = AtomicBoolean(false)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        withIsolatedAppGraphStorage(client()) { storage ->
            storage.withGraph(beforeSettingsCommit = null, beforeAccountsCommit = {
                if (importing.get()) {
                    entered.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }) { graph ->
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                importing.set(true)
                val pendingImport = async(start = CoroutineStart.UNDISPATCHED) {
                    graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                }
                var pendingReset: Deferred<Unit>? = null
                try {
                    withContext(Dispatchers.IO) { assertTrue(entered.await(10, TimeUnit.SECONDS)) }
                    pendingReset = async(start = CoroutineStart.UNDISPATCHED) { graph.sessions.resetAccounts() }
                    assertFalse(checkNotNull(pendingReset).isCompleted)
                } finally {
                    release.countDown()
                }
                pendingImport.await()
                checkNotNull(pendingReset).await()

                assertTrue(graph.sessions.accounts.value.isEmpty())
                assertNull(graph.sessions.accountFor(AccountRole.MAIN))
                assertNull(graph.sessions.accountFor(AccountRole.HEARTBEAT))
                assertFalse(graph.repository.canReportPlayback())
            }
            storage.withGraph { graph ->
                assertTrue(graph.sessions.accounts.value.isEmpty())
                assertNull(graph.sessions.accountFor(AccountRole.HEARTBEAT))
            }
        }
    }

    @Test fun persistentRoleSelectionAndSingleFileImportFollowQueuedOrderAfterReset() = runBlocking {
        for (selectionFirst in listOf(true, false)) {
            val resetting = AtomicBoolean(false)
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            withIsolatedAppGraphStorage(client()) { storage ->
                storage.withGraph(beforeSettingsCommit = null, beforeAccountsCommit = {
                    if (resetting.get()) {
                        entered.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                    }
                }) { graph ->
                    resetting.set(true)
                    val pendingReset = async(start = CoroutineStart.UNDISPATCHED) { graph.sessions.resetAccounts() }
                    var pendingSelection: Deferred<Unit>? = null
                    var pendingImport: Deferred<Unit>? = null
                    try {
                        withContext(Dispatchers.IO) { assertTrue(entered.await(10, TimeUnit.SECONDS)) }
                        if (selectionFirst) {
                            pendingSelection = async(start = CoroutineStart.UNDISPATCHED) {
                                graph.sessions.select(null, AccountRole.HEARTBEAT)
                            }
                            pendingImport = async(start = CoroutineStart.UNDISPATCHED) {
                                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                            }
                        } else {
                            pendingImport = async(start = CoroutineStart.UNDISPATCHED) {
                                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                            }
                            pendingSelection = async(start = CoroutineStart.UNDISPATCHED) {
                                graph.sessions.select(null, AccountRole.HEARTBEAT)
                            }
                        }
                        assertFalse(checkNotNull(pendingSelection).isCompleted)
                        assertFalse(checkNotNull(pendingImport).isCompleted)
                    } finally {
                        release.countDown()
                    }
                    pendingReset.await()
                    checkNotNull(pendingSelection).await()
                    checkNotNull(pendingImport).await()

                    assertEquals(if (selectionFirst) "200" else null,
                        graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                }
                storage.withGraph { graph ->
                    assertEquals(if (selectionFirst) "200" else null,
                        graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                }
            }
        }
    }

    @Test fun persistentHeartbeatSelectionQueuedDuringSingleFileImportWins() = runBlocking {
        val committing = AtomicBoolean(false)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        withIsolatedAppGraphStorage(client()) { storage ->
            storage.withGraph(beforeSettingsCommit = null, beforeAccountsCommit = {
                if (committing.get()) {
                    entered.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }) { graph ->
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                committing.set(true)
                val pendingImport = async(start = CoroutineStart.UNDISPATCHED) {
                    graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT, 201))
                }
                lateinit var pendingSelection: Deferred<Unit>
                try {
                    withContext(Dispatchers.IO) { assertTrue(entered.await(10, TimeUnit.SECONDS)) }
                    pendingSelection = async(start = CoroutineStart.UNDISPATCHED) {
                        graph.sessions.select("100", AccountRole.HEARTBEAT)
                    }
                    assertFalse(pendingSelection.isCompleted)
                } finally {
                    release.countDown()
                }
                pendingImport.await()
                pendingSelection.await()

                assertEquals("100", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                val exported = Json.parseToJsonElement(graph.sessions.exportAccounts()).jsonObject
                assertEquals(setOf(JsonPrimitive(AccountRole.MAIN.ordinal), JsonPrimitive(AccountRole.HEARTBEAT.ordinal)),
                    exported.getValue("100").jsonObject.getValue("type").jsonArray.toSet())
                assertTrue(exported.getValue("200").jsonObject.getValue("type").jsonArray.isEmpty())
            }
            storage.withGraph { graph ->
                assertEquals("100", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
            }
        }
    }

    @Test fun accountImportStartedBeforeFullResetCannotRestoreTheRetiredRoles() = runBlocking {
        withIsolatedAppGraphStorage(client()) { storage ->
            storage.withGraph { graph ->
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                val snapshot = graph.sessions.accountRoleImportSnapshot()
                graph.sessions.resetAccounts()

                val failure = runCatching {
                    graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT), snapshot)
                }.exceptionOrNull()
                assertEquals("账号数据已重置，请重新登录", failure?.message)
                assertTrue(graph.sessions.accounts.value.isEmpty())
                assertFalse(graph.repository.canReportPlayback())

                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                assertEquals("200", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
            }
            storage.withGraph { graph ->
                assertEquals("200", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
            }
        }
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

    @Test fun localSamplesKeepTheirGuestOrPrivateBindingAcrossRoleChangesAndReopen() = runBlocking {
        val sample = PlaybackPosition(BVID, 42, 1_000, 60_000, "游客", "")
        withIsolatedAppGraphStorage(client()) { storage ->
            storage.withGraph { graph ->
                val guest = graph.progress.bind()
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                assertTrue(graph.mine.current().anonymous)
                val privateSample = graph.progress.bind()
                guest.write(sample)
                graph.sessions.select("100", AccountRole.HEARTBEAT)
                graph.progress.write(sample.copy(positionMs = 2_000, title = "已登录"))
                privateSample.write(sample.copy(positionMs = 3_000, title = "无痕"))
                graph.sessions.select(null, AccountRole.HEARTBEAT)
                graph.progress.write(sample.copy(positionMs = 4_000, title = "永久无痕"))
            }
            storage.withGraph { graph ->
                assertTrue(graph.mine.current().anonymous)
                graph.progress.write(sample.copy(positionMs = 5_000, title = "重开无痕"))
                val dao = graph.database.historyDao()
                val guest = dao.history("guest").first().single()
                val main = dao.history("100").first().single()
                assertEquals("游客", guest.title)
                assertEquals(1_000L, guest.positionMs)
                assertEquals("已登录", main.title)
                assertEquals(2_000L, main.positionMs)
            }
        }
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

    @Test fun pauseSurvivesStaleStatusReturningFirst() = overlappingStatus(paused = true, statusFirst = true)
    @Test fun pauseSurvivesStaleStatusReturningLast() = overlappingStatus(paused = true, statusFirst = false)
    @Test fun resumeSurvivesStaleStatusReturningFirst() = overlappingStatus(paused = false, statusFirst = true)
    @Test fun resumeSurvivesStaleStatusReturningLast() = overlappingStatus(paused = false, statusFirst = false)

    private fun overlappingStatus(paused: Boolean, statusFirst: Boolean) = runBlocking {
        val post = PendingResponse()
        val get = PendingResponse()
        val http = client(pausedKey = if (paused) null else "200") { path ->
            if (path == BiliEndpoints.pauseHistory) post.hold()
            if (path == "/x/v2/history/shadow" && post.started.isCompleted) get.hold()
        }
        withIsolatedAppGraphStorage(http) { storage ->
            storage.withGraph { graph ->
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                assertEquals(!paused, graph.history.syncHistoryPause(graph.api))
                assertEquals(listOf("200:/x/v2/history/shadow:"), calls.toList())
                graph.assertPlaybackReporting(!paused)
                val before = calls.size
                withTimeout(10_000) {
                    try {
                        val toggle = async { graph.history.syncHistoryPause(graph.api, paused) }
                        post.started.await()
                        val status = async { graph.history.syncHistoryPause(graph.api) }
                        get.started.await()
                        if (statusFirst) {
                            get.release.countDown()
                            assertEquals(!paused, status.await())
                        }
                        post.release.countDown()
                        assertEquals(paused, toggle.await())
                        if (!statusFirst) {
                            assertEquals(JsonPrimitive(paused), graph.settings.preferences.value.value("historyPause"))
                            get.release.countDown()
                            assertNull(status.await())
                        }
                    } finally {
                        post.release.countDown()
                        get.release.countDown()
                    }
                }
                assertEquals(listOf("200:${BiliEndpoints.pauseHistory}:$paused", "200:/x/v2/history/shadow:"), calls.drop(before))
                graph.assertPlaybackReporting(paused)
            }
            storage.withGraph { it.assertPlaybackReporting(paused) }
        }
    }

    private suspend fun AppGraph.assertPlaybackReporting(paused: Boolean?, key: String = "200") {
        assertEquals(paused?.let { JsonPrimitive(it) }, settings.preferences.value.value("historyPause"))
        val before = calls.size
        val response = repository.heartbeat(BVID, 42, 5)
        if (paused == true) assertNull(response) else assertNotNull(response)
        assertEquals(if (paused == true) emptyList() else listOf("$key:${BiliEndpoints.heartBeat}:"), calls.drop(before))
    }

    @Test fun clearedAccountsRetireResumeEvenWhenSettingsResetFails() =
        partialReset(failAccounts = false, failSettings = true)

    @Test fun failedAccountAndSettingsResetsKeepResumeValid() =
        partialReset(failAccounts = true, failSettings = true)

    @Test fun clearedSettingsRetireResumeEvenWhenAccountResetFails() =
        partialReset(failAccounts = true, failSettings = false)

    private fun partialReset(failAccounts: Boolean, failSettings: Boolean) = runBlocking {
        val resume = PendingResponse()
        val http = client(pausedKey = "200") { if (it == BiliEndpoints.pauseHistory) resume.hold() }
        val retained = failAccounts && failSettings
        suspend fun verify(graph: AppGraph) {
            assertEquals(if (failAccounts) "100" else null, graph.sessions.accountFor(AccountRole.MAIN)?.id)
            assertEquals(if (failAccounts) "200" else null, graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
            graph.assertPlaybackReporting(if (failSettings) !failAccounts else null)
        }
        withIsolatedAppGraphStorage(http) { storage ->
            var resetting = false
            storage.withGraph(
                beforeSettingsCommit = { if (resetting && failSettings) throw IOException("settings") },
                beforeAccountsCommit = { if (resetting && failAccounts) throw IOException("accounts") },
            ) { graph ->
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                val owner = checkNotNull(graph.sessions.accountFor(AccountRole.HEARTBEAT)).roleKey
                assertEquals(true, graph.history.syncHistoryPause(graph.api))
                val pending = async { graph.history.syncHistoryPause(graph.api, false) }
                try {
                    withTimeout(10_000) { resume.started.await() }
                    resetting = true
                    val failure = runCatching {
                        clearIndependentStores({ graph.sessions.resetAccounts() }, { graph.settings.resetAll() })
                    }.exceptionOrNull()
                    assertTrue(failure is IOException)
                    assertEquals(if (failAccounts) "accounts" else "settings", failure?.message)
                    if (retained) assertTrue(generateSequence(failure) { it.cause }.any { cause ->
                        cause.suppressed.any { it is IOException && it.message == "settings" }
                    })
                    assertEquals(if (failAccounts) owner else null, graph.sessions.accountFor(AccountRole.HEARTBEAT)?.roleKey)
                    assertEquals(if (failSettings) JsonPrimitive(true) else null, graph.settings.preferences.value.value("historyPause"))
                } finally {
                    resetting = false
                    resume.release.countDown()
                }
                assertEquals(if (retained) false else null, pending.await())
                assertEquals(listOf("200:/x/v2/history/shadow:", "200:${BiliEndpoints.pauseHistory}:false"), calls.toList())
                verify(graph)
            }
            storage.withGraph { reopened ->
                verify(reopened)
                if (!failAccounts) {
                    reopened.sessions.importAccounts(account(200, AccountRole.HEARTBEAT, 201))
                    assertEquals("200", reopened.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                    reopened.assertPlaybackReporting(true)
                    val before = calls.size
                    assertEquals(false, reopened.history.syncHistoryPause(reopened.api, false))
                    assertEquals(listOf("201:${BiliEndpoints.pauseHistory}:false"), calls.drop(before))
                    reopened.assertPlaybackReporting(false, "201")
                }
            }
        }
    }

    @Test fun pauseCommitPrecedesTheWaitingWatchRoundTrip() = switchDuringCommit(paused = true)
    @Test fun resumeCommitPrecedesTheWaitingWatchRoundTrip() = switchDuringCommit(paused = false)
    @Test fun failedResumeCommitReleasesSwitchAndKeepsReportingPaused() =
        switchDuringCommit(paused = false, fail = true)

    private fun switchDuringCommit(paused: Boolean, fail: Boolean = false) = runBlocking {
        withIsolatedAppGraphStorage(client(pausedKey = if (paused) null else "200")) { storage ->
            var beforeCommit: (() -> Unit)? = null
            val expected = if (fail) !paused else paused
            storage.withGraph(beforeSettingsCommit = { next ->
                beforeCommit?.let { changeOwner ->
                    beforeCommit = null
                    val cache = checkNotNull(next[stringPreferencesKey("local_cache_json")])
                    assertEquals(JsonPrimitive(paused), Json.parseToJsonElement(cache).jsonObject["historyPause"])
                    changeOwner()
                    if (fail) throw IOException("commit failed")
                }
            }) { graph ->
                val sessions = graph.sessions
                sessions.importAccounts(account(100, AccountRole.MAIN))
                sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                assertEquals(!paused, graph.history.syncHistoryPause(graph.api))
                val owner = checkNotNull(sessions.accountFor(AccountRole.HEARTBEAT)).roleKey
                lateinit var switch: Deferred<Unit>
                beforeCommit = {
                    switch = async(start = CoroutineStart.UNDISPATCHED) {
                        sessions.selectTemporarily("100", AccountRole.HEARTBEAT)
                        assertEquals("100", sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                        assertEquals(JsonPrimitive(expected), graph.settings.preferences.value.value("historyPause"))
                        sessions.selectTemporarily("200", AccountRole.HEARTBEAT)
                    }
                    assertTrue(switch.isActive)
                    assertEquals(owner, sessions.accountFor(AccountRole.HEARTBEAT)?.roleKey)
                    assertEquals(JsonPrimitive(!paused), graph.settings.preferences.value.value("historyPause"))
                }
                val result = runCatching { graph.history.syncHistoryPause(graph.api, paused) }
                if (fail) assertTrue(result.exceptionOrNull() is IOException) else assertEquals(paused, result.getOrThrow())
                assertNull(beforeCommit)
                withTimeout(10_000) { switch.await() }
                assertEquals("200", sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                assertNotEquals(owner, sessions.accountFor(AccountRole.HEARTBEAT)?.roleKey)
                assertEquals(listOf("200:/x/v2/history/shadow:", "200:${BiliEndpoints.pauseHistory}:$paused"), calls.toList())
                graph.assertPlaybackReporting(expected)
            }
            storage.withGraph { reopened ->
                assertEquals("200", reopened.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
                reopened.assertPlaybackReporting(expected)
            }
        }
    }

    @Test fun watchRoleRoundTripRetiresPendingStatus() = lateStatus(false)
    @Test fun sameUidNewCredentialsRetirePendingStatus() = lateStatus(true)
    @Test fun sameUidNewCredentialsRetirePendingResume() = lateStatus(true, paused = false)
    @Test fun watchRoleRoundTripRetiresPendingPause() = lateStatus(false, paused = true)
    @Test fun sameUidNewCredentialsRetirePendingPause() = lateStatus(true, paused = true)

    private fun lateStatus(reimport: Boolean, paused: Boolean? = null) = runBlocking {
        val response = PendingResponse()
        withIsolatedAppGraphStorage(client(pausedKey = "200") { response.hold() }) { storage ->
            storage.withGraph { graph ->
                graph.sessions.importAccounts(account(100, AccountRole.MAIN))
                graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT))
                val pending = async { graph.history.syncHistoryPause(graph.api, paused) }
                try {
                    withTimeout(10_000) { response.started.await() }
                    if (reimport) graph.sessions.importAccounts(account(200, AccountRole.HEARTBEAT, 201))
                    else {
                        graph.sessions.selectTemporarily("100", AccountRole.HEARTBEAT)
                        graph.sessions.selectTemporarily("200", AccountRole.HEARTBEAT)
                    }
                } finally { response.release.countDown() }
                assertNull(pending.await())
                assertNull(graph.settings.preferences.value.value("historyPause"))
            }
            storage.withGraph { assertNull(it.settings.preferences.value.value("historyPause")) }
        }
        val expected = if (paused == null) "200:/x/v2/history/shadow:" else "200:${BiliEndpoints.pauseHistory}:$paused"
        assertEquals(listOf(expected), calls.toList())
    }

    private fun account(mid: Int, role: AccountRole, key: Int = mid) = """{"$mid":{"type":[${role.ordinal}],
        "accessKey":"$key","cookies":{"SESSDATA":"cookie-$key","bili_jct":"csrf-$key"}}}"""

    private companion object { const val BVID = "BV17x411w7KC" }
}
