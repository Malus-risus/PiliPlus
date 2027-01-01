package com.example.piliplus.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DynamicPublicationsTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()

    @Before fun mainDispatcher() { Dispatchers.setMain(dispatcher) }
    @After fun cleanUp() { store.clear(); Dispatchers.resetMain() }

    @Test fun matchingAuthorQueuesInsertionAfter450msWithoutAnAnonymousCheckByDefault() = runTest(dispatcher) {
        val fixture = Fixture()
        val model = publications(fixture)
        val start = currentTime

        model.created(AUTHOR, ID, TEXT)
        advanceTimeBy(449)
        runCurrent()
        assertTrue(fixture.requests.isEmpty())
        assertTrue(model.pending.value.isEmpty())

        finishPublications(model)

        assertEquals(450L, currentTime - start)
        val item = model.pending.value.single()
        assertEquals(ID, item.id)
        assertEquals(TEXT, item.content)
        val feed = BrowseViewModel(BrowseDataSource.Unavailable, "dynamic", emptyMap(), AUTHOR, loadImmediately = false)
        model.insertInto(feed)
        assertEquals(item, feed.state.value.items.single().copy(rowId = null))
        assertTrue(model.pending.value.isEmpty())
        assertDetailRequest(fixture.requests.single(), anonymous = false)
        assertTrue(model.results.value.isEmpty())
    }

    @Test fun deliveryRechecksTheRoleAndConsumesAllEqualPostsOnceAfterRefresh() = runTest(dispatcher) {
        val fixture = Fixture()
        val model = publications(fixture)
        val feed = BrowseViewModel(object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(BrowseItem("old", "原动态")))
        }, "dynamic", emptyMap(), AUTHOR)
        model.created(AUTHOR, ID, TEXT)
        finishPublications(model)
        val first = model.pending.value.single()
        feed.refresh()
        model.insertInto(feed)
        assertEquals(listOf(first), model.pending.value)
        model.created(AUTHOR, ID, TEXT)
        finishPublications(model)
        assertEquals(listOf(first, first), model.pending.value)
        fixture.current = false
        model.insertInto(feed)
        assertEquals("old", feed.state.value.items.single().id)
        assertEquals(2, model.pending.value.size)
        fixture.current = true
        model.insertInto(feed)
        model.insertInto(feed)
        assertEquals(listOf(ID, ID, "old"), feed.state.value.items.map { it.id })
        assertTrue(model.pending.value.isEmpty())
    }

    @Test fun enabledCheckQueriesAnonymouslyAfterFiveSecondsAndDismissConsumesTheResult() = runTest(dispatcher) {
        val fixture = Fixture(heartbeatMid = OTHER_ACCOUNT)
        val model = publications(fixture, preferences = checksEnabled)
        val start = currentTime

        model.created(AUTHOR, ID, TEXT)
        advanceTimeBy(4_999)
        runCurrent()
        assertTrue(fixture.requests.none { it.isAnonymous() })
        assertTrue(model.results.value.isEmpty())

        finishPublications(model)

        assertEquals(5_000L, currentTime - start)
        val (anonymous, signedIn) = fixture.requests.partition { it.isAnonymous() }
        assertDetailRequest(signedIn.single(), anonymous = false)
        assertDetailRequest(anonymous.single(), anonymous = true)
        assertEquals("DedeUserID=$OTHER_ACCOUNT; SESSDATA=synthetic", signedIn.single().boundCookie())
        assertEquals("main-csrf", signedIn.single().url.queryParameter("csrf"))
        assertNull(anonymous.single().boundCookie())
        assertNull(anonymous.single().url.queryParameter("csrf"))
        val result = model.results.value.single()
        assertEquals(DynamicCheck(ID, TEXT, visible = false), result)
        model.dismiss(result)
        assertTrue(model.results.value.isEmpty())
    }

    @Test fun editorInsertsBothPostsButOnlyChecksThePublicOne() = runTest(dispatcher) {
        val fixture = Fixture()
        val model = publications(fixture, preferences = checksEnabled)
        for (privatePost in listOf(true, false)) {
            val editor = BrowseViewModel(BiliBrowseDataSource(fixture.repository), "dynamicEditor",
                mapOf("text" to TEXT), AUTHOR)
            editor.publishDynamic(checkNotNull(editor.originalBody), emptyList(),
                mapOf("private" to if (privatePost) "1" else "0"), model)
            editor.viewModelScope.coroutineContext.job.children.toList().joinAll()
            assertEquals("back" to emptyMap<String, String>(), editor.navigation.value)
            finishPublications(model)
            assertEquals(ID, model.pending.value.single().id)
            val feed = BrowseViewModel(BrowseDataSource.Unavailable, "dynamic", emptyMap(), AUTHOR, loadImmediately = false)
            model.insertInto(feed)
            assertEquals(ID, feed.state.value.items.single().id)
            assertTrue(model.pending.value.isEmpty())
            val reads = fixture.requests.filter { it.url.encodedPath == BiliEndpoints.dynamicDetail }
            assertDetailRequest(reads.single { !it.isAnonymous() }, anonymous = false)
            if (privatePost) {
                assertEquals(1, reads.size)
                assertTrue(model.results.value.isEmpty())
            } else {
                assertDetailRequest(reads.single { it.isAnonymous() }, anonymous = true)
                assertEquals(DynamicCheck(ID, TEXT, visible = false), model.results.value.single())
            }
            fixture.requests.clear()
        }
    }

    @Test fun differentViewModelAccountSkipsBothRequests() = runTest(dispatcher) {
        assertPublicationSkipped(Fixture(), mid = OTHER_ACCOUNT)
    }

    @Test fun differentCookieAccountSkipsBothRequests() = runTest(dispatcher) {
        assertPublicationSkipped(Fixture(cookieMid = OTHER_ACCOUNT), mid = AUTHOR)
    }

    @Test fun replacedMainBeforeDetailSkipsBothDelayedRequestsEvenWithSameMid() = runTest(dispatcher) {
        val fixture = Fixture()
        val model = publications(fixture, preferences = checksEnabled)
        model.created(AUTHOR, ID, TEXT)
        advanceTimeBy(449)
        fixture.current = false
        finishPublications(model)
        assertTrue(fixture.requests.isEmpty())
        assertTrue(model.pending.value.isEmpty())
        assertTrue(model.results.value.isEmpty())
    }

    @Test fun mainReplacedDuringDetailDropsTheResponseAndSkipsVisibilityCheck() = runTest(dispatcher) {
        val fixture = Fixture()
        val switched = CountDownLatch(1)
        fixture.onRequest = {
            fixture.current = false
            switched.countDown()
        }
        val model = publications(fixture, preferences = checksEnabled)
        model.created(AUTHOR, ID, TEXT)
        advanceTimeBy(450)
        runCurrent()
        // Keep virtual time at 450 ms until the real IO dispatcher has entered the request.
        assertTrue(switched.await(5, TimeUnit.SECONDS))
        finishPublications(model)
        assertDetailRequest(fixture.requests.single(), anonymous = false)
        assertTrue(model.pending.value.isEmpty())
        assertTrue(model.results.value.isEmpty())
    }

    @Test fun mainReplacedDuringAnonymousCheckDropsTheDialog() = runTest(dispatcher) {
        val fixture = Fixture()
        fixture.onRequest = { if (it.isAnonymous()) fixture.current = false }
        val model = publications(fixture, preferences = checksEnabled)
        model.created(AUTHOR, ID, TEXT)
        finishPublications(model)
        assertDetailRequest(fixture.requests.single { it.isAnonymous() }, anonymous = true)
        assertTrue(model.results.value.isEmpty())
    }

    private suspend fun TestScope.assertPublicationSkipped(fixture: Fixture, mid: Long) {
        val model = publications(fixture, mid, preferences = checksEnabled)
        model.created(AUTHOR, ID, TEXT)
        finishPublications(model)

        assertTrue(fixture.requests.isEmpty())
        assertTrue(model.pending.value.isEmpty())
        assertTrue(model.results.value.isEmpty())
    }

    private suspend fun TestScope.finishPublications(model: DynamicPublications) {
        advanceUntilIdle()
        // ViewModel jobs can still be waiting for Dispatchers.IO after the virtual delays run.
        model.viewModelScope.coroutineContext.job.children.toList().joinAll()
    }

    private fun publications(fixture: Fixture, mid: Long = AUTHOR, preferences: AppPreferences = AppPreferences()) =
        ViewModelProvider(store, object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                modelClass.cast(DynamicPublications(fixture.repository, MutableStateFlow(preferences), mid) { fixture.current })
        })[DynamicPublications::class.java]

    private fun assertDetailRequest(request: Request, anonymous: Boolean) {
        assertEquals(BiliEndpoints.dynamicDetail, request.url.encodedPath)
        assertEquals(ID, request.url.queryParameter("id"))
        assertEquals(anonymous, request.isAnonymous())
    }

    private class Fixture(cookieMid: Long = AUTHOR, heartbeatMid: Long = cookieMid) {
        val requests = ConcurrentLinkedQueue<Request>()
        @Volatile var current = true
        var onRequest: (Request) -> Unit = {}
        private class AccountSession(private val mid: Long, override val csrf: String) : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession = this
            override fun csrfFor(url: String): String = csrf
            override fun cookieHeader(url: String): String = "DedeUserID=$mid; SESSDATA=synthetic"
        }
        private val main = AccountSession(cookieMid, "main-csrf")
        private val heartbeat = AccountSession(heartbeatMid, "heartbeat-csrf")
        private val session = object : NetworkSession by main {
            override fun bind(url: String): NetworkSession = if (url.endsWith(BiliEndpoints.dynamicDetail)) heartbeat else main
        }
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            onRequest(request)
            val body = when {
                request.url.encodedPath == BiliEndpoints.createDynamic -> """{"code":0,"data":{"dyn_id":"$ID"}}"""
                request.isAnonymous() -> """{"code":-404,"message":"not found"}"""
                else -> DETAIL
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val repository = BiliRepository(BiliApiClient(session = session, client = client))
    }

    private companion object {
        const val AUTHOR = 42L
        const val OTHER_ACCOUNT = 43L
        const val ID = "100"
        const val TEXT = "正文"
        const val DETAIL = """{"code":0,"data":{"item":{"id_str":"$ID","modules":{"module_author":{"mid":$AUTHOR},"module_dynamic":{"desc":{"text":"$TEXT"}}}}}}"""
        val checksEnabled = AppPreferences(setting = JsonObject(mapOf("enableCreateDynAntifraud" to JsonPrimitive(true))))

        fun Request.isAnonymous() = tag(NetworkSession::class.java) === AnonymousSession

        fun Request.boundCookie() = tag(NetworkSession::class.java)?.cookieHeader(url.toString())
    }
}
