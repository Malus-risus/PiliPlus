package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.AppSigner
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.io.File
import java.time.LocalDate
import java.util.ArrayDeque
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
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
class EditProfileTest {
    @Before fun mainDispatcher() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @After fun cleanUp() { Dispatchers.resetMain() }

    private class Fixture(vararg bodies: String, private val accessKey: String? = "test-access") {
        private val responses = ArrayDeque(bodies.toList())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        var csrfToken = "test-csrf"
        private val session = object : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession = this
            override val csrf: String get() = csrfToken
            override val accessKey: String? = this@Fixture.accessKey
            override fun csrfFor(url: String): String = csrf
            override fun accessKeyFor(url: String): String? = accessKey
            override fun cookieHeader(url: String): String = "DedeUserID=42; SESSDATA=test-cookie"
        }
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = synchronized(responses) { responses.removeFirst() }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toByteArray(Charsets.UTF_8).toResponseBody("application/json".toMediaType())).build()
        }.build()
        val repository = BiliRepository(BiliApiClient(
            session = session,
            client = client,
            clock = { 1702204169L },
        ))
    }

    private fun viewModel(fixture: Fixture): EditProfileViewModel =
        EditProfileViewModel(fixture.repository)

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

    @Test fun rejectsGifByTypeOrSignature() {
        assertTrue(isAvatarGif("IMAGE/GIF", byteArrayOf()))
        assertTrue(isAvatarGif(null, "GIF87a".toByteArray()))
        assertTrue(isAvatarGif("image/jpeg", "GIF89a".toByteArray()))
        assertTrue(!isAvatarGif("image/jpeg", byteArrayOf(1, 2)))
    }

    @Test fun avatarUsesQueryCsrfAndReloadsTheNewIdentity() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"mid":42,"name":"Bob","face":"//a/old.jpg"}}""",
            """{"code":0}""",
            """{"code":0,"data":{"mid":42,"name":"Bob","face":"//a/new.jpg"}}""",
        )
        val identities = Collections.synchronizedList(mutableListOf<String>())
        val model = EditProfileViewModel(fixture.repository) { mid, name, face -> identities += "$mid:$name:$face" }
        waitUntil { identities.size == 1 }
        val avatar = File.createTempFile("avatar-", ".jpg").apply { writeBytes(byteArrayOf(1, 2)) }
        model.uploadAvatar(avatar)
        waitUntil { identities.size == 2 && !avatar.exists() }
        assertEquals("修改成功", model.notices.first())
        assertEquals("42:Bob:https://a/new.jpg", identities.last())
        val sent = fixture.requests[1]
        assertEquals("/x/member/web/face/update", sent.url.encodedPath)
        assertEquals("test-csrf", sent.url.queryParameter("csrf"))
        val body = sent.body as MultipartBody
        assertEquals(3, body.size)
        val parts = body.parts.associate { part ->
            val key = part.headers!!["Content-Disposition"]!!.substringAfter("name=\"").substringBefore('"')
            val buffer = okio.Buffer()
            part.body.writeTo(buffer)
            key to buffer.readUtf8()
        }
        assertEquals("save", parts["dopost"])
        assertEquals("10000", parts["DisplayRank"])
        assertEquals(2, parts.getValue("face").length)
    }

    @Test fun accountChangeWhileCroppingDoesNotPostToAnotherAccount() = runBlocking {
        val fixture = Fixture("""{"code":0,"data":{"mid":42,"face":"//a/old.jpg"}}""")
        val model = viewModel(fixture)
        waitUntil { !model.state.value.loading }
        fixture.csrfToken = "another-csrf"
        val avatar = File.createTempFile("avatar-", ".jpg").apply { writeBytes(byteArrayOf(1)) }
        model.uploadAvatar(avatar)
        waitUntil { !avatar.exists() }
        assertEquals("请退出账号后重新登录", model.notices.first())
        assertEquals(1, fixture.requests.size)
    }

    @Test fun failedAvatarKeepsOldFaceAndCleansTempFile() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"mid":42,"face":"//a/old.jpg"}}""",
            """{"code":-1,"message":"上传失败"}""",
        )
        val model = viewModel(fixture)
        waitUntil { !model.state.value.loading }
        val avatar = File.createTempFile("avatar-", ".jpg").apply { writeBytes(byteArrayOf(1)) }
        model.uploadAvatar(avatar)
        waitUntil { !avatar.exists() }
        assertEquals("上传失败", model.notices.first())
        assertEquals("https://a/old.jpg", model.state.value.profile?.face)
        assertEquals(2, fixture.requests.size)
    }

    @Test fun parsesMyInfoDataAndImageUrl() {
        val profile = parseEditProfile(json(
            """{"mid":42,"name":"用户","sign":"签名","coins":12,"birthday":"2001-02-03","face":"//i0.hdslb.com/a.jpg","sex":2}""",
        ))
        assertEquals(42L, profile.mid)
        assertEquals("用户", profile.name)
        assertEquals("签名", profile.sign)
        assertEquals(12L, profile.coins)
        assertEquals("2001-02-03", profile.birthday)
        assertEquals("https://i0.hdslb.com/a.jpg", profile.face)
        assertEquals(2, profile.sex)
    }

    @Test fun mapsSexLabelsAndUnknownValues() {
        assertEquals("保密", editProfileSexLabel(0))
        assertEquals("男", editProfileSexLabel(1))
        assertEquals("女", editProfileSexLabel(2))
        assertEquals("未知", editProfileSexLabel(-1))
        assertEquals("未知", editProfileSexLabel(9))
    }

    @Test fun formatsAndParsesBirthday() {
        assertEquals("2001-02-03", editProfileBirthday(LocalDate.of(2001, 2, 3)))
        assertEquals(LocalDate.of(2001, 2, 3), parseEditProfileBirthday("2001-02-03"))
        assertNull(parseEditProfileBirthday(""))
        assertNull(parseEditProfileBirthday("2001-02-30"))
    }

    @Test fun updateParametersMatchFlutterKeysForEveryProfileType() {
        val common = mapOf(
            "access_key" to "test-access",
            "build" to "2001100",
            "c_locale" to "zh_CN",
            "channel" to "master",
            "mobi_app" to "android_hd",
            "platform" to "android",
            "s_locale" to "zh_CN",
            "statistics" to EDIT_PROFILE_STATISTICS,
        )
        assertEquals(common + ("uname" to "新昵称"), editProfileUpdateParameters(EditProfileType.UNAME, "新昵称", "test-access"))
        assertEquals(common + ("user_sign" to "新签名"), editProfileUpdateParameters(EditProfileType.SIGN, "新签名", "test-access"))
        assertEquals(common + ("sex" to "2"), editProfileUpdateParameters(EditProfileType.SEX, "2", "test-access"))
        assertEquals(common + ("birthday" to "2001-02-03"), editProfileUpdateParameters(EditProfileType.BIRTHDAY, "2001-02-03", "test-access"))
        assertEquals("/x/member/app/uname/update", EditProfileType.UNAME.path)
        assertEquals("/x/member/app/sign/update", EditProfileType.SIGN.path)
        assertEquals("/x/member/app/sex/update", EditProfileType.SEX.path)
        assertEquals("/x/member/app/birthday/update", EditProfileType.BIRTHDAY.path)
    }

    @Test fun myInfoRequestUsesAppSignedMyInfoParameters() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"mid":42,"name":"用户","sign":"签名","coins":12,"birthday":"2001-02-03","face":"//i0.hdslb.com/a.jpg","sex":1}}""",
        )
        val model = viewModel(fixture)
        waitUntil { !model.state.value.loading }
        val sent = fixture.requests.single()
        assertEquals("https://app.bilibili.com/x/v2/account/myinfo", sent.url.toString().substringBefore("?"))
        assertEquals("2001100", sent.url.queryParameter("build"))
        assertEquals("zh_CN", sent.url.queryParameter("c_locale"))
        assertEquals("master", sent.url.queryParameter("channel"))
        assertEquals("android_hd", sent.url.queryParameter("mobi_app"))
        assertEquals("android", sent.url.queryParameter("platform"))
        assertEquals("zh_CN", sent.url.queryParameter("s_locale"))
        assertEquals(EDIT_PROFILE_STATISTICS, sent.url.queryParameter("statistics"))
        assertEquals(AppSigner.APP_KEY, sent.url.queryParameter("appkey"))
        assertEquals("1702204169", sent.url.queryParameter("ts"))
        assertTrue(!sent.url.queryParameter("sign").isNullOrBlank())
        assertEquals("用户", model.state.value.profile?.name)
    }

    @Test fun sexUpdatePostsAppSignedFormAndUpdatesState() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"mid":42,"name":"用户","sign":"签名","coins":12,"birthday":"2001-02-03","face":"//i0.hdslb.com/a.jpg","sex":1}}""",
            """{"code":0,"data":{}}""",
        )
        val model = viewModel(fixture)
        waitUntil { !model.state.value.loading }
        model.openSex()
        model.selectSex(2)
        waitUntil { model.state.value.profile?.sex == 2 }
        val sent = fixture.requests.last()
        assertEquals("/x/member/app/sex/update", sent.url.encodedPath)
        val body = form(sent)
        assertEquals("test-access", body["access_key"])
        assertEquals("2", body["sex"])
        assertEquals("2001100", body["build"])
        assertEquals("zh_CN", body["c_locale"])
        assertEquals("master", body["channel"])
        assertEquals("android_hd", body["mobi_app"])
        assertEquals("android", body["platform"])
        assertEquals("zh_CN", body["s_locale"])
        assertEquals(EDIT_PROFILE_STATISTICS, body["statistics"])
        assertEquals(AppSigner.APP_KEY, body["appkey"])
        assertEquals("1702204169", body["ts"])
        assertEquals(AppSigner.sign(body - setOf("sign"), 1702204169L)["sign"], body["sign"])
        assertEquals(2, model.state.value.profile?.sex)
        assertNull(model.state.value.dialog)
    }

    @Test fun missingAccessKeyReportsReloginNoticeWithoutPosting() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"mid":42,"name":"用户","sign":"签名","coins":12,"birthday":"2001-02-03","face":"//i0.hdslb.com/a.jpg","sex":1}}""",
            accessKey = null,
        )
        val model = viewModel(fixture)
        waitUntil { !model.state.value.loading }
        model.openSex()
        model.selectSex(2)
        assertEquals("请退出账号后重新登录", model.notices.first())
        assertEquals(1, fixture.requests.size)
    }
}
