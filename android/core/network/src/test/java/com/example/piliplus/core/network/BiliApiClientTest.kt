package com.example.piliplus.core.network

import java.net.InetAddress
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cookie
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** These tests run only in GitHub Actions, as required by AGENTS.md. */
class BiliApiClientTest {
    private lateinit var server: MockWebServer

    @Before fun startServer() {
        server = MockWebServer()
        server.start()
    }

    @After fun closeServer() = server.close()

    private fun api(session: NetworkSession = AnonymousSession, clock: () -> Long = { 1702204169 }) =
        BiliApiClient(session = session, baseUrl = server.url("/").toString(), clock = clock)

    private fun response(body: String, code: Int = 200): MockResponse = MockResponse.Builder()
        .code(code).addHeader("Content-Type", "application/json").body(body).build()

    @Test fun payloadPreservesFutureFieldsAndArrayResponses() = runBlocking {
        server.enqueue(response("""{"code":0,"data":{"id":1,"future":{"nested":[1,2]}}}"""))
        server.enqueue(response("""{"code":0,"result":[{"id":2},{"id":3}]}"""))
        server.enqueue(response("""{"code":0,"data":null,"result":{"resolved":true}}"""))
        val api = api()
        assertEquals(2, api.get("/object").obj("future").array("nested").size)
        assertEquals(2, api.get("/array").array("items").size)
        assertTrue(api.get("/null-data").boolean("resolved"))
    }

    @Test fun pollingEnvelopePreservesBusinessStateWhileOrdinaryCallsThrow() = runBlocking {
        val body = """{"code":86039,"message":"等待扫码","data":{"auth_code":"pending"}}"""
        server.enqueue(response(body))
        server.enqueue(response(body))
        val api = api()
        assertEquals(86039, api.getEnvelope("/poll").int("code"))
        val failure = runCatching { api.get("/normal") }.exceptionOrNull()
        assertTrue(failure is ApiException)
        assertEquals(86039, (failure as ApiException).code)
        assertEquals("pending", failure.payload!!.obj("data").string("auth_code"))
    }

    @Test fun httpFailuresAndMalformedSuccessfulJsonCannotBecomeEmptySuccess() = runBlocking {
        server.enqueue(response("""{"code":-101,"message":"请登录"}""", 401))
        server.enqueue(response("<html>unavailable</html>"))
        server.enqueue(response("""{"message":"missing code"}"""))
        server.enqueue(response("""{"code":true,"data":{"invalid":true}}"""))
        val session = SnapshotSession("account-one")
        val api = api(session)
        assertEquals(-101, (runCatching { api.get("/unauthorized") }.exceptionOrNull() as ApiException).code)
        assertTrue(session.expired)
        assertEquals(-32700, (runCatching { api.get("/html") }.exceptionOrNull() as ApiException).code)
        assertEquals(-32700, (runCatching { api.get("/missing-code") }.exceptionOrNull() as ApiException).code)
        assertEquals(-32700, (runCatching { api.get("/boolean-code") }.exceptionOrNull() as ApiException).code)
    }

    @Test fun formsReceiveTheBoundCsrfWithoutOverwritingAnExplicitToken() = runBlocking {
        server.enqueue(response("""{"code":0,"data":{}}"""))
        val api = api(SnapshotSession("account-one"))
        api.post("/change", mapOf("message" to "空 格", "csrf" to "explicit"))
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("SESSDATA=account-one", request.headers["Cookie"])
        val body = request.body!!.utf8()
        assertTrue(body.contains("csrf=explicit"))
        assertTrue(body.contains("csrf_token=csrf-account-one"))
        assertFalse(body.contains("csrf=csrf-account-one"))
        assertTrue(body.contains("message="))
    }

    @Test fun appSignedGetTransmitsRepeatedValuesAndTheIndependentGoldenSignature() = runBlocking {
        server.enqueue(response("""{"code":0,"data":{}}"""))
        api().get("/signed", repeatedAppParameters(), appSigned = true)
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("GET /signed?$repeatedAppEncodedQuery HTTP/1.1", request.requestLine)
        assertEquals(BiliApiClient.APP_USER_AGENT, request.headers["User-Agent"])
    }

    @Test fun appSignedPostTransmitsRepeatedFormValuesAndTheIndependentGoldenSignature() = runBlocking {
        server.enqueue(response("""{"code":0,"data":{}}"""))
        api().post(
            "/signed", repeatedAppParameters(), appSigned = true,
            query = linkedMapOf("scope" to listOf("b", "a"), "token" to "a+b"),
        )
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST /signed?scope=b&scope=a&token=a%2Bb HTTP/1.1", request.requestLine)
        assertEquals("application/x-www-form-urlencoded", request.headers["Content-Type"])
        // Form spaces use + while the independent App signing canonical query uses %20.
        assertEquals(repeatedAppEncodedQuery.replace("%20", "+"), request.body!!.utf8())
    }

    @Test fun unsignedQueriesAndFormsRetainRepeatedValuesWithoutEmptyIterableFields() = runBlocking {
        server.enqueue(response("""{"code":0,"data":{}}"""))
        server.enqueue(response("""{"code":0,"data":{}}"""))
        val parameters = linkedMapOf(
            "tag" to listOf("b", "a", "", "a+b"),
            "empty" to emptyList<String>(), "missing" to null,
        )
        val api = api()
        api.get("/plain", parameters)
        api.post("/plain", parameters, query = mapOf("q" to listOf("b", "a")))
        assertEquals(
            "GET /plain?tag=b&tag=a&tag=&tag=a%2Bb HTTP/1.1",
            server.takeRequest(5, TimeUnit.SECONDS)!!.requestLine,
        )
        val post = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST /plain?q=b&q=a HTTP/1.1", post.requestLine)
        assertEquals("tag=b&tag=a&tag=&tag=a%2Bb", post.body!!.utf8())
    }

    @Test fun accountSwitchCannotReassignDelayedResponseCookies() = runBlocking {
        for (directClient in listOf(false, true)) {
            server.enqueue(MockResponse.Builder().body("""{"code":0,"data":{}}""")
                .addHeader("Set-Cookie", "bili_jct=fresh; Path=/")
                .headersDelay(300, TimeUnit.MILLISECONDS).build())
            val first = SnapshotSession("first")
            val second = SnapshotSession("second")
            val switching = object : NetworkSession {
                @Volatile var active: NetworkSession = first
                override fun bind(url: String): NetworkSession = active
                override fun cookieHeader(url: String): String? = active.cookieHeader(url)
                override val csrf: String? get() = active.csrf
                override val accessKey: String? = null
                override fun onCookies(url: String, cookies: List<Cookie>) = active.onCookies(url, cookies)
            }
            val api = api(switching)
            val request = async(Dispatchers.IO) {
                if (directClient) api.httpClient.newCall(Request.Builder().url(server.url("/direct")).build())
                    .execute().use { it.body.string() }
                else api.get("/delayed").toString()
            }
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            switching.active = second
            request.await()
            assertEquals("fresh", first.received.single().value)
            assertTrue(second.received.isEmpty())
        }
    }

    @Test fun explicitCookiesAreNotForwardedToAnotherHostOnRedirect() = runBlocking {
        val destination = MockWebServer()
        destination.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val target = destination.url("/target").newBuilder().host("127.0.0.1").build()
            server.enqueue(MockResponse.Builder().code(302).addHeader("Location", target).build())
            destination.enqueue(response("""{"code":0,"data":{}}"""))
            val session = object : NetworkSession {
                override val csrf: String? = null
                override val accessKey: String? = null
                override fun cookieHeader(url: String): String? =
                    if (url.toHttpUrl().host == "localhost") "bound=origin" else null
                override fun onCookies(url: String, cookies: List<Cookie>) = Unit
            }
            val origin = server.url("/redirect").newBuilder().host("localhost").build()
            api(session).get(origin.toString(), headers = mapOf("Cookie" to "explicit=origin"))
            assertEquals("explicit=origin", server.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
            assertNull(destination.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
        } finally {
            destination.close()
        }
    }

    @Test fun rawPreservesTheSuppliedHttpSchemeAndBinaryBody() = runBlocking {
        val bytes = byteArrayOf(0, 1, 2, 127)
        server.enqueue(MockResponse.Builder().body(bytes.toString(Charsets.US_ASCII)).build())
        assertArrayEquals(bytes, api().raw(server.url("/raw").toString()))
    }

    @Test fun cancellationClosesARequestWhileItsBodyIsStillArriving() = runBlocking {
        server.enqueue(MockResponse.Builder().body("""{"code":0,"data":{}}""")
            .bodyDelay(5, TimeUnit.SECONDS).build())
        val cancellationObserved = CompletableDeferred<Boolean>()
        val observingClient = OkHttpClient.Builder().eventListener(object : EventListener() {
            override fun callFailed(call: Call, ioe: IOException) {
                cancellationObserved.complete(call.isCanceled())
            }
        }).build()
        val api = BiliApiClient(client = observingClient, baseUrl = server.url("/").toString())
        val request = async(Dispatchers.IO) { api.get("/slow-body") }
        assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        withTimeout(2000) {
            request.cancelAndJoin()
            assertTrue(cancellationObserved.await())
        }
        assertTrue(request.isCancelled)
    }

    @Test fun wbiKeysAreCachedWithAFullTimestampAndRenewAfterExpiry() = runBlocking {
        val keys = """{"code":-101,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
        server.enqueue(response(keys))
        server.enqueue(response("""{"code":0,"data":{}}"""))
        server.enqueue(response("""{"code":0,"data":{}}"""))
        val clock = AtomicLong(1702204169)
        val api = api(clock = clock::get)
        api.get("/x/wbi/first", mapOf("foo" to 114, "bar" to 514, "baz" to 1919810))
        api.get("/x/wbi/second")
        assertEquals(3, server.requestCount)
        server.takeRequest()
        assertEquals(
            "GET /x/wbi/first?foo=114&bar=514&baz=1919810&wts=1702204169" +
                "&w_rid=6149fdadf571698ca7e6a567265cd0ee HTTP/1.1",
            server.takeRequest().requestLine,
        )
        assertTrue(server.takeRequest().requestLine.contains("w_rid="))
        clock.addAndGet(6L * 60 * 60 + 1)
        server.enqueue(response(keys))
        server.enqueue(response("""{"code":0,"data":{}}"""))
        api.get("/x/wbi/third")
        assertEquals(5, server.requestCount)
    }

    private fun repeatedAppParameters(): Map<String, Any?> = linkedMapOf(
        "z" to "last", "tag" to listOf("空 格 📺", "", "b", "a", "空 格 📺"),
        "a&b" to listOf("x=y", "a+b"), "empty" to emptyList<String>(), "missing" to null,
        "sign" to "stale", "ts" to 0, "appkey" to "stale",
    )

    // Independent MD5 of this literal canonical query (without sign) + the baseline public App secret.
    private val repeatedAppEncodedQuery =
        "a%26b=x%3Dy&a%26b=a%2Bb&appkey=dfca71928277209b" +
            "&tag=%E7%A9%BA%20%E6%A0%BC%20%F0%9F%93%BA&tag=&tag=b&tag=a" +
            "&tag=%E7%A9%BA%20%E6%A0%BC%20%F0%9F%93%BA&ts=1702204169&z=last" +
            "&sign=459ddae04c86a4e3f05b1364e2c5fc8a"

    private class SnapshotSession(private val identity: String) : NetworkSession {
        val received = CopyOnWriteArrayList<Cookie>()
        @Volatile var expired = false
        override val csrf: String = "csrf-$identity"
        override val accessKey: String? = null
        override fun cookieHeader(url: String): String = "SESSDATA=$identity"
        override fun onCookies(url: String, cookies: List<Cookie>) { received.addAll(cookies) }
        override fun onAuthenticationExpired() { expired = true }
    }
}
