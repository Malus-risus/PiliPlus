package com.example.piliplus.core.network

import java.net.InetAddress
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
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
import okio.Buffer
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

    @Test fun liveHistoryUsesRoomRefererAndDesktopBrowserHeaders() = runBlocking {
        server.enqueue(response("""{"code":0,"data":{"room":[]}}"""))
        val requests = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            chain.proceed(request.newBuilder().url(server.url("/")).build())
        }.build()
        BiliRepository(BiliApiClient(client = client)).liveDanmakuHistory(42)
        val request = requests.single()
        assertEquals("https://api.live.bilibili.com/xlive/web-room/v1/dM/gethistory?roomid=42", request.url.toString())
        assertEquals("https://live.bilibili.com/42", request.header("Referer"))
        assertEquals("Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 " +
            "(KHTML, like Gecko) Version/15.2 Safari/605.1.15", request.header("User-Agent"))
    }

    @Test fun dynamicVisibilityCheckDoesNotSendAccountCookiesOrCsrf() = runBlocking {
        val repository = BiliRepository(api(SnapshotSession("author")))
        repeat(2) { server.enqueue(response("""{"code":0,"data":{"item":{"id_str":"789"}}}""")) }
        repository.dynamicDetail("789")
        assertTrue(repository.isDynamicPublic("789"))
        val own = server.takeRequest(5, TimeUnit.SECONDS)!!
        val anonymous = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("SESSDATA=author", own.headers["Cookie"])
        assertEquals("csrf-author", own.url.queryParameter("csrf"))
        assertEquals("789", anonymous.url.queryParameter("id"))
        assertNull(anonymous.headers["Cookie"])
        assertNull(anonymous.url.queryParameter("csrf"))
    }

    @Test fun dynamicVisibilityDistinguishesMissingPostsFromNetworkFailures() = runBlocking {
        val repository = BiliRepository(api(SnapshotSession("author")))
        server.enqueue(response("""{"code":-404,"message":"动态不存在"}"""))
        server.enqueue(response("""{"code":-404,"message":"服务不可用"}""", code = 503))
        assertFalse(repository.isDynamicPublic("789"))
        assertTrue(runCatching { repository.isDynamicPublic("789") }.exceptionOrNull() is ApiException)
    }

    @Test fun favoriteRequestsKeepEpisodeIdentityAndUnfavoriteAllUsesRid() = runBlocking {
        val repository = BiliRepository(api(SnapshotSession("owner")))
        repeat(3) { server.enqueue(response("""{"code":0,"data":{}}""")) }
        repository.favoriteFolderChoices(42, 77, 24)
        repository.favorite(77, listOf(3), listOf(8), 24)
        repository.unfavoriteAll(77, 24)
        val choices = server.takeRequest(5, TimeUnit.SECONDS)!!.url
        assertEquals(BiliEndpoints.favFolder, choices.encodedPath)
        assertEquals("42", choices.queryParameter("up_mid"))
        assertEquals("77", choices.queryParameter("rid"))
        assertEquals("24", choices.queryParameter("type"))
        val edit = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/x/v3/fav/resource/batch-deal", edit.url.encodedPath)
        assertTrue(edit.body!!.utf8().split('&').containsAll(listOf("resources=77%3A24", "add_media_ids=3", "del_media_ids=8")))
        val remove = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/x/v3/fav/resource/unfav-all", remove.url.encodedPath)
        assertTrue(remove.body!!.utf8().split('&').containsAll(listOf("rid=77", "type=24", "csrf=csrf-owner")))
    }

    @Test fun rootVisibilityUsesAnonymousLatestThenBoundAndAnonymousThreadReads() = runBlocking {
        val repository = BiliRepository(api(SnapshotSession("author")))
        server.enqueue(response("""{"code":0,"data":{"replies":[]}}"""))
        server.enqueue(response("""{"code":0,"data":{}}"""))
        server.enqueue(response("""{"code":12022,"message":"gone"}"""))
        assertEquals(ReplyVisibility.AuthorOnly, repository.checkReply(123, 1, 567, 0))
        val latest = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/x/v2/reply/main", latest.url.encodedPath)
        assertEquals("2", latest.url.queryParameter("mode"))
        assertNull(latest.headers["Cookie"])
        val own = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("567", own.url.queryParameter("root"))
        assertEquals("SESSDATA=author", own.headers["Cookie"])
        assertEquals("csrf-author", own.url.queryParameter("csrf"))
        val guest = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertNull(guest.headers["Cookie"])
        assertNull(guest.url.queryParameter("csrf"))
    }

    @Test fun nestedVisibilityPaginatesPublicRepliesBeforeUsingAnAccount() = runBlocking {
        val repository = BiliRepository(api(SnapshotSession("author")))
        server.enqueue(response("""{"code":0,"data":{"replies":[{"rpid":111}]}}"""))
        server.enqueue(response("""{"code":0,"data":{"replies":[{"rpid":"567"}]}}"""))
        assertEquals(ReplyVisibility.Public, repository.checkReply(123, 17, 567, 456))
        for (page in 1..2) {
            val request = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("456", request.url.queryParameter("root"))
            assertEquals(page.toString(), request.url.queryParameter("pn"))
            assertNull(request.headers["Cookie"])
        }
    }

    @Test fun replyReportValidatesRequiredDetailsAndPreservesOptInBlacklist() = runBlocking {
        val repository = BiliRepository(api(SnapshotSession("author")))
        for (reason in listOf(0, 22, 21)) {
            assertTrue(runCatching { repository.reportReply(123, 456, reason, null, false) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertEquals(0, server.requestCount)
        for (block in listOf(false, true)) {
            server.enqueue(response("""{"code":0,"data":{}}"""))
            repository.reportReply(123, 456, if (block) 22 else 1, if (block) "detail" else null, block)
            val request = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("/x/v2/reply/report", request.url.encodedPath)
            val fields = request.body!!.utf8().split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
            assertEquals(buildMap {
                put("csrf", "csrf-author")
                put("type", "1")
                put("oid", "123")
                put("rpid", "456")
                put("add_blacklist", block.toString())
                put("reason", if (block) "22" else "1")
                put("gaia_source", "main_h5")
                put("platform", "android")
                put("scene", "main")
                if (block) put("content", "detail")
            }, fields)
        }
    }

    @Test fun replyFormsOmitUnsetThreadIdsAndKeepDistinctRootAndParent() = runBlocking {
        val repository = BiliRepository(api())
        suspend fun submit(root: Long, parent: Long): Map<String, String> {
            server.enqueue(response("""{"code":0,"data":{}}"""))
            repository.addReply(123, "hello", 12, root, parent)
            val request = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("/x/v2/reply/add", request.url.encodedPath)
            return request.body!!.utf8().split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        }
        val fields = mapOf("oid" to "123", "type" to "12", "message" to "hello")
        assertEquals(fields, submit(0, 0))
        assertEquals(fields + ("root" to "41"), submit(41, 0))
        assertEquals(fields + mapOf("root" to "41", "parent" to "52"), submit(41, 52))
    }

    @Test fun replyUploadAndPostUseTheSameAccountEvenAfterSwitching() = runBlocking {
        var active = SnapshotSession("first")
        val session = object : NetworkSession by AnonymousSession {
            override fun bind(url: String) = active
        }
        val saved = mutableListOf<String>()
        val repository = BiliRepository(api(session), bindReplyHistory = {
            val owner = active.csrf
            ReplyHistoryWrite(added = { saved += "$owner:${it.string("rpid")}" })
        })
        server.enqueue(response("""{"code":0,"data":{"reply":{"rpid":"42"}}}"""))
        repository.addReply(123, "正文", upload = { client ->
            active = SnapshotSession("second")
            assertEquals("csrf-first", client.session.csrf)
            kotlinx.serialization.json.JsonArray(emptyList())
        })
        assertEquals(listOf("csrf-first:42"), saved)
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("SESSDATA=first", request.headers["Cookie"])
        assertTrue("csrf=csrf-first" in request.body!!.utf8().split('&'))
    }

    @Test fun onlySuccessfulPostsWithAReplyUpdateHistoryAndLocalFailureCannotResubmit() = runBlocking {
        val added = mutableListOf<String>()
        val repository = BiliRepository(api(), bindReplyHistory = { ReplyHistoryWrite(added = {
            added += it.string("rpid")
            throw IOException()
        }) })
        server.enqueue(response("""{"code":-400,"data":{"reply":{"rpid":"1"}}}"""))
        assertTrue(runCatching { repository.addReply(123, "first") }.exceptionOrNull() is ApiException)
        server.enqueue(response("""{"code":0,"data":{}}"""))
        repository.addReply(123, "second")
        assertTrue(added.isEmpty())
        server.enqueue(response("""{"code":0,"data":{"reply":{"rpid":"42"}}}"""))
        assertEquals("42", repository.addReply(123, "third").obj("reply").string("rpid"))
        assertEquals(listOf("42"), added)
        assertEquals(3, server.requestCount)
    }

    @Test fun onlyConfirmedReplyDeletionRemovesTheLocalRecord() = runBlocking {
        val deleted = mutableListOf<Long>()
        val repository = BiliRepository(api(), bindReplyHistory = { ReplyHistoryWrite(deleted = { deleted += it }) })
        val id = 9007199254740993L
        server.enqueue(response("""{"code":-400,"message":"rejected"}"""))
        val failure = runCatching { repository.deleteReply(123, id, 12) }.exceptionOrNull()
        assertTrue(failure is ApiException)
        assertTrue(deleted.isEmpty())
        server.enqueue(response("""{"code":0,"data":null}"""))
        repository.deleteReply(123, id, 12)
        assertEquals(listOf(id), deleted)
    }

    @Test fun localDeleteFailureDoesNotTurnConfirmedDeletionIntoARetry() = runBlocking {
        server.enqueue(response("""{"code":0,"data":{"done":true}}"""))
        val repository = BiliRepository(api(), bindReplyHistory = { ReplyHistoryWrite(deleted = { throw IOException() }) })
        assertTrue(repository.deleteReply(123, 55).boolean("done"))
        assertEquals(1, server.requestCount)
    }

    @Test fun localDeleteCancellationStillPropagates() = runBlocking {
        server.enqueue(response("""{"code":0}"""))
        val cancelled = kotlinx.coroutines.CancellationException("cancelled")
        val repository = BiliRepository(api(), bindReplyHistory = { ReplyHistoryWrite(deleted = { throw cancelled }) })
        assertTrue(runCatching { repository.deleteReply(123, 55) }.exceptionOrNull() === cancelled)
    }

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

    @Test fun appCallsSkipAccountCookiesInBothDirectionsWithoutChangingWebCalls() {
        val session = SnapshotSession("cookie-only")
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().url(server.url("/")).build())
        }.build()
        val client = BiliApiClient(session, transport).httpClient
        fun send(url: String, authorization: String?) {
            server.enqueue(MockResponse.Builder().addHeader("Set-Cookie", "test=fresh; Path=/").build())
            val request = Request.Builder().url(url).apply {
                if (authorization != null) header("authorization", authorization)
            }.build()
            client.newCall(request).execute().use { assertTrue(it.isSuccessful) }
            val headers = server.takeRequest(5, TimeUnit.SECONDS)!!.headers
            assertEquals(authorization, headers["authorization"])
            if (url.startsWith(BiliHttp.appBaseUrl)) {
                assertNull(headers["Cookie"])
                assertTrue(session.received.isEmpty())
            } else {
                assertEquals("SESSDATA=cookie-only", headers["Cookie"])
                assertEquals("fresh", session.received.single().value)
            }
        }
        send(BiliEndpoints.recommendListApp, null)
        send("${BiliHttp.appBaseUrl}/bilibili.im.interface.v1.ImInterface/GetTotalUnread", "identify_v1 fixture")
        send("${BiliHttp.apiBaseUrl}/x/web-interface/nav", null)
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

    @Test fun systemNoticeAcknowledgementKeepsTheOriginalAccountAndDoesNotBlockTheList() = runBlocking {
        val first = SnapshotSession("first")
        val second = SnapshotSession("second")
        val session = object : NetworkSession by AnonymousSession {
            @Volatile var active: NetworkSession = first
            override fun bind(url: String) = active
        }
        val releaseList = CountDownLatch(1)
        val releaseAcknowledgement = CountDownLatch(1)
        val listStarted = CompletableDeferred<Unit>()
        val acknowledgementStarted = CompletableDeferred<Unit>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val gate = if (request.url.encodedPath.endsWith("/query_notify_list")) {
                listStarted.complete(Unit)
                releaseList
            } else {
                acknowledgementStarted.complete(Unit)
                releaseAcknowledgement
            }
            check(gate.await(10, TimeUnit.SECONDS))
            chain.proceed(request.newBuilder().url(server.url("/").newBuilder()
                .encodedPath(request.url.encodedPath).encodedQuery(request.url.encodedQuery).build()).build())
        }.build()
        val repository = BiliRepository(BiliApiClient(session = session, client = client),
            operationScope = CoroutineScope(coroutineContext + Dispatchers.IO))
        server.enqueue(response("""{"code":0,"data":[{"id":1,"cursor":500},{"id":2,"cursor":400}]}"""))
        server.enqueue(response("""{"code":0}"""))
        val load = async { repository.systemMessages { it } }
        try {
            withTimeout(5_000) { listStarted.await() }
            session.active = second
            releaseList.countDown()
            withTimeout(5_000) { acknowledgementStarted.await() }
            assertEquals(2, withTimeout(5_000) { load.await() }.array("items").size)
            val list = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("/x/sys-msg/query_notify_list", list.url.encodedPath)
            assertEquals("SESSDATA=first", list.headers["Cookie"])
        } finally {
            releaseList.countDown()
            releaseAcknowledgement.countDown()
        }
        val ack = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/x/sys-msg/update_cursor", ack.url.encodedPath)
        assertEquals("500", ack.url.queryParameter("cursor"))
        assertEquals("csrf-first", ack.url.queryParameter("csrf"))
        assertEquals("SESSDATA=first", ack.headers["Cookie"])
    }

    @Test fun explicitCookiesAndAccountHeadersAreNotForwardedToAnotherHostOnRedirect() = runBlocking {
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
            val headers = mapOf("Cookie" to "explicit=origin", "buvid" to "device",
                "x-bili-mid" to "100", "x-bili-aurora-eid" to "account")
            api(session).get(origin.toString(), headers = headers)
            val initial = server.takeRequest(5, TimeUnit.SECONDS)!!.headers
            val redirected = destination.takeRequest(5, TimeUnit.SECONDS)!!.headers
            headers.forEach { (name, value) ->
                assertEquals(value, initial[name])
                assertNull(redirected[name])
            }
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

    @Test fun defaultTimeoutsMatchFlutterAndInjectedTransportOptionsAreRetained() {
        val defaults = BiliApiClient().httpClient
        assertEquals(10_000, defaults.connectTimeoutMillis)
        assertEquals(10_000, defaults.readTimeoutMillis)
        assertEquals(0, defaults.callTimeoutMillis)
        val supplied = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS).callTimeout(5, TimeUnit.SECONDS).followRedirects(false).build()
        val client = BiliApiClient(client = supplied).httpClient
        assertEquals(3_000, client.connectTimeoutMillis)
        assertEquals(4_000, client.readTimeoutMillis)
        assertEquals(5_000, client.callTimeoutMillis)
        assertFalse(client.followRedirects)
    }

    @Test fun brotliResponsesAreDecodedBeforeEnvelopeValidation() = runBlocking {
        // Independent Node zlib Brotli fixture for {"code":0,"data":{"decoded":"brotli"}}.
        val bytes = "8b12807b22636f6465223a302c2264617461223a7b226465636f646564223a2262726f746c69227d7d03"
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        server.enqueue(MockResponse.Builder().addHeader("Content-Encoding", "br")
            .addHeader("Content-Type", "application/json").body(Buffer().write(bytes)).build())
        assertEquals("brotli", api().get("/brotli").string("decoded"))
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertTrue(request.headers["Accept-Encoding"].orEmpty().contains("br"))
        assertTrue(request.headers["Accept-Encoding"].orEmpty().contains("gzip"))
        assertNull(request.headers["Cookie"])
    }

    @Test fun statusCodesCannotBeCoercedFromStringsFractionsNullOrOverflow() = runBlocking {
        val session = SnapshotSession("current")
        val api = api(session)
        for (code in listOf("\"0\"", "\"-101\"", "0.0", "0e0", "null", "2147483648")) {
            server.enqueue(response("""{"code":$code,"data":{"shouldNotSucceed":true}}"""))
            val failure = runCatching { api.getEnvelope("/bad-code") }.exceptionOrNull() as ApiException
            assertEquals(code, -32700, failure.code)
            assertFalse(session.expired)
        }
        server.enqueue(response("""{"code":"-101","msg":"invalid status"}""", 401))
        val failure = runCatching { api.get("/unauthorized") }.exceptionOrNull() as ApiException
        assertEquals(401, failure.code)
        assertEquals("invalid status", failure.message)
        assertFalse(session.expired)
    }

    @Test fun rebindingAnExistingClientUsesTheNewAccountAndProcessesCookiesOnce() = runBlocking {
        val first = SnapshotSession("first")
        val second = SnapshotSession("second")
        val api = BiliApiClient(session = second, client = api(first).httpClient, baseUrl = server.url("/").toString())
        for (path in listOf("/rest", "/direct")) {
            server.enqueue(MockResponse.Builder().body("""{"code":0,"data":{}}""")
                .addHeader("Set-Cookie", "bili_jct=fresh; Path=/").build())
            if (path == "/rest") api.get(path)
            else api.httpClient.newCall(Request.Builder().url(server.url(path)).build()).execute().use { it.body.string() }
            assertEquals("SESSDATA=second", server.takeRequest(5, TimeUnit.SECONDS)!!.headers["Cookie"])
        }
        assertTrue(first.received.isEmpty())
        assertEquals(listOf("fresh", "fresh"), second.received.map { it.value })
    }

    @Test fun sameHostRedirectsRetainAnExplicitCookieAndBindResponseCookies() = runBlocking {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", server.url("/final"))
            .addHeader("Set-Cookie", "bili_jct=fresh; Path=/").build())
        server.enqueue(response("""{"code":0,"data":{}}"""))
        val session = SnapshotSession("bound")
        api(session).get("/redirect", headers = mapOf("Cookie" to "explicit=origin", "buvid" to "device"))
        repeat(2) {
            val headers = server.takeRequest(5, TimeUnit.SECONDS)!!.headers
            assertEquals("explicit=origin", headers["Cookie"])
            assertEquals("device", headers["buvid"])
        }
        assertEquals("fresh", session.received.single().value)
    }

    @Test fun callerHeadersOverrideRestDefaultsWithoutLosingTheBoundSession() = runBlocking {
        server.enqueue(response("""{"code":0,"data":{}}"""))
        api(SnapshotSession("bound")).get("/custom", headers = mapOf(
            "User-Agent" to "legacy-agent", "Origin" to "https://live.bilibili.com", "Referer" to "https://live.bilibili.com/42",
        ))
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("legacy-agent", request.headers["User-Agent"])
        assertEquals("https://live.bilibili.com", request.headers["Origin"])
        assertEquals("https://live.bilibili.com/42", request.headers["Referer"])
        assertEquals("SESSDATA=bound", request.headers["Cookie"])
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
