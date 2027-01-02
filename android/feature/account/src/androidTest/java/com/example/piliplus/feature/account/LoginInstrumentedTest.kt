package com.example.piliplus.feature.account

import android.util.Base64
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import java.net.URLDecoder
import java.security.KeyPairGenerator
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LoginInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val fixture = AccountTestFixture()
    private val clock = AtomicLong(1000)
    private lateinit var model: LoginViewModel
    private val notices = CopyOnWriteArrayList<String>()
    private val closed = AtomicInteger()
    private val keys by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
    private val keyResponse by lazy {
        val key = Base64.encodeToString(keys.public.encoded, Base64.NO_WRAP)
        """{"code":0,"data":{"hash":"salt-","key":"-----BEGIN PUBLIC KEY-----\n$key\n-----END PUBLIC KEY-----"}}"""
    }

    @Before fun setUp() {
        fixture.start()
        compose.runOnIdle {
            val factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    LoginViewModel(fixture.sessions, fixture.repository, fixture.settings, clock::get) as T
            }
            model = ViewModelProvider(fixture.owner, factory)[LoginViewModel::class.java]
        }
    }

    @After fun tearDown() = fixture.close()

    private fun respond(body: (String) -> String) {
        fixture.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestLine.substringAfter(' ').substringBefore(' ').substringBefore('?')
                val data = if (path == NAV) PROFILE else if (path == KEY) keyResponse else body(path)
                return MockResponse.Builder().addHeader("Content-Type", "application/json").body(data).build()
            }
        }
    }

    private fun screen(page: Int = 0, onWeb: (Map<String, String>) -> Unit = {}) {
        compose.setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides fixture.owner) {
                MaterialTheme {
                    LoginScreen(fixture.sessions, fixture.repository, onBack = { closed.incrementAndGet() },
                        onNotice = { notices.add(it) }, settings = fixture.settings, initialPage = page, onOpenWebView = onWeb)
                }
            }
        }
    }

    private fun waitFor(predicate: (LoginState) -> Boolean) {
        compose.waitUntil(timeoutMillis = AccountTestFixture.TIMEOUT_MS) { predicate(model.state.value) }
    }

    private fun nextNotice() = runBlocking { withTimeout(AccountTestFixture.TIMEOUT_MS) { model.notices.first() } }

    private fun form(request: RecordedRequest) = request.body!!.utf8().split('&').associate {
        it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    private fun answer() {
        waitFor { it.captcha != null }
        val captcha = checkNotNull(model.state.value.captcha)
        compose.runOnIdle {
            model.captchaResult(captcha, CaptchaAnswer("updated", "synthetic-validation", "synthetic-result"))
        }
    }

    @Test fun passwordIsDefaultAndBothRecoveryLinksKeepTheirParameters() {
        val links = CopyOnWriteArrayList<Map<String, String>>()
        screen { links.add(it) }
        compose.onNodeWithText("使用账号密码登录").assertIsDisplayed()
        compose.onNode(hasText("登录") and hasClickAction()).performScrollTo().performClick()
        compose.waitUntil { notices.contains("用户名或密码不能为空") }
        for (device in listOf("手机", "电脑")) {
            compose.onNodeWithText("忘记密码").performScrollTo().performClick()
            compose.onNodeWithText("找回密码（${device}版）").performScrollTo().performClick()
        }
        compose.runOnIdle {
            assertEquals("https://passport.bilibili.com/h5-app/passport/login/findPassword", links.first()["url"])
            assertNull(links.first()["uaType"])
            assertEquals("https://passport.bilibili.com/pc/passport/findPassword", links.last()["url"])
            assertEquals("pc", links.last()["uaType"])
            assertTrue(links.all { it["pageTitle"] == "忘记密码" && it["type"] == "url" })
        }
        compose.onNodeWithContentDescription("关闭").performClick()
        compose.runOnIdle { assertEquals(1, closed.get()) }
        assertEquals(0, fixture.server.requestCount)
    }

    @Test fun smsTabDefaultsToMainlandAndKeepsTheSelectedRegionAndDigits() {
        screen()
        compose.onNodeWithText("短信").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("使用手机短信验证码登录").assertIsDisplayed()
        compose.onNodeWithContentDescription("选择国际冠码，当前为中国大陆，+86").performClick()
        compose.onNodeWithText("中国香港特别行政区").performClick()
        val field = compose.onNode(hasSetTextAction() and hasText("手机号"))
        field.performTextInput("1a2 3")
        compose.onNodeWithText("Cookie").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("使用Cookie登录").assertIsDisplayed()
        compose.onNodeWithText("短信").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("选择国际冠码，当前为中国香港特别行政区，+852").assertIsDisplayed()
        assertEquals("123", field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        assertEquals(215, dialPrefixes.size)
        assertEquals(0, fixture.server.requestCount)
    }

    @Test fun cookieVerifiesTheIsolatedSessionAndOnlyClosesAfterChoosingRoles() {
        runBlocking { fixture.sessions.selectAll(null) }
        respond { if (it == MEMBER) PROFILE else ERROR }
        screen(3)
        compose.onNode(hasSetTextAction()).performTextInput(" " + AccountTestFixture.LOGIN_COOKIE)
        compose.onNode(hasText("登录") and hasClickAction()).performScrollTo().performClick()
        waitFor { it.done }
        compose.onNode(hasText("0") and hasClickAction()).assertIsSelected()
        assertTrue(fixture.persistedRoles().values.all { it == null })
        assertEquals(0, closed.get())
        compose.onNode(hasText("300") and hasClickAction()).performScrollTo().performClick()
        compose.onNodeWithText("确定").performClick()
        compose.waitUntil(timeoutMillis = AccountTestFixture.TIMEOUT_MS) { closed.get() == 1 }
        assertEquals(listOf("登录成功"), notices.toList())
        assertTrue(fixture.persistedRoles().values.all { it == "300" })
        val request = fixture.takeRequest()
        assertTrue(request.requestLine.startsWith("GET $MEMBER "))
        assertTrue(request.headers["Cookie"].orEmpty().contains("DedeUserID=300"))
        assertNull(fixture.sessions.accessKey)
    }

    @Test fun cookieRejectsInvalidOrMismatchedProfilesAndFailedWritesKeepPriorRoles() {
        val before = fixture.preferences()
        respond { if (it == MEMBER) PROFILE else ERROR }
        compose.runOnIdle { model.cookie("") }
        assertEquals("cookie不能为空", nextNotice())
        compose.runOnIdle { model.cookie("DedeUserID=300") }
        assertEquals(INVALID_COOKIE, nextNotice())
        assertEquals(0, fixture.server.requestCount)
        compose.runOnIdle { model.cookie(AccountTestFixture.LOGIN_COOKIE.replace("ID=300", "ID=200")) }
        waitFor { !it.busy }
        assertFalse(model.state.value.done)
        assertEquals(before, fixture.preferences())
        fixture.store.failNextWrite(IOException("synthetic write failure"))
        compose.runOnIdle { model.cookie(AccountTestFixture.LOGIN_COOKIE) }
        waitFor { !it.busy }
        assertFalse(model.state.value.done)
        assertEquals(before, fixture.preferences())
        val roles = fixture.roleIds()
        compose.runOnIdle {
            model.cookie(AccountTestFixture.LOGIN_COOKIE)
            model.cookie(AccountTestFixture.LOGIN_COOKIE)
        }
        waitFor { it.done }
        assertFalse(model.state.value.chooseRoles)
        assertEquals(roles, fixture.persistedRoles())
        assertEquals(3, fixture.server.requestCount)
    }

    @Test fun qrUsesSignedQueriesAndTopLevelTokensWithoutChangingMain() {
        val roles = fixture.roleIds()
        val polls = AtomicInteger()
        respond {
            when (it) {
                QR -> TICKET
                POLL -> if (polls.incrementAndGet() == 1) """{"code":86090,"message":"等待确认"}""" else QR_SUCCESS
                else -> ERROR
            }
        }
        compose.runOnIdle { model.qrVisibility(true) }
        waitFor { it.qr != null }
        val image = checkNotNull(model.state.value.qr)
        assertEquals(600, image.image.width)
        assertEquals(600, image.image.height)
        assertEquals(180, model.state.value.remaining)
        waitFor { it.status == "等待确认" }
        waitFor { it.done }
        val create = fixture.takeRequest()
        assertTrue(create.requestLine.startsWith("POST $QR?"))
        assertTrue(create.requestLine.contains("mobi_app=android_hd"))
        assertTrue(create.requestLine.contains("sign="))
        assertNull(create.headers["Cookie"])
        repeat(2) {
            val request = fixture.takeRequest()
            assertTrue(request.requestLine.startsWith("POST $POLL?"))
            assertTrue(request.requestLine.contains("auth_code=synthetic"))
            assertNull(request.headers["Cookie"])
        }
        assertTrue(fixture.takeRequest().headers["Cookie"].orEmpty().contains("DedeUserID=300"))
        assertEquals("synthetic-access", fixture.sessions.sessionForAccount("300").accessKey)
        assertTrue(fixture.sessions.exportAccounts().contains("synthetic-refresh"))
        assertEquals(roles, fixture.persistedRoles())
        assertEquals(4, fixture.server.requestCount)
    }

    @Test fun qrStopsOffScreenAndExpiresOnEitherServerOrLocalDeadline() {
        val generations = AtomicInteger()
        val expireOnServer = AtomicBoolean(false)
        respond { path ->
            when (path) {
                QR -> TICKET.also { generations.incrementAndGet() }
                POLL -> if (expireOnServer.get()) """{"code":86038,"message":"expired"}"""
                    else """{"code":86090,"message":"等待确认"}"""
                else -> ERROR
            }
        }
        compose.runOnIdle { model.qrVisibility(true) }
        waitFor { it.qr != null }
        compose.runOnIdle {
            val qr = model.state.value.qr
            model.qrVisibility(false)
            clock.addAndGet(25_000)
            model.qrVisibility(true)
            assertTrue(model.state.value.qr === qr)
            assertEquals(155, model.state.value.remaining)
            expireOnServer.set(true)
        }
        waitFor { it.remaining == 0 }
        assertEquals("二维码已过期，请刷新", model.state.value.status)
        assertEquals(1, generations.get())
        expireOnServer.set(false)
        compose.runOnIdle { model.generateQr() }
        waitFor { it.qr != null && it.remaining == 180 }
        clock.addAndGet(180_000)
        waitFor { it.remaining == 0 }
        assertEquals("二维码已过期，请刷新", model.state.value.status)
        assertEquals(2, generations.get())
        assertFalse(model.state.value.done)
    }

    @Test fun deviceIdMatchesFlutterBcdPayloadAndChecksum() {
        val first = ByteArray(16) { (it * 7 + 3).toByte() }
        val last = ByteArray(8) { (0xF0 + it).toByte() }
        val id = genDeviceId(LocalDateTime.of(2026, 12, 21, 20, 24, 18)) { size ->
            if (size == 16) first else last
        }
        val payload = first + byteArrayOf(0x20, 0x26, 0x12, 0x21, 0x20, 0x24, 0x18) + last
        val expected = payload.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') } +
            ((payload.sumOf { it.toInt() and 255 } and 255).toString(16)).padStart(2, '0')
        assertEquals(64, id.length)
        assertEquals(expected, id)
        assertEquals("e9", id.takeLast(2))
    }

    @Test fun resetWhileCreatingTheDeviceIdRejectsOnlyTheEarlierLogin() {
        respond { if (it == MEMBER) PROFILE else ERROR }
        val gate = fixture.settingsStore.pauseNextWrite()
        try {
            compose.runOnIdle { model.cookie(AccountTestFixture.LOGIN_COOKIE) }
            runBlocking {
                withTimeout(AccountTestFixture.TIMEOUT_MS) {
                    gate.entered.await()
                    assertEquals(0, fixture.server.requestCount)
                    fixture.sessions.resetAccounts()
                }
            }
        } finally {
            gate.release.complete(Unit)
        }
        waitFor { !it.busy }
        assertFalse(model.state.value.done)
        assertTrue(fixture.sessions.accounts.value.isEmpty())

        compose.runOnIdle { model.cookie(AccountTestFixture.LOGIN_COOKIE) }
        waitFor { it.done }
        assertEquals("300", fixture.sessions.accounts.value.single().id)
        assertTrue(fixture.persistedRoles().values.all { it == null })
    }

    @Test fun passwordResponseAfterResetCannotSaveThroughANewVerificationJar() {
        val backup = fixture.sessions.exportAccounts()
        val releasePassword = CountDownLatch(1)
        respond {
            when (it) {
                PASSWORD -> if (releasePassword.await(AccountTestFixture.TIMEOUT_MS, TimeUnit.MILLISECONDS)) SUCCESS else ERROR
                else -> ERROR
            }
        }
        val resetPreferences = try {
            compose.runOnIdle { model.password("synthetic@example.invalid", "synthetic-password") }
            assertTrue(fixture.takeRequest().requestLine.startsWith("GET $KEY "))
            assertTrue(fixture.takeRequest().requestLine.startsWith("POST $PASSWORD "))
            runBlocking { withTimeout(AccountTestFixture.TIMEOUT_MS) { fixture.sessions.resetAccounts() } }
            fixture.preferences()
        } finally {
            releasePassword.countDown()
        }
        val lateVerification = fixture.takeRequest()
        assertTrue(lateVerification.requestLine.startsWith("GET $NAV "))
        val verificationCookies = lateVerification.headers["Cookie"].orEmpty()
        assertTrue(verificationCookies.contains("SESSDATA=synthetic-session"))
        assertTrue(verificationCookies.contains("DedeUserID=300"))
        waitFor { !it.busy }
        assertFalse(model.state.value.done)
        assertTrue(fixture.sessions.accounts.value.isEmpty())
        assertEquals(resetPreferences, fixture.preferences())

        runBlocking {
            withTimeout(AccountTestFixture.TIMEOUT_MS) {
                fixture.settings.set("buvid", JsonPrimitive("edited-device"))
            }
        }
        compose.runOnIdle { model.password("synthetic@example.invalid", "synthetic-password") }
        waitFor { it.done }
        assertTrue(model.state.value.chooseRoles)
        assertTrue(fixture.persistedRoles().values.all { it == null })
        assertTrue(fixture.takeRequest().requestLine.startsWith("GET $KEY "))
        val freshPassword = fixture.takeRequest()
        assertTrue(freshPassword.requestLine.startsWith("POST $PASSWORD "))
        assertTrue(fixture.takeRequest().requestLine.startsWith("GET $NAV "))
        val account = fixture.sessions.accounts.value.single()
        assertEquals("300", account.id)
        assertEquals("Synthetic", account.name)
        val session = fixture.sessions.sessionForAccount("300")
        assertTrue(session.cookieHeader("https://api.bilibili.com/").orEmpty().contains("SESSDATA=synthetic-session"))
        assertEquals("synthetic-access", session.accessKey)
        val identity = Json.parseToJsonElement(fixture.sessions.exportAccounts()).jsonObject.getValue("300").jsonObject
        val buvid = freshPassword.headers["buvid"]
        assertEquals("edited-device", buvid)
        assertEquals(buvid, form(freshPassword)["local_id"])
        assertEquals(buvid, identity.getValue("buvid").jsonPrimitive.content)
        assertEquals("synthetic-refresh", identity.getValue("refresh").jsonPrimitive.content)

        runBlocking { withTimeout(AccountTestFixture.TIMEOUT_MS) { fixture.sessions.importAccounts(backup) } }
        assertEquals("100", fixture.sessions.currentAccount.value?.id)
    }

    @Test fun passwordUsesSaltedRsaAndOnlyRetriesAfterManualVerification() {
        val attempts = AtomicInteger()
        respond {
            when (it) {
                PASSWORD -> if (attempts.incrementAndGet() == 1) CHALLENGE else SUCCESS
                else -> ERROR
            }
        }
        compose.runOnIdle { model.password("synthetic@example.invalid", "synthetic-password") }
        waitFor { it.captcha != null }
        assertEquals(2, fixture.server.requestCount)
        assertTrue(fixture.takeRequest().requestLine.startsWith("GET $KEY "))
        val login = fixture.takeRequest()
        assertTrue(login.requestLine.startsWith("POST $PASSWORD "))
        assertNull(login.headers["Cookie"])
        assertFalse(login.body!!.utf8().contains("synthetic-password"))
        val fields = form(login)
        assertEquals("android_hd", fields["mobi_app"])
        assertEquals("2001100", fields["build"])
        val deviceId = fields.getValue("device_id")
        assertEquals(64, deviceId.length)
        assertEquals(deviceId.takeLast(2),
            (deviceId.dropLast(2).chunked(2).sumOf { it.toInt(16) and 255 } and 255).toString(16).padStart(2, '0'))
        assertTrue(fields.getValue("sign").isNotEmpty())
        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        rsa.init(Cipher.DECRYPT_MODE, keys.private)
        assertEquals("salt-synthetic-password", String(rsa.doFinal(Base64.decode(fields.getValue("password"), Base64.DEFAULT))))
        answer()
        waitFor { it.done }
        assertTrue(fixture.takeRequest().requestLine.startsWith("GET $KEY "))
        val second = form(fixture.takeRequest())
        assertEquals("updated", second["gee_challenge"])
        assertEquals("synthetic-validation", second["gee_validate"])
        assertEquals("synthetic-result", second["gee_seccode"])
        assertEquals("test-registration", second["recaptcha_token"])
        assertEquals("synthetic-access", fixture.sessions.sessionForAccount("300").accessKey)
        assertFalse(fixture.sessions.exportAccounts().contains("synthetic-password"))
    }

    @Test fun smsFallbackRegistrationBindsCodeAndHonorsBothTimeLimits() {
        val sends = AtomicInteger()
        respond {
            when (it) {
                SEND -> if (sends.incrementAndGet() == 1) """{"code":-105,"data":{}}""" else SENT
                PRE -> REGISTRATION
                SMS -> SUCCESS
                else -> ERROR
            }
        }
        compose.runOnIdle { model.sms("852", "123", "001234") }
        assertEquals("请先点击获取验证码", nextNotice())
        compose.runOnIdle { model.sendSms("852", "123") }
        answer()
        waitFor { !it.busy && it.cooldown == 60 }
        assertEquals("验证成功", nextNotice())
        assertEquals("发送成功", nextNotice())
        compose.runOnIdle { model.sendSms("852", "123") }
        assertEquals(3, fixture.server.requestCount)
        assertEquals("852", form(fixture.takeRequest())["cid"])
        assertTrue(fixture.takeRequest().requestLine.startsWith("POST $PRE "))
        assertEquals("test-registration", form(fixture.takeRequest())["recaptcha_token"])
        clock.addAndGet(300_001)
        waitFor { it.cooldown == 0 }
        compose.runOnIdle { model.sms("852", "123", "001234") }
        assertEquals("验证码已过期，请重新获取", nextNotice())
        assertEquals(3, fixture.server.requestCount)
        compose.runOnIdle { model.sendSms("852", "123") }
        waitFor { it.cooldown == 60 }
        clock.addAndGet(300_000)
        compose.runOnIdle { model.sms("852", "123", "001234") }
        waitFor { it.done }
        assertTrue(fixture.takeRequest().requestLine.startsWith("POST $SEND "))
        assertTrue(fixture.takeRequest().requestLine.startsWith("GET $KEY "))
        val sms = form(fixture.takeRequest())
        assertEquals("001234", sms["code"])
        assertEquals("852", sms["cid"])
        assertEquals("synthetic-key", sms["captcha_key"])
        assertEquals("synthetic-access", fixture.sessions.sessionForAccount("300").accessKey)
    }

    @Test fun cancellingOrReturningAnIncompleteCaptchaNeverResubmits() {
        respond { if (it == SEND) CHALLENGE.replace("\"url\"", "\"recaptcha_url\"") else ERROR }
        compose.runOnIdle { model.sendSms("86", "123") }
        waitFor { it.captcha != null }
        val first = checkNotNull(model.state.value.captcha)
        compose.runOnIdle { model.captchaResult(first, null) }
        waitFor { !it.busy }
        compose.runOnIdle { model.sendSms("86", "123") }
        waitFor { it.captcha != null }
        compose.runOnIdle {
            model.captchaResult(first, CaptchaAnswer("old", "old", "old"))
            model.captchaResult(checkNotNull(model.state.value.captcha), CaptchaAnswer("test", "", ""))
        }
        assertEquals("验证结果不完整，请重试", nextNotice())
        waitFor { !it.busy }
        assertEquals(0, model.state.value.cooldown)
        assertEquals(2, fixture.server.requestCount)
    }

    @Test fun passwordRiskCheckRequiresHumanCaptchaSmsVerificationAndOauthBeforeSaving() {
        val before = fixture.preferences()
        respond {
            when (it) {
                PASSWORD -> """{"code":0,"data":{"status":2,"message":"验证手机号","url":"https://passport.bilibili.com/h5-app/passport/risk/verify?tmp_token=temporary&request_id=test-id&source=risk"}}"""
                "/x/safecenter/user/info" -> """{"code":0,"data":{"account_info":{"hide_tel":"***","tel_verify":true}}}"""
                PRE -> REGISTRATION
                "/x/safecenter/common/sms/send" -> SENT
                "/x/safecenter/login/tel/verify" -> """{"code":0,"data":{"code":"synthetic-grant"}}"""
                "/x/passport-login/oauth2/access_token" -> SUCCESS
                else -> ERROR
            }
        }
        compose.runOnIdle { model.password("synthetic@example.invalid", "synthetic-password") }
        waitFor { it.checkPhone == "***" && !it.busy }
        compose.runOnIdle { model.sendCheck() }
        answer()
        waitFor { !it.busy }
        assertEquals(before, fixture.preferences())
        compose.runOnIdle { model.verifyCheck("001234") }
        waitFor { it.done }
        repeat(4) { fixture.takeRequest() }
        val sent = fixture.takeRequest()
        assertTrue(sent.headers["Referer"].orEmpty().startsWith("https://passport.bilibili.com/"))
        assertEquals("loginTelCheck", form(sent)["sms_type"])
        val verify = form(fixture.takeRequest())
        assertEquals("test-id", verify["request_id"])
        assertEquals("synthetic-key", verify["captcha_key"])
        val exchange = form(fixture.takeRequest())
        assertEquals("authorization_code", exchange["grant_type"])
        assertEquals("synthetic-grant", exchange["code"])
        assertEquals("synthetic-access", fixture.sessions.sessionForAccount("300").accessKey)
    }

    @Test fun missingTokensAndUntrustedQrUrlsCannotMutateStorage() {
        val before = fixture.preferences()
        respond {
            when (it) {
                QR -> TICKET.replace("passport.bilibili.com", "example.invalid")
                PASSWORD -> """{"code":0,"data":{"token_info":null,"cookie_info":null}}"""
                else -> ERROR
            }
        }
        compose.runOnIdle { model.qrVisibility(true) }
        waitFor { it.qrError != null }
        assertNull(model.state.value.qr)
        compose.runOnIdle {
            model.qrVisibility(false)
            model.password("synthetic@example.invalid", "synthetic-password")
        }
        waitFor { !it.busy }
        assertFalse(model.state.value.done)
        assertEquals(before, fixture.preferences())
        assertEquals(3, fixture.server.requestCount)
    }

    private companion object {
        const val MEMBER = "/x/member/web/account"
        const val NAV = "/x/web-interface/nav"
        const val KEY = "/x/passport-login/web/key"
        const val PASSWORD = "/x/passport-login/oauth2/login"
        const val SEND = "/x/passport-login/sms/send"
        const val SMS = "/x/passport-login/login/sms"
        const val PRE = "/x/safecenter/captcha/pre"
        const val QR = "/x/passport-tv-login/qrcode/auth_code"
        const val POLL = "/x/passport-tv-login/qrcode/poll"
        const val ERROR = """{"code":-400,"message":"unexpected request"}"""
        const val PROFILE = """{"code":0,"data":{"mid":300,"isLogin":true,"uname":"Synthetic"}}"""
        const val TICKET = """{"code":0,"data":{"auth_code":"synthetic","url":"https://passport.bilibili.com/synthetic"}}"""
        const val CHALLENGE = """{"code":-105,"data":{"url":"https://passport.bilibili.com/?gee_gt=test&gee_challenge=test&recaptcha_token=test-registration"}}"""
        const val REGISTRATION = """{"code":0,"data":{"gee_gt":"test","gee_challenge":"test","recaptcha_token":"test-registration"}}"""
        const val SENT = """{"code":0,"data":{"captcha_key":"synthetic-key","recaptcha_url":""}}"""
        const val COOKIES = """{"cookies":[{"name":"SESSDATA","value":"synthetic-session"},{"name":"DedeUserID","value":"300"}]}"""
        const val TOKENS = """ "mid":300,"access_token":"synthetic-access","refresh_token":"synthetic-refresh" """
        const val SUCCESS = """{"code":0,"data":{"token_info":{$TOKENS},"cookie_info":$COOKIES}}"""
        const val QR_SUCCESS = """{"code":0,"data":{$TOKENS,"cookie_info":$COOKIES}}"""
    }
}
