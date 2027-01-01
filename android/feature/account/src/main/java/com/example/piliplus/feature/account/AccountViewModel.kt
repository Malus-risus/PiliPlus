package com.example.piliplus.feature.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.Account
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.JsonBackup
import com.example.piliplus.core.data.LoginSession
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

data class LoginUiState(
    val loading: Boolean = false,
    val qrUrl: String? = null,
    val message: String? = null,
    val error: String? = null,
    val signedIn: Boolean = false,
    val successfulLogins: Int = 0,
)

enum class AccountDialogAction { SWITCH, LOGOUT }

data class AccountRoleDraft(
    val roles: Map<AccountRole, String?>,
    val quick: Boolean,
)

data class AccountActionState(
    val action: AccountDialogAction? = null,
    val roleDraft: AccountRoleDraft? = null,
    val logoutAccounts: List<Account> = emptyList(),
    val logoutTargets: Map<String, String> = emptyMap(),
    val logoutConfirmation: Boolean = false,
    val loading: Boolean = false,
    val remoteLoading: Boolean = false,
    val error: String? = null,
) {
    val logoutSelection: Set<String> get() = logoutTargets.keys
}

class AccountViewModel(
    private val sessions: SessionRepository,
    private val repository: BiliRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(LoginUiState())
    val state = _state.asStateFlow()
    private val _actions = MutableStateFlow(AccountActionState())
    val actions = _actions.asStateFlow()
    private var polling: Job? = null
    private var mutation: Job? = null
    private var successfulLogins = 0

    private val _cookieDraft = MutableStateFlow("")
    internal val cookieDraft = _cookieDraft.asStateFlow()

    internal fun editCookie(text: String) {
        _cookieDraft.value = text.filterNot(Char::isWhitespace)
    }

    fun loginCookie(cookieHeader: String) {
        if (_state.value.loading || _actions.value.loading || mutation?.isActive == true) return
        cancelPolling()
        _state.value = LoginUiState(loading = true)
        val pending = sessions.newLoginSession()
        polling = viewModelScope.launch {
            try {
                pending.importCookieHeader(cookieHeader)
                finishLogin(pending, BiliRepository(BiliApiClient(session = pending, client = repository.api.httpClient)))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { _state.value = LoginUiState(error = error.message ?: "Cookie 登录失败") }
        }
    }

    private suspend fun finishLogin(pending: LoginSession, api: BiliRepository, accessKey: String? = null, refresh: String? = null) {
        val profile = api.nav()
        if ((profile["isLogin"] as? JsonPrimitive)?.content == "false") throw IllegalStateException("账号会话无效，请重新登录")
        val account = sessions.completeLogin(pending, profile, accessKey, refresh)
        _actions.value = AccountActionState()
        _cookieDraft.value = ""
        _state.value = LoginUiState(message = "已登录 ${account.name}", signedIn = true, successfulLogins = ++successfulLogins)
    }

    fun openAction(action: AccountDialogAction) {
        if (_actions.value.action == action) return
        if (_state.value.loading || _actions.value.loading || mutation?.isActive == true) return
        val roles = AccountRole.entries.associateWith { sessions.accountFor(it)?.id }
        _actions.value = AccountActionState(
            action = action,
            roleDraft = if (action == AccountDialogAction.SWITCH) AccountRoleDraft(
                roles = roles,
                quick = roles.values.distinct().size == 1,
            ) else null,
            // A same-UID login must not replace an option in an already open logout dialog.
            logoutAccounts = if (action == AccountDialogAction.LOGOUT) sessions.accounts.value else emptyList(),
        )
    }

    fun toggleRoleDetail() {
        val current = _actions.value
        val draft = current.roleDraft ?: return
        if (!current.loading) _actions.value = current.copy(roleDraft = draft.copy(quick = !draft.quick), error = null)
    }

    fun selectRoleDraft(accountId: String?, role: AccountRole = AccountRole.MAIN) {
        val current = _actions.value
        val draft = current.roleDraft ?: return
        if (current.loading) return
        val selected = if (draft.quick) AccountRole.entries.associateWith { accountId }
            else draft.roles + (role to accountId)
        _actions.value = current.copy(roleDraft = draft.copy(roles = selected), error = null)
    }

    fun dismissAction() {
        if (!_actions.value.loading) _actions.value = AccountActionState()
    }

    fun confirmRoles(): Job? {
        val current = _actions.value
        val draft = current.roleDraft ?: return null
        if (current.loading || mutation?.isActive == true) return null
        val selection = if (draft.quick) AccountRole.entries.associateWith { draft.roles[AccountRole.MAIN] }
            else draft.roles.toMap()
        val pendingLogin = polling
        cancelPolling()
        _actions.value = current.copy(loading = true, error = null)
        return viewModelScope.launch {
            try {
                pendingLogin?.join()
                sessions.selectRoles(selection)
                _actions.value = AccountActionState()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _actions.value = _actions.value.copy(error = error.message ?: "切换账号失败")
            } finally {
                _actions.value = _actions.value.copy(loading = false)
            }
        }.also { mutation = it }
    }

    fun toggleLogoutAccount(accountId: String) {
        val current = _actions.value
        if (current.action != AccountDialogAction.LOGOUT || current.loading || current.logoutConfirmation) return
        val selected = if (accountId in current.logoutSelection) current.logoutTargets - accountId else {
            val account = current.logoutAccounts.firstOrNull { it.id == accountId } ?: return
            current.logoutTargets + (accountId to account.sessionKey)
        }
        _actions.value = current.copy(logoutTargets = selected, error = null)
    }

    fun confirmLogoutSelection() {
        val current = _actions.value
        if (current.action == AccountDialogAction.LOGOUT && !current.loading && current.logoutSelection.isNotEmpty()) {
            _actions.value = current.copy(logoutConfirmation = true, error = null)
        }
    }

    /** Remote failures never enter the local removal transaction. */
    fun logoutSelected(
        remote: Boolean,
        onNotice: (String) -> Unit = {},
        onRemoteLoading: (Boolean) -> Unit = {},
    ): Job? {
        val current = _actions.value
        if (current.action != AccountDialogAction.LOGOUT || !current.logoutConfirmation || current.loading || mutation?.isActive == true) return null
        val selected = current.logoutSelection
        if (selected.isEmpty()) return null
        val pendingLogin = polling
        cancelPolling()
        _actions.value = if (remote) current.copy(loading = true, error = null) else AccountActionState()
        return viewModelScope.launch {
            try {
                pendingLogin?.join()
                sessions.awaitReady()
                if (!remote) {
                    _state.value = _state.value.copy(message = null, error = null)
                    val removed = sessions.removeAccounts(current.logoutTargets)
                    require(removed == selected) { "所选账号已被移除，请重新选择" }
                    return@launch
                }
                val bindings = selected.associateWith(sessions::sessionForAccount)
                val existing = sessions.accounts.value.associateBy { it.id }
                require(current.logoutTargets.all { (id, key) -> existing[id]?.sessionKey == key }) {
                    "所选账号已被移除，请重新选择"
                }
                val succeededBindings = coroutineScope {
                    _actions.value = _actions.value.copy(remoteLoading = true)
                    try {
                        onRemoteLoading(true)
                        bindings.filterKeys { existing[it]?.needsLogin == false }.map { (id, binding) ->
                            val api = BiliRepository(BiliApiClient(session = binding, client = repository.api.httpClient))
                            async {
                                try { api.logout(); id to binding }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: Exception) { null }
                            }
                        }.mapNotNull { it.await() }.toMap()
                    } finally {
                        _actions.value = _actions.value.copy(remoteLoading = false)
                        onRemoteLoading(false)
                    }
                }
                val removed = if (succeededBindings.isEmpty()) emptySet() else {
                    _state.value = _state.value.copy(message = null, error = null)
                    sessions.removeBoundAccounts(succeededBindings.values)
                }
                val failed = selected - removed
                val notice = when {
                    failed.isEmpty() -> null
                    removed.isEmpty() -> "所选账号均退出登录失败"
                    else -> "账号 ${failed.joinToString(",")} 退出登录失败"
                }
                // Flutter dismisses on any successful removal. Never retry a replacement login.
                val remaining = sessions.accounts.value.associateBy { it.id }
                val retry = current.logoutTargets.filter { (id, key) -> remaining[id]?.sessionKey == key }
                _actions.value = if (removed.isNotEmpty() || retry.isEmpty()) AccountActionState()
                    else current.copy(logoutTargets = retry, loading = true, error = null)
                notice?.let(onNotice)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = error.message ?: "退出账号失败，本机账号已保留"
                _actions.value = AccountActionState(error = message)
                onNotice(message)
            } finally {
                _actions.value = _actions.value.copy(loading = false, remoteLoading = false)
            }
        }.also { mutation = it }
    }

    fun importAccounts(open: () -> InputStream?): Job? {
        if (_actions.value.loading || mutation?.isActive == true || _state.value.loading) return null
        _state.value = LoginUiState(loading = true)
        return viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val snapshot = sessions.beginAccountImport()
                val text = withContext(Dispatchers.IO) {
                    open()?.use { JsonBackup.readText(it) } ?: error("无法读取所选文件")
                }
                sessions.importAccounts(text, snapshot)
                _state.value = LoginUiState(message = "已导入账号")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { _state.value = LoginUiState(error = error.message ?: "账号导入失败") }
            finally { _state.value = _state.value.copy(loading = false) }
        }.also { mutation = it }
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
