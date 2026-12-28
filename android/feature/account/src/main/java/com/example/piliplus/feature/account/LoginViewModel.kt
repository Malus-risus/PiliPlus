package com.example.piliplus.feature.account

import android.content.ContentResolver
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.LoginSession
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.int
import com.example.piliplus.core.network.obj
import com.example.piliplus.core.network.string
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

internal data class LoginState(
    val busy: Boolean = false,
    val cooldown: Int = 0,
    val captcha: Captcha? = null,
    val checkPhone: String? = null,
    val qr: LoginQr? = null,
    val remaining: Int = 180,
    val status: String = "",
    val qrError: String? = null,
    val saving: String? = null,
    val chooseRoles: Boolean = false,
    val done: Boolean = false,
    val cookieNotice: Boolean = false,
)

internal class LoginViewModel(
    private val sessions: SessionRepository,
    private val repository: BiliRepository,
    private val settings: SettingsRepository,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) : ViewModel() {
    private val mutable = MutableStateFlow(LoginState())
    val state = mutable.asStateFlow()
    private val messages = Channel<String>(Channel.BUFFERED)
    val notices = messages.receiveAsFlow()
    private var request: Job? = null
    private var challenge: CompletableDeferred<CaptchaAnswer>? = null
    private var check: PhoneCheck? = null
    private var checkKey = ""
    private var checkApi: LoginRepository? = null
    private var smsKey = ""
    private var sentAt = 0L
    private var smsApi: LoginRepository? = null
    private var cooldown: Job? = null
    private var qrVisible = false
    private var ticket: QrTicket? = null
    private var qrApi: LoginRepository? = null
    private var expiresAt = 0L
    private var qrTimer: Job? = null
    private var poll: Job? = null

    private suspend fun attempt(session: LoginSession): LoginRepository {
        val id = try {
            settings.deviceBuvid()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IllegalStateException) {
            settings.storageError.value?.let { throw LoginFailure(it) }
            throw error
        }
        return LoginRepository(sessions, repository, id, session)
    }

    private fun startLogin(block: suspend (LoginRepository) -> Unit) {
        // The first device-id read may suspend across a full reset.
        val session = sessions.newLoginSession()
        submit { block(attempt(session)) }
    }

    private fun notice(text: String) {
        messages.trySend(text)
    }

    private fun submit(block: suspend () -> Unit) {
        if (mutable.value.busy || mutable.value.done) return
        mutable.value = mutable.value.copy(busy = true)
        request = viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: LoginFailure) {
                notice(failure.notice)
            } catch (_: Exception) {
                notice("登录失败，请尝试其它登录方式")
            } finally {
                mutable.value = mutable.value.copy(busy = false, captcha = null)
            }
        }
    }

    private suspend fun verify(captcha: Captcha): CaptchaAnswer {
        val result = CompletableDeferred<CaptchaAnswer>()
        challenge = result
        mutable.value = mutable.value.copy(captcha = captcha)
        try {
            return result.await().also { notice("验证成功") }
        } finally {
            mutable.value = mutable.value.copy(captcha = null)
            challenge = null
        }
    }

    fun captchaResult(captcha: Captcha, answer: CaptchaAnswer?, failed: Boolean = false) {
        if (mutable.value.captcha !== captcha) return
        val pending = challenge ?: return
        when {
            failed -> pending.completeExceptionally(LoginFailure("加载验证码失败，请稍后重试或使用扫码登录"))
            answer == null -> pending.cancel()
            answer.challenge.isBlank() || answer.validate.isBlank() || answer.seccode.isBlank() ->
                pending.completeExceptionally(LoginFailure("验证结果不完整，请重试"))
            else -> pending.complete(answer)
        }
    }

    fun password(username: String, password: String) {
        if (username.isEmpty() || password.isEmpty()) return notice("用户名或密码不能为空")
        startLogin { api ->
            var result = api.password(username, password, emptyMap())
            while (result.int("code") == -105) {
                val proof = api.captcha(result.obj("data").text("url"), false, ::verify)
                result = api.password(username, password, proof)
            }
            val data = result.dataOrFail()
            if (data.int("status") == 2) {
                notice(data.string("message"))
                val info = api.phoneCheck(data)
                check = info
                checkApi = api
                checkKey = ""
                mutable.value = mutable.value.copy(checkPhone = info.phone)
            } else {
                notice("正在保存身份信息")
                finish(api.saveApp(data))
            }
        }
    }

    fun sendCheck() {
        val info = check ?: return
        val api = checkApi ?: return
        submit {
            val proof = api.captcha(null, true, ::verify)
            checkKey = api.sendCheck(info, proof)
            notice("短信验证码已发送，请查收")
        }
    }

    fun verifyCheck(code: String) {
        if (code.isEmpty()) return notice("请输入短信验证码")
        val info = check ?: return
        val api = checkApi ?: return
        submit {
            val grant = api.verifyCheck(info, code, checkKey)
            notice("验证成功，正在登录")
            val result = api.exchange(grant)
            notice("正在保存身份信息")
            finish(api.saveApp(result))
        }
    }

    fun dismissCheck() {
        if (mutable.value.busy) request?.cancel()
        check = null
        checkApi = null
        checkKey = ""
        mutable.value = mutable.value.copy(checkPhone = null)
    }

    fun sendSms(cid: String, phone: String) {
        if (phone.isEmpty()) return notice("手机号不能为空")
        if (mutable.value.cooldown > 0) return
        startLogin { api ->
            var result = api.sendSms(cid, phone, emptyMap())
            while (result.int("code") == -105 ||
                result.int("code") == 0 && result.obj("data").text("recaptcha_url") != ""
            ) {
                val proof = api.captcha(result.obj("data").text("recaptcha_url"), true, ::verify)
                result = api.sendSms(cid, phone, proof)
            }
            smsKey = result.dataOrFail().required("captcha_key", "获取验证码失败，请尝试其它登录方式")
            smsApi = api
            sentAt = now()
            notice("发送成功")
            cooldown?.cancel()
            cooldown = viewModelScope.launch {
                do {
                    val left = (60 - (now() - sentAt) / 1000).coerceAtLeast(0).toInt()
                    mutable.value = mutable.value.copy(cooldown = left)
                    if (left == 0) break
                    delay(1000)
                } while (true)
            }
        }
    }

    fun sms(cid: String, phone: String, code: String) {
        if (phone.isEmpty()) return notice("手机号不能为空")
        val api = smsApi ?: return notice("请先点击获取验证码")
        if (code.isEmpty()) return notice("验证码不能为空")
        if (now() - sentAt > 300_000) return notice("验证码已过期，请重新获取")
        submit { finish(api.saveApp(api.sms(cid, phone, code, smsKey))) }
    }

    fun cookie(header: String) {
        if (header.isEmpty()) return notice("cookie不能为空")
        startLogin { api -> finish(api.save(header), cookie = true) }
    }

    private fun finish(chooseRoles: Boolean, cookie: Boolean = false) {
        stopQr()
        cooldown?.cancel()
        check = null
        checkApi = null
        checkKey = ""
        smsKey = ""
        smsApi = null
        mutable.value = LoginState(done = true, chooseRoles = chooseRoles, cookieNotice = cookie && chooseRoles)
    }

    fun qrVisibility(visible: Boolean) {
        qrVisible = visible
        if (!visible) {
            qrTimer?.cancel()
            poll?.cancel()
        } else if (!mutable.value.done) {
            if (ticket == null || expiresAt <= now()) generateQr() else {
                qrTimer?.cancel()
                mutable.value = mutable.value.copy(remaining = qrSecondsLeft())
                startTimer()
            }
        }
    }

    private fun stopQr() {
        qrTimer?.cancel()
        poll?.cancel()
        ticket = null
        qrApi = null
    }

    fun generateQr() {
        if (mutable.value.busy || mutable.value.done) return
        stopQr()
        mutable.value = mutable.value.copy(qr = null, remaining = 180, qrError = null, status = "")
        val session = sessions.newLoginSession()
        qrTimer = viewModelScope.launch {
            try {
                val api = attempt(session)
                val code = api.newQr()
                val image = loginQr(code)
                qrApi = api
                ticket = code
                expiresAt = now() + 180_000
                mutable.value = mutable.value.copy(qr = image)
                startTimer()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutable.value = mutable.value.copy(qrError = (error as? LoginFailure)?.notice ?: "获取二维码失败")
            }
        }
    }

    private fun qrSecondsLeft(): Int = ((expiresAt - now() + 999) / 1000).coerceIn(0, 180).toInt()

    private fun startTimer() {
        val code = ticket ?: return
        val api = qrApi ?: return
        qrTimer = viewModelScope.launch {
            while (qrVisible && ticket === code) {
                delay(1000)
                if (!qrVisible || ticket !== code) break
                val left = qrSecondsLeft()
                mutable.value = mutable.value.copy(remaining = left)
                if (left == 0) {
                    poll?.cancel()
                    mutable.value = mutable.value.copy(status = "二维码已过期，请刷新")
                    break
                }
                if (mutable.value.busy || poll?.isActive == true) continue
                poll = viewModelScope.launch polling@{
                    try {
                        val response = api.poll(code)
                        if (!qrVisible || code !== ticket || now() >= expiresAt || mutable.value.busy) return@polling
                        when (response.int("code")) {
                            0 -> {
                                qrTimer?.cancel()
                                expiresAt = 0
                                mutable.value = mutable.value.copy(status = "扫码成功")
                                submit { finish(api.saveApp(response.dataOrFail(), qr = true)) }
                            }
                            86038 -> {
                                qrTimer?.cancel()
                                expiresAt = 0
                                mutable.value = mutable.value.copy(remaining = 0, status = "二维码已过期，请刷新")
                            }
                            else -> mutable.value = mutable.value.copy(status = response.string("message"))
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        mutable.value = mutable.value.copy(status = "网络请求失败")
                    }
                }
            }
        }
    }

    fun saveQr(resolver: ContentResolver) {
        val qr = mutable.value.qr ?: return
        if (mutable.value.saving != null) return
        viewModelScope.launch {
            mutable.value = mutable.value.copy(saving = "正在生成截图")
            try {
                val png = qr.png()
                mutable.value = mutable.value.copy(saving = "正在保存")
                qr.save(resolver, png)
                notice(" 已保存 ")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice("保存失败")
            } finally {
                mutable.value = mutable.value.copy(saving = null)
            }
        }
    }

    fun close() {
        stopQr()
        cooldown?.cancel()
        request?.cancel()
        challenge?.cancel()
        check = null
        checkApi = null
        checkKey = ""
        smsKey = ""
        smsApi = null
        mutable.value = LoginState()
    }
}
