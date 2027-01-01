package com.example.piliplus.feature.player

import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PugvFavoriteViewModelTest {
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val server = MockWebServer()
    private lateinit var model: PugvFavoriteViewModel
    private val responses = LinkedBlockingQueue<() -> MockResponse>()
    private val responseGates = mutableListOf<CountDownLatch>()
    private val cancelledPaths = Channel<String>(Channel.UNLIMITED)
    private val resolvedAccounts = mutableListOf<String?>()
    private val retired = mutableSetOf<String?>()

    @Before fun setUp() {
        Dispatchers.setMain(main)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                responses.poll(5, TimeUnit.SECONDS)?.invoke() ?: MockResponse.Builder().code(500).build()
        }
        server.start()
        val http = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun callFailed(call: Call, ioe: IOException) {
                if (call.isCanceled()) cancelledPaths.trySend(call.request().url.encodedPath)
            }
        }).build()
        model = PugvFavoriteViewModel.factory({ it !in retired }) { account ->
            resolvedAccounts += account
            BiliApiClient(
                session = if (account == null) AnonymousSession else TestSession(account),
                client = http,
                baseUrl = server.url("/").toString(),
            )
        }.create(PugvFavoriteViewModel::class.java)
    }

    @After fun tearDown() {
        try {
            try {
                runBlocking(main) { stopRequests() }
            } finally {
                responseGates.forEach { it.countDown() }
                server.close()
            }
        } finally {
            Dispatchers.resetMain()
            main.close()
        }
    }

    @Test fun onlyInitialFavoredOneSeedsTheStarForEachBinding() = runBlocking(main) {
        model.bind(41, "a", null)
        assertFalse(model.state.value.favorited)
        model.bind(41, "a", 1)
        assertFalse(model.state.value.favorited)
        model.bind(42, "a", 2)
        assertFalse(model.state.value.favorited)
        model.bind(43, "a", 1)
        assertTrue(model.state.value.favorited)
        model.bind(43, "a", null)
        model.bind(43, "a", 0)
        assertTrue(model.state.value.favorited)
    }

    @Test fun addThenDeletePostsTheSeasonAndKeepsSuccessfulChangesAcrossEpisodeMetadata() = runBlocking(main) {
        model.bind(42, "a", 0)
        enqueueSuccess()
        model.toggle(model.state.value)
        assertRequest("add", 42, "a")
        assertEquals(PugvFavoriteState(42, "a", true, notice = "收藏成功"), settled())
        model.clearNotice()
        assertNull(model.state.value.notice)

        model.bind(42, "a", 0)
        assertTrue(model.state.value.favorited)
        enqueueSuccess()
        model.toggle(model.state.value)
        assertRequest("del", 42, "a")
        assertEquals(PugvFavoriteState(42, "a", false, notice = "取消收藏成功"), settled())
        model.bind(42, "a", 1)
        assertFalse(model.state.value.favorited)
        assertEquals(2, server.requestCount)
    }

    @Test fun duplicateTapsPostTwiceAndEachSuccessFlipsTheCurrentStar() = runBlocking(main) {
        model.bind(42, "a", 0)
        val first = toggleAndHoldResponse("add", 42, "a")
        model.bind(42, "a", 1)
        val second = toggleAndHoldResponse("add", 42, "a")
        assertEquals(PugvFavoriteState(42, "a", busy = true), model.state.value)
        assertEquals(listOf("a", "a"), resolvedAccounts)

        second.countDown()
        assertEquals(
            PugvFavoriteState(42, "a", favorited = true, busy = true, notice = "收藏成功"),
            withTimeout(5_000) { model.state.first { it.favorited } },
        )
        model.clearNotice()
        assertNull(model.state.value.notice)
        first.countDown()
        assertEquals(PugvFavoriteState(42, "a", notice = "收藏成功"), settled())
        assertEquals(2, server.requestCount)
    }

    @Test fun serverErrorKeepsTheOriginalValueAndRetryUsesTheSameEndpoint() = runBlocking(main) {
        model.bind(42, "a", 1)
        enqueueResponse("""{"code":-400,"message":"课程收藏失败"}""")
        model.toggle(model.state.value)
        assertRequest("del", 42, "a")
        assertEquals(PugvFavoriteState(42, "a", true, notice = "课程收藏失败"), settled())

        enqueueSuccess()
        model.toggle(model.state.value)
        assertRequest("del", 42, "a")
        assertEquals(PugvFavoriteState(42, "a", false, notice = "取消收藏成功"), settled())
    }

    @Test fun clearingTheViewModelCancelsAllRequestsWithoutChangingTheStarOrPostingANotice() = runBlocking(main) {
        model.bind(42, "a", 1)
        toggleAndHoldResponse("del", 42, "a")
        toggleAndHoldResponse("del", 42, "a")
        stopRequests()
        repeat(2) { assertCancelled("del") }
        assertEquals(PugvFavoriteState(42, "a", true), model.state.value)
    }

    @Test fun accountAndSeasonSwitchesCancelOldRequestsAndDiscardTheirResults() = runBlocking(main) {
        model.bind(42, "a", 0)
        val oldSuccess = toggleAndHoldResponse("add", 42, "a")
        val oldFailure = toggleAndHoldResponse("add", 42, "a", """{"code":-400,"message":"旧账号失败"}""")

        model.bind(42, "b", 1)
        assertEquals(PugvFavoriteState(42, "b", true), model.state.value)
        repeat(2) { assertCancelled("add") }
        val oldSeason = toggleAndHoldResponse("del", 42, "b")
        oldSuccess.countDown()
        oldFailure.countDown()
        assertEquals(PugvFavoriteState(42, "b", favorited = true, busy = true), model.state.value)

        model.bind(43, "b", 1)
        assertEquals(PugvFavoriteState(43, "b", true), model.state.value)
        assertCancelled("del")
        oldSeason.countDown()
        enqueueSuccess()
        model.toggle(model.state.value)
        assertRequest("del", 43, "b")
        assertEquals(PugvFavoriteState(43, "b", false, notice = "取消收藏成功"), settled())
        assertEquals(listOf("a", "a", "b", "b"), resolvedAccounts)
    }

    @Test fun retiredMainRejectsClicksAndResultsEvenBeforeRecomposition() = runBlocking(main) {
        model.bind(42, "a", 0)
        val rendered = model.state.value
        val old = toggleAndHoldResponse("add", 42, "a")
        retired += "a"
        model.toggle(rendered)
        old.countDown()
        assertEquals(rendered, settled())
        model.bind(42, "a-renewed", 0)
        model.toggle(rendered)
        assertEquals(listOf("a"), resolvedAccounts)
        enqueueSuccess()
        model.toggle(model.state.value)
        assertRequest("add", 42, "a-renewed")
        assertTrue(settled().favorited)
        assertEquals(2, server.requestCount)
    }

    @Test fun guestAndSessionWithoutCsrfStillPostButInvalidSeasonDoesNot() = runBlocking(main) {
        model.bind(0, "a", 1)
        model.toggle(model.state.value)
        assertEquals(PugvFavoriteState(mainKey = "a"), model.state.value)
        assertTrue(resolvedAccounts.isEmpty())
        assertEquals(0, server.requestCount)

        model.bind(42, null, null)
        enqueueResponse("""{"code":-101,"message":"请先登录"}""")
        model.toggle(model.state.value)
        assertRequest("add", 42, null)
        assertEquals(PugvFavoriteState(42, notice = "请先登录"), settled())

        model.bind(42, "expired", 1)
        enqueueSuccess()
        model.toggle(model.state.value)
        assertRequest("del", 42, "expired")
        assertEquals(PugvFavoriteState(42, "expired", false, notice = "取消收藏成功"), settled())
        assertEquals(listOf(null, "expired"), resolvedAccounts)
    }

    private suspend fun stopRequests() {
        withTimeout(5_000) { model.viewModelScope.coroutineContext[Job]?.cancelAndJoin() }
    }

    private suspend fun settled() = withTimeout(5_000) { model.state.first { !it.busy } }

    private fun enqueueSuccess() = enqueueResponse("""{"code":0}""")

    private fun enqueueResponse(json: String) {
        responses.add { response(json) }
    }

    private fun toggleAndHoldResponse(
        action: String,
        season: Long,
        account: String,
        json: String = """{"code":0}""",
    ): CountDownLatch {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1).also { responseGates += it }
        responses.add {
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            response(json)
        }
        model.toggle(model.state.value)
        assertRequest(action, season, account)
        // Ensure this server response is assigned before another request can start.
        assertTrue(started.await(5, TimeUnit.SECONDS))
        return release
    }

    private fun response(json: String) = MockResponse.Builder()
        .addHeader("Content-Type", "application/json")
        .body(json)
        .build()

    private suspend fun assertCancelled(action: String) {
        assertEquals("/pugv/app/web/favorite/$action", withTimeout(5_000) { cancelledPaths.receive() })
    }

    private fun assertRequest(action: String, season: Long, account: String?) {
        val request = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        val csrf = account?.takeUnless { it == "expired" }?.let { "fixture-$it" }.orEmpty()
        assertEquals("POST /pugv/app/web/favorite/$action HTTP/1.1", request.requestLine)
        assertEquals("application/x-www-form-urlencoded", request.headers["Content-Type"])
        assertEquals(account?.let { "SESSDATA=fixture-$it" }, request.headers["Cookie"])
        assertEquals(listOf("csrf=$csrf", "season_id=$season"), request.body!!.utf8().split('&').sorted())
    }

    private class TestSession(private val account: String) : NetworkSession {
        override val csrf = if (account == "expired") null else "fixture-$account"
        override val accessKey: String? = null
        override fun cookieHeader(url: String) = "SESSDATA=fixture-$account"
        override fun onCookies(url: String, cookies: List<Cookie>) = Unit
    }
}
