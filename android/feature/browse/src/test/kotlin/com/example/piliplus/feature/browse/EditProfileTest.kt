package com.example.piliplus.feature.browse

import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.AppSigner
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.io.File
import java.time.LocalDate
import java.util.ArrayDeque
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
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

    private class Fixture(
        vararg bodies: String,
        private val accessKey: String? = "test-access",
        beforeResponse: (Request) -> Unit = {},
    ) {
        private val responses = ArrayDeque(bodies.toList())
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        val identities = Collections.synchronizedList(mutableListOf<String>())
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
            beforeResponse(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toByteArray(Charsets.UTF_8).toResponseBody("application/json".toMediaType())).build()
        }.build()
        val repository = BiliRepository(BiliApiClient(
            session = session,
            client = client,
            clock = { 1702204169L },
        ))
    }

    private fun Fixture.editor() = ProfileEditor(repository) { mid, name, face ->
        identities += "$mid:$name:$face"
    }

    private fun viewModel(fixture: Fixture, expectedMid: Long? = 42L) =
        EditProfileViewModel(fixture.editor(), expectedMid)

    private suspend fun EditProfileViewModel.awaitRequests() = withTimeout(2_000) {
        viewModelScope.coroutineContext.job.children.toList().joinAll()
    }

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
        val model = viewModel(fixture)
        waitUntil { fixture.identities.size == 1 }
        val avatar = File.createTempFile("avatar-", ".jpg").apply { writeBytes(byteArrayOf(1, 2)) }
        model.uploadAvatar(avatar)
        waitUntil { fixture.identities.size == 2 && !avatar.exists() }
        assertEquals("修改成功", model.notices.first())
        assertEquals(listOf("42:Bob:https://a/old.jpg", "42:Bob:https://a/new.jpg"), fixture.identities)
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
        assertEquals(12.0, profile.coins, 0.0)
        assertEquals("2001-02-03", profile.birthday)
        assertEquals("https://i0.hdslb.com/a.jpg", profile.face)
        assertEquals(2, profile.sex)
    }

    @Test fun anonymousOrInvalidOwnerCannotLoadOrEdit() = runBlocking {
        for (expectedMid in listOf(null, 0L, -1L)) {
            val fixture = Fixture("""{"code":0,"data":{"mid":42,"name":"Bob","face":"//a/b.jpg"}}""")
            val model = viewModel(fixture, expectedMid)
            model.awaitRequests()
            assertEquals(EditProfileState(loading = false, error = "账号未登录"), model.state.value)
            model.selectSex(1)
            model.awaitRequests()
            assertTrue(fixture.requests.isEmpty())
            assertTrue(fixture.identities.isEmpty())
        }
    }

    @Test fun missingOrWrongMidClearsOldDraftAndBlocksAllWrites() = runBlocking {
        for (mid in listOf(null, "null", "0", "-1", "84")) {
            val midField = mid?.let { ""","mid":$it""" }.orEmpty()
            val fixture = Fixture(
                """{"code":0,"data":{"mid":42,"name":"Bob","face":"//a/b.jpg"}}""",
                """{"code":0,"data":{"name":"Other","face":"//a/other.jpg","coins":12$midField}}""",
            )
            val model = viewModel(fixture)
            model.awaitRequests()
            model.openSignature()
            model.updateDraft("新签名")
            assertTrue(model.state.value.dialog is EditProfileDialog.TextEdit)
            model.load()
            model.awaitRequests()
            assertEquals(EditProfileState(loading = false, error = "用户信息异常"), model.state.value)
            model.confirmEdit()
            model.openNickname()
            model.openSignature()
            assertNull(model.state.value.dialog)
            model.selectSex(2)
            model.selectBirthday(LocalDate.of(2001, 2, 3))
            val avatar = File.createTempFile("avatar-", ".jpg").apply { writeBytes(byteArrayOf(1)) }
            model.uploadAvatar(avatar)
            model.awaitRequests()
            assertTrue(!avatar.exists())
            assertEquals(listOf("GET", "GET"), fixture.requests.map { it.method })
            assertEquals(listOf("42:Bob:https://a/b.jpg"), fixture.identities)
        }
    }

    @Test fun incompleteIdentityKeepsOtherFieldsWithoutOverwritingCache() = runBlocking {
        val fixture = Fixture(
            """{"code":0,"data":{"mid":42,"face":"//a/b.jpg","sign":"签名","sex":2}}""",
            """{"code":0}""",
            """{"code":0,"data":{"mid":42,"name":"Bob","coins":6.5,"birthday":"2001-02-03"}}""",
            """{"code":0}""",
        )
        val model = viewModel(fixture)
        model.awaitRequests()
        assertEquals(EditProfileData(42, "", "签名", 0.0, "", "https://a/b.jpg", 2), model.state.value.profile)
        model.openSignature()
        model.updateDraft("新签名")
        model.confirmEdit()
        model.awaitRequests()
        assertEquals("新签名", form(fixture.requests.last())["user_sign"])
        assertEquals("新签名", model.state.value.profile?.sign)
        model.load()
        model.awaitRequests()
        assertEquals(EditProfileData(42, "Bob", "", 6.5, "2001-02-03", "", -1), model.state.value.profile)
        model.openNickname()
        model.updateDraft("新昵称")
        model.confirmEdit()
        model.awaitRequests()
        assertEquals("新昵称", model.state.value.profile?.name)
        assertTrue(fixture.identities.isEmpty())
    }

    @Test fun renewedCredentialsKeepTheDraftAndChargeTheNewBindingOnlyOnce() = runBlocking {
        val first = Fixture("""{"code":0,"data":{"mid":42,"name":"Bob","face":"//a/b.jpg","coins":6}}""")
        val model = viewModel(first)
        model.awaitRequests()
        model.openNickname()
        model.updateDraft("新昵称")
        val draft = model.state.value.dialog
        val renewed = Fixture("""{"code":0}""")
        model.bind(renewed.editor())
        assertEquals(draft, model.state.value.dialog)
        repeat(2) { model.confirmEdit() }
        model.awaitRequests()
        assertEquals(1, first.requests.size)
        assertEquals("新昵称", form(renewed.requests.single())["uname"])
        assertEquals(0.0, requireNotNull(model.state.value.profile).coins, 0.0)
        assertEquals(1, first.identities.size)
        assertTrue(renewed.identities.single().contains("新昵称"))
    }

    @Test fun nicknameCostsSixCoinsOnlyAfterSuccessAndRechecksTheRemainingBalance() = runBlocking {
        for (coins in listOf("5.9", "6", "6.5", "12.0")) {
            val fixture = Fixture(
                """{"code":0,"data":{"mid":42,"name":"Bob","face":"//a/b.jpg","coins":$coins}}""",
                """{"code":-1,"message":"修改失败"}""",
                """{"code":0}""",
            )
            val model = viewModel(fixture)
            model.awaitRequests()
            val initial = requireNotNull(model.state.value.profile)
            assertEquals(coins.toDouble(), initial.coins, 0.0)
            model.openNickname()
            if (coins == "5.9") {
                assertNull(model.state.value.dialog)
                assertEquals("硬币不足", withTimeout(2_000) { model.notices.first() })
                assertEquals(1, fixture.requests.size)
                continue
            }
            assertTrue(model.state.value.dialog is EditProfileDialog.TextEdit)
            model.updateDraft("新昵称")
            model.confirmEdit()
            model.awaitRequests()
            assertEquals(initial, model.state.value.profile)
            assertEquals(1, fixture.identities.size)
            model.confirmEdit()
            model.awaitRequests()
            assertEquals(listOf("GET", "POST", "POST"), fixture.requests.map { it.method })
            assertEquals("新昵称", form(fixture.requests.last())["uname"])
            assertEquals(initial.copy(name = "新昵称", coins = initial.coins - 6), model.state.value.profile)
            assertEquals(listOf("42:Bob:https://a/b.jpg", "42:新昵称:https://a/b.jpg"), fixture.identities)
            assertNull(model.state.value.dialog)
            model.openNickname()
            if (coins == "12.0") {
                assertEquals("新昵称", (model.state.value.dialog as EditProfileDialog.TextEdit).original)
            } else {
                assertNull(model.state.value.dialog)
            }
        }
    }

    @Test fun repeatedNicknameConfirmationPostsOnceAndFailureAllowsRetry() = runBlocking {
        val release = CountDownLatch(1)
        val fixture = Fixture(
            """{"code":0,"data":{"mid":42,"name":"Bob","face":"//a/b.jpg","coins":6.5}}""",
            """{"code":-1,"message":"修改失败"}""",
            """{"code":0}""",
        ) { request ->
            if (request.method == "POST") check(release.await(5, TimeUnit.SECONDS))
        }
        val model = viewModel(fixture)
        model.awaitRequests()
        model.openNickname()
        model.updateDraft("新昵称")
        val before = model.state.value
        try {
            model.confirmEdit()
            waitUntil { fixture.requests.size == 2 }
            model.confirmEdit()
        } finally {
            release.countDown()
        }
        model.awaitRequests()
        assertEquals(listOf("GET", "POST"), fixture.requests.map { it.method })
        assertEquals(before, model.state.value)
        assertEquals("修改失败", withTimeout(2_000) { model.notices.first() })
        model.confirmEdit()
        model.awaitRequests()
        assertEquals(listOf("新昵称", "新昵称"), fixture.requests.drop(1).map { form(it)["uname"] })
        assertEquals(0.5, requireNotNull(model.state.value.profile).coins, 0.0)
        assertEquals(listOf("42:Bob:https://a/b.jpg", "42:新昵称:https://a/b.jpg"), fixture.identities)
        assertNull(model.state.value.dialog)
    }

    @Test fun changingTheDraftDoesNotStartAnotherRenameAgainstTheSameBalance() = runBlocking {
        val release = CountDownLatch(1)
        val fixture = Fixture(
            """{"code":0,"data":{"mid":42,"name":"Bob","face":"//a/b.jpg","coins":12.0}}""",
            """{"code":0}""",
            """{"code":0}""",
        ) { request ->
            if (request.method == "POST") check(release.await(5, TimeUnit.SECONDS))
        }
        val model = viewModel(fixture)
        model.awaitRequests()
        model.openNickname()
        model.updateDraft("第一次")
        try {
            model.confirmEdit()
            waitUntil { fixture.requests.size == 2 }
            model.updateDraft("第二次")
            model.confirmEdit()
        } finally {
            release.countDown()
        }
        model.awaitRequests()
        assertEquals(2, fixture.requests.size)
        assertEquals("第一次", model.state.value.profile?.name)
        assertEquals("第二次", (model.state.value.dialog as EditProfileDialog.TextEdit).draft)
        assertEquals(6.0, requireNotNull(model.state.value.profile).coins, 0.0)
        model.confirmEdit()
        model.awaitRequests()
        assertEquals(listOf("第一次", "第二次"), fixture.requests.drop(1).map { form(it)["uname"] })
        assertEquals(0.0, requireNotNull(model.state.value.profile).coins, 0.0)
        assertNull(model.state.value.dialog)
    }

    @Test fun lateNicknameSuccessChargesOnceAndKeepsTheNewDialog() = runBlocking {
        for (reopenNickname in listOf(false, true)) {
            val release = CountDownLatch(1)
            val fixture = Fixture(
                """{"code":0,"data":{"mid":42,"name":"Bob","face":"//a/b.jpg","coins":6.5}}""",
                """{"code":0}""",
                """{"code":0}""",
            ) { request ->
                if (request.method == "POST") check(release.await(5, TimeUnit.SECONDS))
            }
            val model = viewModel(fixture)
            model.awaitRequests()
            model.openNickname()
            model.updateDraft("新昵称")
            try {
                model.confirmEdit()
                waitUntil { fixture.requests.size == 2 }
                model.confirmEdit()
                model.dismissDialog()
                if (reopenNickname) {
                    model.openNickname()
                    model.updateDraft("新昵称")
                    model.confirmEdit()
                } else {
                    model.openSignature()
                    model.updateDraft("签名草稿")
                }
            } finally {
                release.countDown()
            }
            model.awaitRequests()
            assertEquals(listOf("GET", "POST"), fixture.requests.map { it.method })
            assertEquals(EditProfileType.UNAME.path, fixture.requests.last().url.encodedPath)
            assertEquals("新昵称", form(fixture.requests.last())["uname"])
            assertEquals(0.5, requireNotNull(model.state.value.profile).coins, 0.0)
            assertEquals(listOf("42:Bob:https://a/b.jpg", "42:新昵称:https://a/b.jpg"), fixture.identities)
            val kept = model.state.value.dialog as EditProfileDialog.TextEdit
            assertEquals(if (reopenNickname) EditProfileType.UNAME else EditProfileType.SIGN, kept.type)
            assertEquals(if (reopenNickname) "新昵称" else "签名草稿", kept.draft)
            if (reopenNickname) {
                assertEquals("修改成功", withTimeout(2_000) { model.notices.first() })
                model.confirmEdit()
                assertEquals("与原昵称相同", withTimeout(2_000) { model.notices.first() })
                model.updateDraft("另一昵称")
                model.confirmEdit()
                assertEquals("硬币不足", withTimeout(2_000) { model.notices.first() })
                model.awaitRequests()
                assertEquals(2, fixture.requests.size)
            }
        }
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
