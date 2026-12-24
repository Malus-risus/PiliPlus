package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.util.ArrayDeque
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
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
class SpaceSettingTest {
    @Before fun mainDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @After fun cleanUp() { Dispatchers.resetMain() }

    private class Fixture(vararg bodies: String) {
        private val responses = ArrayDeque(bodies.toList())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        private val session = object : NetworkSession by AnonymousSession {
            override val mid: Long = 42L
            override val csrf: String = "test-csrf"
            override fun bind(url: String): NetworkSession = this
            override fun csrfFor(url: String): String = csrf
            override fun cookieHeader(url: String): String = "DedeUserID=42; SESSDATA=test-cookie"
        }
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = synchronized(responses) { responses.removeFirst() }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toByteArray(Charsets.UTF_8).toResponseBody("application/json".toMediaType())).build()
        }.build()
        val repository = BiliRepository(BiliApiClient(session = session, client = client, clock = { 1702204169L }))
    }

    private val responseJson = """{
        "code": 0,
        "data": {
            "privacy": {
                "fav_video": 1, "bangumi": 0, "comic": 1, "coins_video": 0, "likes_video": 1,
                "played_game": 0, "dress_up": 1, "disable_following": 1, "disable_show_fans": 0,
                "close_space_medal": 0, "only_show_wearing": 1, "disable_show_school": 0,
                "live_playback": 1, "charge_video": 0, "lesson_video": 1
            }
        }
    }"""

    private fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    private fun form(request: Request): Map<String, String> = (request.body as? FormBody)?.let { body ->
        (0 until body.size).associate { body.name(it) to body.value(it) }
    }.orEmpty()

    private fun waitUntil(timeoutMillis: Long = 2_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        while (!condition()) {
            if (System.nanoTime() >= deadline) throw AssertionError("wait timed out")
            Thread.sleep(5)
        }
    }

    @Test fun parsesAllThreeGroupsAndMapsReverseValues() {
        val privacy = parseSpaceSettingPrivacy(json(responseJson).getValue("data").jsonObject)
            ?: throw AssertionError("privacy missing")
        assertEquals(listOf("fav_video", "bangumi", "comic"), privacy.list1.take(3).map { it.key })
        assertEquals(listOf(9, 3, 3), listOf(privacy.list1.size, privacy.list2.size, privacy.list3.size))
        assertEquals("公开我的收藏", privacy.list1.first().name)
        assertEquals("投稿视频列表中展现课堂视频", privacy.list3.last().name)
        assertTrue(privacy.list1.first().boolVal)
        assertTrue(!privacy.list1[1].boolVal)
        assertTrue(!privacy.list1.first { it.key == "disable_following" }.boolVal)
        assertTrue(privacy.list1.first { it.key == "disable_show_fans" }.boolVal)
        assertTrue(privacy.list2.first { it.key == "close_space_medal" }.boolVal)
        assertTrue(!privacy.list2.first { it.key == "only_show_wearing" }.boolVal)
        assertTrue(privacy.list2.first { it.key == "disable_show_school" }.boolVal)
    }

    @Test fun missingPrivacyAndMalformedValueAreHandledLikeFlutter() {
        assertNull(parseSpaceSettingPrivacy(json("""{"privacy":null}""")))
        assertNull(parseSpaceSettingPrivacy(json("{}")))
        assertTrue(runCatching {
            parseSpaceSettingPrivacy(json("""{"privacy":{"fav_video":"1"}}"""))
        }.exceptionOrNull() is ApiException)
    }

    @Test fun diffContainsOnlyChangedKeysAndPayloadContainsAllFifteenKeys() {
        val before = parseSpaceSettingPrivacy(json(responseJson).getValue("data").jsonObject)!!
        val after = before
            .withChecked("fav_video", false)
            .withChecked("disable_following", true)
            .withChecked("close_space_medal", false)
        assertEquals(
            mapOf("fav_video" to 0, "disable_following" to 0, "close_space_medal" to 1),
            spaceSettingDiff(before, after),
        )
        assertTrue(spaceSettingDiff(before, before).isEmpty())
        val payload = spaceSettingPayload(after)
        assertEquals(15, payload.size)
        assertEquals(0, payload["fav_video"])
        assertEquals(0, payload["disable_following"])
        assertEquals(1, payload["close_space_medal"])
        assertEquals(1, payload["lesson_video"])
    }

    @Test fun leavingSubmitsCurrentValuesAndCsrfToBatchModifyEndpoint() = runBlocking {
        val fixture = Fixture(responseJson, """{"code":0,"data":{}}""")
        val model = SpaceSettingViewModel(fixture.repository)
        waitUntil { !model.state.value.loading }
        assertEquals("/x/space/setting/app", fixture.requests.single().url.encodedPath)
        assertEquals("42", fixture.requests.single().url.queryParameter("mid"))
        model.setChecked("fav_video", false)
        model.setChecked("disable_following", true)
        val notices = mutableListOf<String>()
        model.commitOnLeave { notices += it }
        waitUntil { fixture.requests.size == 2 }
        val sent = fixture.requests.last()
        assertEquals(BiliEndpoints.spaceSettingMod, sent.url.encodedPath)
        assertEquals("test-csrf", sent.url.queryParameter("csrf"))
        val body = form(sent)
        assertEquals("0", body["fav_video"])
        assertEquals("0", body["disable_following"])
        assertEquals("0", body["close_space_medal"])
        assertEquals("1", body["lesson_video"])
        assertTrue(notices.isEmpty())
    }

    @Test fun unchangedStateDoesNotPostOnLeave() {
        val fixture = Fixture(responseJson)
        val model = SpaceSettingViewModel(fixture.repository)
        waitUntil { !model.state.value.loading }
        model.commitOnLeave {}
        Thread.sleep(100)
        assertEquals(1, fixture.requests.size)
    }

    @Test fun failedLoadShowsErrorAndRetryRecovers() {
        val fixture = Fixture("""{"code":-400,"message":"请求失败"}""", responseJson)
        val model = SpaceSettingViewModel(fixture.repository)
        waitUntil { !model.state.value.loading }
        assertEquals("请求失败", model.state.value.error)
        assertNull(model.state.value.privacy)
        model.load()
        waitUntil { model.state.value.privacy != null }
        assertNull(model.state.value.error)
        assertEquals(2, fixture.requests.size)
    }

    @Test fun failedSaveReportsServerMessage() {
        val fixture = Fixture(responseJson, """{"code":-400,"message":"保存失败"}""")
        val model = SpaceSettingViewModel(fixture.repository)
        waitUntil { !model.state.value.loading }
        model.setChecked("fav_video", false)
        val notices = Collections.synchronizedList(mutableListOf<String>())
        model.commitOnLeave { notices += it }
        waitUntil { notices.isNotEmpty() }
        assertEquals(listOf("保存失败"), notices)
    }
}
