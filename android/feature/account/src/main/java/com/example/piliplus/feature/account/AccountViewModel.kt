package com.example.piliplus.feature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.LoginSession
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

data class LoginUiState(
    val loading: Boolean = false,
    val qrUrl: String? = null,
    val message: String? = null,
    val error: String? = null,
    val signedIn: Boolean = false,
)

class AccountViewModel(
    private val sessions: SessionRepository,
    private val repository: BiliRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(LoginUiState())
    val state = _state.asStateFlow()
    private var polling: Job? = null

    fun generateQr() {
        cancelPolling()
        _state.value = LoginUiState(message = "二维码登录暂不可用，请使用 Cookie 或网页登录。")
    }

    fun loginCookie(cookieHeader: String) {
        cancelPolling()
        _state.value = LoginUiState(loading = true)
        polling = viewModelScope.launch {
            try {
                val pending = sessions.newLoginSession()
                pending.importCookieHeader(cookieHeader)
                finishLogin(pending, BiliRepository(BiliApiClient(session = pending)))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { _state.value = LoginUiState(error = error.message ?: "Cookie 登录失败") }
        }
    }

    private suspend fun finishLogin(pending: LoginSession, api: BiliRepository, accessKey: String? = null, refresh: String? = null) {
        val profile = api.nav()
        if ((profile["isLogin"] as? JsonPrimitive)?.content == "false") throw IllegalStateException("账号会话无效，请重新登录")
        val account = sessions.completeLogin(pending, profile, accessKey, refresh)
        _state.value = LoginUiState(message = "已登录 ${account.name}", signedIn = true)
    }

    fun select(accountId: String?, role: AccountRole = AccountRole.MAIN) = viewModelScope.launch {
        try { sessions.select(accountId, role) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { _state.value = _state.value.copy(error = error.message ?: "切换账号失败") }
    }
    fun selectAll(accountId: String?) = viewModelScope.launch {
        try { sessions.selectAll(accountId) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { _state.value = _state.value.copy(error = error.message ?: "切换账号失败") }
    }
    fun logout(accountId: String): Job {
        if (sessions.accountFor(AccountRole.MAIN)?.id == accountId) cancelPolling()
        return viewModelScope.launch {
            try { sessions.logout(accountId) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { _state.value = _state.value.copy(error = error.message ?: "退出账号失败") }
        }
    }
    fun logoutCurrent(accountId: String): Deferred<Boolean> {
        val pendingLogin = polling
        cancelPolling()
        _state.value = LoginUiState(loading = true)
        return viewModelScope.async {
            try {
                pendingLogin?.join()
                sessions.awaitReady()
                val boundRepository = BiliRepository(BiliApiClient(
                    session = sessions.sessionForAccount(accountId),
                    client = repository.api.httpClient,
                ))
                val remoteSucceeded = try {
                    boundRepository.logout()
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                sessions.logout(accountId)
                _state.value = LoginUiState(message = if (remoteSucceeded) "已退出账号" else "已移除本机账号，服务端退出请求未完成")
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _state.value = LoginUiState(error = error.message ?: "退出账号失败")
                false
            }
        }
    }
    fun importAccounts(text: String) = viewModelScope.launch {
        try { sessions.importAccounts(text); _state.value = LoginUiState(message = "已导入账号") }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { _state.value = LoginUiState(error = error.message ?: "账号导入失败") }
    }
    fun cancelPolling() {
        val pending = polling ?: return
        polling = null
        pending.cancel()
        if (_state.value.loading) _state.value = _state.value.copy(loading = false)
    }
    override fun onCleared() { cancelPolling() }
}

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
