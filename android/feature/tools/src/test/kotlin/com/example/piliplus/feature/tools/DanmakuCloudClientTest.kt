package com.example.piliplus.feature.tools

import com.example.piliplus.core.data.DanmakuRuleFilter
import com.example.piliplus.core.data.DanmakuRuleType
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DanmakuCloudClientTest {
    private lateinit var server: MockWebServer
    private val cookies = "SESSDATA=session; bili_jct=csrf-value"
    @Before fun startServer() { server = MockWebServer(); server.start() }
    @After fun closeServer() = server.close()
    private fun reply(body: String = """{"code":0,"data":{}}""") = MockResponse.Builder().body(body).build()
    private fun video(cookie: String? = cookies) = DanmakuCloudClient({ cookie }, server.url("/").toString())
    private fun form(body: String): Map<String, String> = body.split('&').associate { pair ->
        val parts = pair.split('=', limit = 2)
        URLDecoder.decode(parts[0], "UTF-8") to URLDecoder.decode(parts.getOrElse(1) { "" }, "UTF-8")
    }

    @Test fun videoRulesKeepTypeHashAndStableServerIds() = runBlocking {
        server.enqueue(reply("""{"code":0,"data":{"rule":[
            {"id":7,"type":0,"filter":"ABC"},{"id":8,"type":1,"filter":"/^spam$/"},
            {"id":9,"type":2,"filter":"cbf43926"},{"id":10,"type":99,"filter":"future"}
        ]}}"""))
        val rules = video().rules().rules
        assertEquals(listOf(DanmakuRuleType.WORD, DanmakuRuleType.REGEX, DanmakuRuleType.USER), rules.map { it.type })
        assertEquals(listOf("cloud:7", "cloud:8", "cloud:9"), rules.map { it.id })
        assertTrue(rules.all { it.cloud })
        assertEquals("cbf43926", rules.last().value)
        val filter = DanmakuRuleFilter(rules)
        assertTrue(filter.blocks("SPAM"))
        assertTrue(filter.blocks("xABCx"))
        assertTrue(filter.blocks("text", "cbf43926"))
        assertFalse(filter.blocks("abc", "other"))
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("GET /x/dm/filter/user HTTP/1.1", request.requestLine)
        assertEquals(cookies, request.headers["Cookie"])
    }

    @Test fun videoUidUsesTheIndependentCrc32GoldenWhileWordsKeepTheirText() = runBlocking {
        server.enqueue(reply("""{"code":0,"data":{"id":8,"type":2,"filter":"cbf43926"}}"""))
        server.enqueue(reply("""{"code":0,"data":{"id":9,"type":0,"filter":"初音+test & value"}}"""))
        server.enqueue(reply())
        val client = video()
        val added = client.add(DanmakuRuleType.USER, "123456789")
        assertEquals("cloud:8", added.id)
        assertEquals("cbf43926", added.value)
        val user = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST /x/dm/filter/user/add HTTP/1.1", user.requestLine)
        assertEquals(mapOf("type" to "2", "filter" to "cbf43926", "csrf" to "csrf-value"), form(user.body!!.utf8()))
        assertEquals("cloud:9", client.add(DanmakuRuleType.WORD, "初音+test & value").id)
        val word = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("初音+test & value", form(word.body!!.utf8())["filter"])
        client.remove("cloud:7")
        val remove = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST /x/dm/filter/user/del HTTP/1.1", remove.requestLine)
        assertEquals(mapOf("ids" to "7", "csrf" to "csrf-value"), form(remove.body!!.utf8()))
    }

    @Test fun invalidRulesAndMissingSessionOrCsrfNeverSendMutations() = runBlocking {
        assertTrue(runCatching { video().add(DanmakuRuleType.REGEX, "[") }.isFailure)
        assertTrue(runCatching { video().add(DanmakuRuleType.WORD, " ") }.isFailure)
        for (uid in listOf("", "12x", "+123", "用户")) assertTrue(runCatching { video().add(DanmakuRuleType.USER, uid) }.isFailure)
        for (id in listOf("cloud:0", "cloud:-1", "cloud:bad")) assertTrue(runCatching { video().remove(id) }.isFailure)
        assertTrue(runCatching { video(null).rules() }.isFailure)
        assertTrue(runCatching { video("SESSDATA=session").add(DanmakuRuleType.WORD, "word") }.isFailure)
        assertEquals(0, server.requestCount)
    }

    @Test fun malformedStatusAndBusinessErrorsAreReported() = runBlocking {
        server.enqueue(reply("""{"code":"0","data":{"rule":[]},"message":"invalid status"}"""))
        assertEquals("invalid status", runCatching { video().rules() }.exceptionOrNull()!!.message)
        server.enqueue(reply("""{"code":-101,"message":"请登录"}"""))
        assertEquals("请登录", runCatching { video().rules() }.exceptionOrNull()!!.message)
    }

    @Test fun liveRulesUseSignedRoomQueriesAndRawUidsInsteadOfVideoHashes() = runBlocking {
        server.enqueue(reply("""{"code":0,"data":{"shield_info":{"keyword_list":["ABC"],"shield_user_list":[{"uid":832703053858603029,"uname":"用户"}]}}}"""))
        var signingInput = emptyMap<String, String>()
        val client = LiveDanmakuCloudClient("42", { cookies }, { query -> signingInput = query; query + ("w_rid" to "signed") }, server.url("/").toString())
        val rules = client.rules()
        assertEquals(mapOf("room_id" to "42", "from" to "0", "not_mock_enter_effect" to "1", "web_location" to "444.8"), signingInput)
        assertEquals(listOf("live:word:ABC", "live:user:832703053858603029"), rules.map { it.id })
        assertEquals("832703053858603029", rules.last().value)
        assertEquals("用户", rules.last().displayName)
        val request = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertTrue(request.requestLine.startsWith("GET /xlive/web-room/v1/index/getInfoByUser?room_id=42&"))
        assertTrue(request.requestLine.contains("w_rid=signed"))
        assertEquals(cookies, request.headers["Cookie"])
        assertEquals("https://live.bilibili.com", request.headers["Referer"])
    }

    @Test fun liveKeywordAndUserMutationsKeepTheirEndpointsAndBothCsrfFields() = runBlocking {
        repeat(4) { server.enqueue(reply()) }
        val client = LiveDanmakuCloudClient("42", { cookies }, null, server.url("/").toString())
        client.add(DanmakuRuleType.WORD, "ABC+word")
        client.remove("live:word:ABC+word")
        client.add(DanmakuRuleType.USER, "123456789")
        client.remove("live:user:123456789")
        val addWord = server.takeRequest(5, TimeUnit.SECONDS)!!
        val removeWord = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("POST /xlive/web-ucenter/v1/banned/AddShieldKeyword HTTP/1.1", addWord.requestLine)
        assertEquals("POST /xlive/web-ucenter/v1/banned/DelShieldKeyword HTTP/1.1", removeWord.requestLine)
        assertEquals(mapOf("keyword" to "ABC+word", "csrf" to "csrf-value", "csrf_token" to "csrf-value"), form(addWord.body!!.utf8()))
        for (type in listOf("1", "0")) {
            val request = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("POST /liveact/shield_user HTTP/1.1", request.requestLine)
            assertEquals(mapOf("uid" to "123456789", "roomid" to "42", "type" to type, "csrf" to "csrf-value", "csrf_token" to "csrf-value"), form(request.body!!.utf8()))
        }
    }

    @Test fun liveValidationRejectsBadRoomIdsUnsupportedRegexAndEmptyStoredRuleIds() = runBlocking {
        val client = LiveDanmakuCloudClient("42", { cookies }, null, server.url("/").toString())
        assertTrue(runCatching { client.rules() }.isFailure)
        assertTrue(runCatching { client.add(DanmakuRuleType.REGEX, "word") }.isFailure)
        for (id in listOf("live:word:", "live:user:0", "live:user:bad", "other")) assertTrue(runCatching { client.remove(id) }.isFailure)
        val badRoom = LiveDanmakuCloudClient("0", { cookies }, { it }, server.url("/").toString())
        assertTrue(runCatching { badRoom.rules() }.isFailure)
        assertTrue(runCatching { badRoom.add(DanmakuRuleType.USER, "123") }.isFailure)
        assertTrue(runCatching { badRoom.remove("live:user:123") }.isFailure)
        assertEquals(0, server.requestCount)
    }
}
