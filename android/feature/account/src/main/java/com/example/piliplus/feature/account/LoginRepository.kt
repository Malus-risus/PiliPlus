package com.example.piliplus.feature.account

import android.net.Uri
import android.util.Base64
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.LoginSession
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.network.AppSigner
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.array
import com.example.piliplus.core.network.boolean
import com.example.piliplus.core.network.int
import com.example.piliplus.core.network.long
import com.example.piliplus.core.network.obj
import com.example.piliplus.core.network.string
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.time.LocalDateTime
import java.util.UUID
import javax.crypto.Cipher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal class LoginFailure(val notice: String) : Exception()
internal class Captcha(val gt: String, val challenge: String)
internal class CaptchaAnswer(val challenge: String, val validate: String, val seccode: String)
internal class PhoneCheck(val url: HttpUrl, val phone: String)
internal class QrTicket(val authCode: String, val url: String)

private const val INVALID_IDENTITY = "登录异常，接口未返回身份信息，可能是因为账号风控，请尝试其它登录方式。"
internal const val INVALID_COOKIE = "哔哩哔哩登录已失效，请重新登录"
private const val CAPTCHA_FAILURE = "获取验证码失败，请尝试其它登录方式"
private const val DEVICE_CHARS = "0123456789abcdefghijklmnopqrstuvwxyz"
private val random = SecureRandom()

private fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
private fun randomHex(size: Int) = ByteArray(size).also(random::nextBytes).hex()
private fun Int.bcd(): Byte = (((this / 10) shl 4) or (this % 10)).toByte()

internal fun genDeviceId(time: LocalDateTime, randomBytes: (Int) -> ByteArray): String {
    val bytes = randomBytes(16) + byteArrayOf(
        (time.year / 100).bcd(), (time.year % 100).bcd(), time.monthValue.bcd(),
        time.dayOfMonth.bcd(), time.hour.bcd(), time.minute.bcd(), time.second.bcd(),
    ) + randomBytes(8)
    val check = ((bytes.sumOf { it.toInt() and 255 } and 255).toString(16)).padStart(2, '0')
    return bytes.hex() + check
}

private val deviceId by lazy {
    genDeviceId(LocalDateTime.now()) { size -> ByteArray(size).also(random::nextBytes) }
}

internal suspend fun loginBuvid(settings: SettingsRepository?): String {
    if (settings != null) {
        settings.ready.first { it }
        settings.storageError.value?.let { throw LoginFailure(it) }
        val saved = settings.preferences.value.string("buvid")
        if (saved.isNotEmpty()) return saved
    }
    val hex = randomHex(16).uppercase()
    val value = "XY${hex[2]}${hex[12]}${hex[22]}$hex"
    settings?.set("buvid", JsonPrimitive(value))
    return value
}

internal fun JsonObject.dataOrFail(reason: String? = null): JsonObject {
    val code = int("code")
    if (code != 0) {
        val message = string("message", string("msg", "登录失败"))
        throw LoginFailure(if (reason == null) message else "$reason\n($code) $message")
    }
    return this["data"] as? JsonObject ?: throw LoginFailure(reason ?: "登录异常，接口未返回数据：${string("message")}")
}

internal fun JsonObject.required(key: String, message: String = INVALID_IDENTITY) =
    string(key).takeIf { it.isNotBlank() } ?: throw LoginFailure(message)

private fun HttpUrl.parameter(key: String) =
    queryParameter(key)?.takeIf(String::isNotBlank) ?: throw LoginFailure(INVALID_IDENTITY)

private fun String.biliUrl(): HttpUrl = toHttpUrlOrNull()?.takeIf {
    it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
        (it.host == "bilibili.com" || it.host.endsWith(".bilibili.com"))
} ?: throw LoginFailure(INVALID_IDENTITY)

// Login attempts share the transport, never an account's cookies or redirect policy.
internal class LoginRepository(
    private val sessions: SessionRepository,
    repository: BiliRepository,
    private val buvid: String,
    private val attempt: LoginSession,
) {
    private val client = repository.api.httpClient.newBuilder().followRedirects(false).build()
    private val api = BiliApiClient(attempt, client)
    private val headers = mapOf(
        "buvid" to buvid, "env" to "prod", "app-key" to "android_hd",
        "User-Agent" to BiliApiClient.APP_USER_AGENT,
        "x-bili-trace-id" to "11111111111111111111111111111111:1111111111111111:0:0",
        "x-bili-aurora-eid" to "", "x-bili-aurora-zone" to "", "bili-http-engine" to "cronet",
    )
    private val app = mapOf(
        "build" to "2001100", "buvid" to buvid, "local_id" to buvid, "disable_rcmd" to "0",
        "mobi_app" to "android_hd", "platform" to "android",
    )
    private val common = app + mapOf(
        "c_locale" to "zh_CN", "s_locale" to "zh_CN", "channel" to "master",
        "statistics" to """{"appId":5,"platform":3,"version":"2.0.1","abtest":""}""",
    )

    private suspend fun qrRequest(path: String, params: Map<String, String>) =
        api.postEnvelope(path, query = AppSigner.sign(params, System.currentTimeMillis() / 1000))

    suspend fun newQr(): QrTicket {
        val result = qrRequest(BiliEndpoints.getTVCode, mapOf(
            "local_id" to "0", "platform" to "android", "mobi_app" to "android_hd",
        )).dataOrFail()
        val url = result.required("url")
        url.biliUrl()
        return QrTicket(result.required("auth_code"), url)
    }

    suspend fun poll(ticket: QrTicket): JsonObject = qrRequest(
        BiliEndpoints.qrcodePoll, mapOf("local_id" to "0", "auth_code" to ticket.authCode),
    )

    private suspend fun loginFields(password: String? = null): Map<String, String> {
        val webKey = api.getEnvelope(BiliEndpoints.getWebKey).dataOrFail()
        return withContext(Dispatchers.Default) {
            val pem = webKey.required("key").removePrefix("-----BEGIN PUBLIC KEY-----")
                .trim().removeSuffix("-----END PUBLIC KEY-----")
            val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.decode(pem, Base64.DEFAULT)))
            fun encrypt(text: String): String {
                val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
                cipher.init(Cipher.ENCRYPT_MODE, key)
                return Base64.encodeToString(cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
            }
            val nonce = buildString { repeat(16) { append(DEVICE_CHARS[random.nextInt(DEVICE_CHARS.length)]) } }
            common + buildMap {
                put("bili_local_id", deviceId)
                put("device_id", deviceId)
                put("device", "phone")
                put("device_name", "vivo")
                put("device_platform", "Android14vivo")
                put("dt", Uri.encode(encrypt(nonce)))
                if (password != null) {
                    put("password", encrypt(webKey.required("hash") + password))
                    put("permission", "ALL")
                    put("from_pv", "main.homepage.avatar-nologin.all.click")
                    put("from_url", Uri.encode("bilibili://pegasus/promo"))
                } else {
                    put("from_pv", "main.my-information.my-login.0.click")
                    put("from_url", Uri.encode("bilibili://user_center/mine"))
                }
            }
        }
    }

    private suspend fun post(path: String, fields: Map<String, String>) =
        api.postEnvelope(path, fields, appSigned = true, headers = headers)

    suspend fun password(username: String, password: String, proof: Map<String, String>) =
        post(BiliEndpoints.loginByPwdApi, loginFields(password) + ("username" to username) + proof)

    suspend fun sendSms(cid: String, phone: String, proof: Map<String, String>): JsonObject {
        val now = System.currentTimeMillis()
        val sessionId = MessageDigest.getInstance("MD5").digest((buvid + now).toByteArray()).hex()
        return post(BiliEndpoints.appSmsCode, common + mapOf(
            "cid" to cid, "tel" to phone, "login_session_id" to sessionId,
        ) + proof)
    }

    suspend fun sms(cid: String, phone: String, code: String, key: String) =
        post(BiliEndpoints.logInByAppSms, loginFields() + mapOf(
            "cid" to cid, "tel" to phone, "code" to code, "captcha_key" to key,
        )).dataOrFail()

    suspend fun captcha(
        url: String?,
        allowRegistration: Boolean,
        verify: suspend (Captcha) -> CaptchaAnswer,
    ): Map<String, String> {
        val uri = url?.toHttpUrlOrNull()
        var gt = uri?.queryParameter("gee_gt").orEmpty()
        var challenge = uri?.queryParameter("gee_challenge").orEmpty()
        var token = uri?.queryParameter("recaptcha_token").orEmpty()
        if (allowRegistration && (gt.isEmpty() || challenge.isEmpty() || token.isEmpty())) {
            val data = api.postEnvelope(BiliEndpoints.preCapture).dataOrFail(CAPTCHA_FAILURE)
            gt = data.required("gee_gt", CAPTCHA_FAILURE)
            challenge = data.required("gee_challenge", CAPTCHA_FAILURE)
            token = data.required("recaptcha_token", CAPTCHA_FAILURE)
        }
        val valid = Regex("[a-zA-Z0-9_-]{1,256}")
        if (!gt.matches(valid) || !challenge.matches(valid) || token.isBlank()) throw LoginFailure(CAPTCHA_FAILURE)
        val answer = verify(Captcha(gt, challenge))
        return mapOf(
            "gee_challenge" to answer.challenge, "gee_seccode" to answer.seccode,
            "gee_validate" to answer.validate, "recaptcha_token" to token,
        )
    }

    suspend fun phoneCheck(data: JsonObject): PhoneCheck {
        val url = data.required("url").biliUrl()
        if (url.host != "passport.bilibili.com") throw LoginFailure(INVALID_IDENTITY)
        val info = api.getEnvelope(BiliEndpoints.safeCenterGetInfo, mapOf("tmp_code" to url.parameter("tmp_token")))
            .dataOrFail("获取安全验证信息失败，请尝试其它登录方式").obj("account_info")
        if (!info.boolean("tel_verify")) throw LoginFailure("当前账号未支持手机号验证，请尝试其它登录方式")
        return PhoneCheck(url, info.string("hide_tel", "未能获取手机号"))
    }

    suspend fun sendCheck(check: PhoneCheck, proof: Map<String, String>): String {
        val error = "发送短信验证码失败，请尝试其它登录方式"
        return api.postEnvelope(
            BiliEndpoints.safeCenterSmsCode,
            mapOf("disable_rcmd" to "0", "sms_type" to "loginTelCheck", "tmp_code" to check.url.parameter("tmp_token")) + proof,
            appSigned = true, headers = mapOf("Referer" to check.url.toString()),
        ).dataOrFail(error).required("captcha_key", error)
    }

    suspend fun verifyCheck(check: PhoneCheck, code: String, key: String): String {
        val error = "验证短信验证码失败，请尝试其它登录方式"
        return api.postEnvelope(
            BiliEndpoints.safeCenterSmsVerify, mapOf(
                "type" to "loginTelCheck", "code" to code, "tmp_code" to check.url.parameter("tmp_token"),
                "request_id" to check.url.parameter("request_id"), "source" to check.url.parameter("source"),
                "captcha_key" to key,
            ), appSigned = true, headers = mapOf("Referer" to check.url.toString()),
        ).dataOrFail(error).required("code", error)
    }

    suspend fun exchange(code: String) = post(
        BiliEndpoints.oauth2AccessToken, app + mapOf("code" to code, "grant_type" to "authorization_code"),
    ).dataOrFail("登录失败，请尝试其它登录方式")

    suspend fun saveApp(data: JsonObject, qr: Boolean = false): Boolean {
        val token = data["token_info"] as? JsonObject ?: if (qr) data else throw LoginFailure(INVALID_IDENTITY)
        val header = data.obj("cookie_info").array("cookies").joinToString(";") { item ->
            val cookie = item as? JsonObject ?: throw LoginFailure(INVALID_IDENTITY)
            val name = cookie.required("name")
            val value = cookie.string("value")
            if (';' in name || '=' in name || ';' in value) throw LoginFailure(INVALID_IDENTITY)
            "$name=$value"
        }
        token.required("access_token")
        return save(header, token)
    }

    suspend fun save(header: String, token: JsonObject? = null): Boolean {
        val login = sessions.newLoginSession()
        try {
            login.importCookieHeader(header)
        } catch (_: IllegalArgumentException) {
            throw LoginFailure(if (token == null) INVALID_COOKIE else INVALID_IDENTITY)
        }
        val verify = BiliApiClient(login, client)
        val profile = if (token == null) {
            val result = try {
                verify.getEnvelope("/x/member/web/account")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                throw LoginFailure("获取哔哩哔哩用户信息失败，可前往账号管理重试")
            }
            if (result.int("code") != 0) throw LoginFailure(INVALID_COOKIE)
            result.obj("data")
        } else BiliRepository(verify).nav()
        val mid = profile.long("mid")
        if (mid <= 0 || !profile.boolean("isLogin", true)) throw LoginFailure(INVALID_COOKIE)
        val cookies = login.cookieHeader("https://api.bilibili.com/").orEmpty().split("; ")
            .associate { it.substringBefore('=') to it.substringAfter('=') }.toMutableMap()
        if (cookies["SESSDATA"].isNullOrBlank() ||
            cookies["DedeUserID"]?.let { it != mid.toString() } == true ||
            token?.text("mid")?.let { it != mid.toString() } == true
        ) throw LoginFailure(INVALID_IDENTITY)
        cookies["DedeUserID"] = mid.toString()
        cookies.putIfAbsent("buvid3", UUID.randomUUID().toString().uppercase() +
            random.nextInt(100000).toString().padStart(5, '0') + "infoc")
        // A single verified Flutter account with no type entries leaves every existing role intact.
        val account = buildJsonObject {
            put("cookies", buildJsonObject { cookies.forEach { (name, value) -> put(name, value) } })
            token?.text("access_token")?.let { put("accessKey", it) }
            token?.text("refresh_token")?.let { put("refresh", it) }
            put("buvid", buvid)
            put("name", profile.string("uname", "用户 $mid"))
            put("face", profile.string("face"))
        }
        currentCoroutineContext().ensureActive()
        // The verification jar is new; only the original attempt can authorize the write.
        sessions.saveVerifiedLogin(attempt, mid, account)
        return sessions.accountFor(AccountRole.MAIN) == null
    }
}
