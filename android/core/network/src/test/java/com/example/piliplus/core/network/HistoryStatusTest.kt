package com.example.piliplus.core.network

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Cookie
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class HistoryStatusTest {
    private val server = MockWebServer()
    private lateinit var repository: BiliRepository

    @Before fun startServer() {
        server.start()
        val session = object : NetworkSession {
            override val csrf = "test-csrf"
            override val accessKey: String? = null
            override fun cookieHeader(url: String) = "SESSDATA=test-session"
            override fun onCookies(url: String, cookies: List<Cookie>) = Unit
        }
        repository = BiliRepository(BiliApiClient(session = session, baseUrl = server.url("/").toString()))
    }

    @After fun closeServer() = server.close()

    private fun enqueue(body: String) {
        server.enqueue(MockResponse.Builder().addHeader("Content-Type", "application/json").body(body).build())
    }

    private fun assertRequest(method: String, path: String, vararg fields: String) {
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals(method, request.method)
        assertEquals(server.url(path), request.url)
        assertEquals("SESSDATA=test-session", request.headers["Cookie"])
        if (method == "POST") {
            assertEquals("application/x-www-form-urlencoded", request.headers["Content-Type"])
            assertEquals(fields.sorted(), request.body!!.utf8().split('&').sorted())
        }
    }

    @Test fun historyStatusReadsBothBooleanValues() = runBlocking {
        for (paused in listOf(true, false)) {
            enqueue("""{"code":0,"data":$paused}""")
            assertEquals(paused, repository.historyStatus())
            assertRequest("GET", "/x/v2/history/shadow?jsonp=jsonp")
        }
    }

    @Test fun historyStatusRejectsApiErrorsAndMissingOrQuotedBooleans() = runBlocking {
        for ((body, code) in listOf(
            """{"code":-400,"message":"bad request","data":true}""" to -400,
            """{"code":0}""" to -32700,
            """{"code":0,"data":"true"}""" to -32700,
            """{"code":0,"data":"false"}""" to -32700,
        )) {
            enqueue(body)
            val error = runCatching { repository.historyStatus() }.exceptionOrNull()
            assertEquals(body, code, (error as? ApiException)?.code)
            assertRequest("GET", "/x/v2/history/shadow?jsonp=jsonp")
        }
    }

    @Test fun pauseHistoryPostsOnlySwitchJsonpAndOneCsrf() = runBlocking {
        for (paused in listOf(true, false)) {
            enqueue("""{"code":0}""")
            repository.pauseHistory(paused)
            assertRequest("POST", "/x/v2/history/shadow/set", "switch=$paused", "jsonp=jsonp", "csrf=test-csrf")
        }
    }

    @Test fun anonymousPlaybackDoesNotPostEvenOnCompletion() = runBlocking {
        enqueue("""{"code":0}""")
        val guest = BiliRepository(BiliApiClient(baseUrl = server.url("/").toString()))
        assertEquals(false, guest.canReportPlayback())
        assertEquals(null, guest.heartbeat("BV17x411w7KC", 42, -1))
        assertEquals(0, server.requestCount)
    }

    @Test fun episodesKeepTheirIdentifiersAndOmitAnAbsentSubtype() = runBlocking {
        enqueue("""{"code":0}""")
        repository.heartbeat("BV17x411w7KC", 42, -1, epId = 77, seasonId = 99)
        assertRequest("POST", "/x/click-interface/web/heartbeat",
            "bvid=BV17x411w7KC", "cid=42", "epid=77", "sid=99", "type=4", "played_time=-1", "csrf=test-csrf")
        enqueue("""{"code":0}""")
        repository.heartbeat("BV17x411w7KC", 84, 2, epId = 78, seasonId = 100, pugvAid = 170001)
        assertRequest("POST", "/x/click-interface/web/heartbeat",
            "aid=170001", "cid=84", "epid=78", "sid=100", "type=10", "played_time=2", "csrf=test-csrf")
    }

    @Test fun ugcHeartbeatPostsOnlyPlaybackFieldsAndOneCsrf() = runBlocking {
        assertEquals(true, repository.canReportPlayback())
        enqueue("""{"code":0}""")
        repository.heartbeat("BV17x411w7KC", 42, 15)
        assertRequest("POST", "/x/click-interface/web/heartbeat",
            "bvid=BV17x411w7KC", "cid=42", "type=3", "played_time=15", "csrf=test-csrf")
    }
}
