package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FollowRelationExtraTest {
    @Before fun setUp() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun waitUntil(timeoutMillis: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        while (!condition()) {
            if (System.nanoTime() >= deadline) throw AssertionError("wait timed out")
            Thread.sleep(5)
        }
    }

    private fun fixture(vararg responses: String, card: String? = null): Pair<BiliRepository, MutableList<Request>> {
        val queue = ArrayDeque(responses.toList())
        val recorded = Collections.synchronizedList(mutableListOf<Request>())
        val session = object : NetworkSession by AnonymousSession {
            override val csrf: String = "csrf-1"
            override fun bind(url: String): NetworkSession = this
            override fun csrfFor(url: String): String = "csrf-1"
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            recorded += chain.request()
            val body = if (chain.request().url.encodedPath == "/x/web-interface/card") checkNotNull(card) else queue.removeFirst()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toByteArray(Charsets.UTF_8).toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        return BiliRepository(BiliApiClient(session = session, client = client)) to recorded
    }

    @Test fun titlesMatchFlutterBaseline() {
        assertEquals("我关注的3人也关注了Alice", followRelationTitle(false, 3, "Alice"))
        assertEquals("我关注的0人也关注了TA", followRelationTitle(false, 0, null))
        assertEquals("我与Alice的共同关注", followRelationTitle(true, 2, "Alice"))
        assertEquals("共同关注", followRelationTitle(true, 2, ""))
    }

    @Test fun followedUpPaginatesAndTogglesFollow() = runBlocking {
        val (repo, requests) = fixture(
            """{"code":0,"data":{"total":2,"list":[{"mid":10,"uname":"U1","face":"http://a/1.jpg","sign":"s1","attribute":0}]}}""",
            """{"code":0,"data":{"total":2,"list":[{"mid":11,"uname":"U2","face":"https://a/2.jpg","sign":"s2","attribute":2}]}}""",
            """{"code":0,"data":{}}""",
        )
        val model = FollowRelationExtraViewModel(repo, sameFollowing = false, mid = 99L, initialName = "UP")
        waitUntil { !model.state.value.loading && model.state.value.items.size == 1 }
        assertEquals("/x/relation/followings/followed_upper", requests[0].url.encodedPath)
        assertEquals("99", requests[0].url.queryParameter("vmid"))
        assertEquals("1", requests[0].url.queryParameter("pn"))
        assertEquals(1, model.state.value.items.size)
        assertFalse(model.state.value.end)

        model.loadMore()
        waitUntil { !model.state.value.loadingMore && model.state.value.items.size == 2 }
        assertEquals("2", requests[1].url.queryParameter("pn"))
        assertEquals(2, model.state.value.items.size)
        assertTrue(model.state.value.end)

        model.toggleFollow(model.state.value.items.first())
        waitUntil { requests.size >= 3 && model.state.value.items.first().following }
        assertEquals("/x/relation/modify", requests[2].url.encodedPath)
        assertTrue(model.state.value.items.first().following)
    }

    @Test fun sameFollowingLoadsMissingNameAndUsesSameFollowingEndpoint() = runBlocking {
        val (repo, requests) = fixture(
            """{"code":0,"data":{"total":1,"list":[{"mid":20,"uname":"Mutual","face":"https://a/3.jpg","sign":"","attribute":6}]}}""",
            card = """{"code":0,"data":{"card":{"name":"Bob"}}}""",
        )
        val model = FollowRelationExtraViewModel(repo, sameFollowing = true, mid = 77L, initialName = "")
        waitUntil { !model.state.value.loading && model.state.value.name == "Bob" && model.state.value.items.size == 1 }
        assertTrue(requests.any { it.url.encodedPath == "/x/web-interface/card" && it.url.queryParameter("mid") == "77" })
        assertTrue(requests.any { it.url.encodedPath == "/x/relation/same/followings" && it.url.queryParameter("vmid") == "77" })
        assertEquals("Bob", model.state.value.name)
        assertEquals(1, model.state.value.items.size)
        assertTrue(model.state.value.items.first().following)
    }
}
