package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.io.File
import java.util.ArrayDeque
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CreateFavTest {
    @Before fun setUp() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @After fun tearDown() { Dispatchers.resetMain() }

    private fun waitUntil(timeoutMillis: Long = 3_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000
        while (!condition()) {
            if (System.nanoTime() >= deadline) throw AssertionError("wait timed out")
            Thread.sleep(5)
        }
    }

    private class Fixture(vararg bodies: String) {
        private val responses = ArrayDeque(bodies.toList())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        private val session = object : NetworkSession by AnonymousSession {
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

        fun form(request: Request): Map<String, String> {
            val body = request.body as FormBody
            return (0 until body.size).associate { body.name(it) to body.value(it) }
        }
    }

    @Test fun requestUsesExactAddEndpointAndEncodedCover() {
        val request = favoriteFolderRequest(null, "收藏", "简介", false, "https://i0.hdslb.com/a b.jpg")
        assertEquals(BiliEndpoints.addFolder, request.path)
        assertEquals(setOf("title", "intro", "privacy", "cover"), request.fields.keys)
        assertEquals(1, request.fields["privacy"])
        assertEquals("https://i0.hdslb.com/a%20b.jpg", request.fields["cover"])
    }

    @Test fun requestUsesEditEndpointAndPublicBitWithoutMediaIdOnAdd() {
        val request = favoriteFolderRequest(123L, "收藏", "", true, "")
        assertEquals(BiliEndpoints.editFolder, request.path)
        assertEquals(123L, request.fields["media_id"])
        assertEquals(0, request.fields["privacy"])
        assertEquals("", request.fields["cover"])
        assertFalse(favoriteFolderRequest(null, "收藏", "", true, "").fields.containsKey("media_id"))
    }

    @Test fun folderInfoParsesPrivacyBit() {
        val info = parseFavoriteFolderInfo(Json.parseToJsonElement(
            """{"id":7,"title":"旧名称","intro":"旧简介","attr":3,"cover":"https://i0.hdslb.com/old.jpg"}""",
        ).jsonObject)
        assertEquals("旧名称", info.title)
        assertEquals("旧简介", info.intro)
        assertEquals("https://i0.hdslb.com/old.jpg", info.cover)
        assertFalse(info.isPublic)
        assertTrue(isPublicFavoriteFolder(2))
    }

    @Test fun coverUploadUsesBaselineFieldsAndStoresLocation() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"location":"https://i0.hdslb.com/new.jpg"}}""")
        val crop = File.createTempFile("fav-cover-", ".jpg")
        try {
            crop.writeBytes(byteArrayOf(1, 2, 3))
            val cropUri = crop.toURI().toString()
            val model = CreateFavViewModel(fixture.repository, null) { uri ->
                check(uri == cropUri)
                CreateFavCover(crop.readBytes(), "image/jpeg", crop.name)
            }
            model.selectCover(cropUri, crop)
            waitUntil { !crop.exists() && !model.state.value.uploadingCover }
            val request = fixture.requests.single()
            assertEquals(BiliEndpoints.uploadImage, request.url.encodedPath)
            assertEquals("https://i0.hdslb.com/new.jpg", model.state.value.cover)
        } finally {
            crop.delete()
        }
    }

    @Test fun failedFolderInfoLoadCanRetry() = runBlocking {
        val fixture = Fixture(
            """{"code":-1,"message":"暂时不可用"}""",
            """{"code":0,"data":{"id":8,"title":"恢复","attr":0,"cover":""}}""",
        )
        val model = CreateFavViewModel(fixture.repository, 8L)
        waitUntil { !model.state.value.loading && model.state.value.loadError != null }
        assertEquals("暂时不可用", model.state.value.loadError)
        assertFalse(model.state.value.loading)
        model.retry()
        waitUntil { !model.state.value.loading && model.state.value.title == "恢复" }
        assertEquals("恢复", model.state.value.title)
        assertNull(model.state.value.loadError)
    }

    @Test fun createSendsBaselineFormAndDefaultsToPrivate() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"id":9,"title":"新建成功"}}""")
        val model = CreateFavViewModel(fixture.repository, null)
        assertFalse(model.state.value.isPublic)
        model.setTitle("我的收藏夹")
        model.setIntro("收藏说明")
        model.save()
        waitUntil { !model.state.value.saving && model.state.value.saved != null }
        val request = fixture.requests.single()
        assertEquals(BiliEndpoints.addFolder, request.url.encodedPath)
        val form = fixture.form(request)
        assertEquals("我的收藏夹", form["title"])
        assertEquals("收藏说明", form["intro"])
        assertEquals("1", form["privacy"])
        assertEquals("", form["cover"])
        assertFalse(form.containsKey("media_id"))
        assertEquals("创建成功", model.state.value.notice)
        assertNotNull(model.state.value.saved)
        model.consumeEvents()
        assertNull(model.state.value.notice)
        assertNull(model.state.value.saved)
    }

    @Test fun editBackfillsDefaultFolderAndSendsPublicBit() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"id":123,"title":"旧名称","intro":"旧简介","attr":1,"cover":"https://i0.hdslb.com/old.jpg"}}""",
            """{"code":0,"data":{"id":123,"title":"新名称"}}""",
        )
        val model = CreateFavViewModel(fixture.repository, 123L)
        waitUntil { !model.state.value.loading && model.state.value.title == "旧名称" }
        assertEquals("旧名称", model.state.value.title)
        assertEquals("旧简介", model.state.value.intro)
        assertEquals("https://i0.hdslb.com/old.jpg", model.state.value.cover)
        assertFalse(model.state.value.isPublic)
        assertFalse(model.state.value.loading)
        assertEquals(BiliEndpoints.favFolderInfo, fixture.requests[0].url.encodedPath)
        assertEquals("123", fixture.requests[0].url.queryParameter("media_id"))
        model.setTitle("新名称")
        model.setIntro("新简介")
        model.setPublic(true)
        model.save()
        waitUntil { !model.state.value.saving && fixture.requests.size >= 2 }
        val request = fixture.requests[1]
        assertEquals(BiliEndpoints.editFolder, request.url.encodedPath)
        val form = fixture.form(request)
        assertEquals("123", form["media_id"])
        assertEquals("新名称", form["title"])
        assertEquals("新简介", form["intro"])
        assertEquals("0", form["privacy"])
        assertEquals("https://i0.hdslb.com/old.jpg", form["cover"])
        assertEquals("编辑成功", model.state.value.notice)
    }

    @Test fun editKeepsPrivateBitWhenVisibilityIsNotChanged() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"id":7,"title":"私密收藏夹","attr":1,"cover":""}}""",
            """{"code":0,"data":{"id":7}}""",
        )
        val model = CreateFavViewModel(fixture.repository, 7L)
        waitUntil { !model.state.value.loading && fixture.requests.isNotEmpty() }
        assertFalse(model.state.value.isPublic)
        model.save()
        waitUntil { !model.state.value.saving && fixture.requests.size >= 2 }
        val form = fixture.form(fixture.requests[1])
        assertEquals("1", form["privacy"])
        assertEquals("", form["cover"])
    }

    @Test fun emptyTitleIsRejectedWithoutARequest() = runBlocking {
        val fixture = Fixture()
        val model = CreateFavViewModel(fixture.repository, null)
        model.save()
        waitUntil { model.state.value.notice != null }
        assertEquals("名称不能为空", model.state.value.notice)
        assertTrue(fixture.requests.isEmpty())
        assertFalse(model.state.value.saving)
    }

    @Test fun titleAndIntroAreLimitedToBaselineLengths() = runBlocking {
        val fixture = Fixture()
        val model = CreateFavViewModel(fixture.repository, null)
        model.setTitle("名".repeat(21))
        model.setIntro("介".repeat(201))
        assertEquals(20, model.state.value.title.length)
        assertEquals(200, model.state.value.intro.length)
        val emoji = "👩🏽‍💻"
        val title = "名".repeat(19) + emoji
        val intro = "介".repeat(199) + "é"
        model.setTitle(title + "尾")
        model.setIntro(intro + "尾")
        assertEquals(title, model.state.value.title)
        assertEquals(intro, model.state.value.intro)
        val mixed = "🇨🇳" + emoji + "名".repeat(18)
        model.setTitle(mixed + "尾")
        assertEquals(mixed, model.state.value.title)
        model.setTitle(emoji.repeat(4))
        assertEquals(emoji.repeat(4), model.state.value.title)
        assertTrue(fixture.requests.isEmpty())
    }
}
