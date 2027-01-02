package com.example.piliplus.core.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.JsonReader
import android.util.JsonToken
import android.webkit.CookieManager
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.AppSigner
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

private val Context.piliSessions by preferencesDataStore("pili_sessions")
internal const val PROFILE_CLEANUP_ERROR = "账号资料缓存清理失败"
private const val SESSION_UPDATE_ERROR = "无法保存账号会话更新"

@Serializable
enum class AccountRole(val title: String) {
    MAIN("主账号"), HEARTBEAT("记录观看"), RECOMMEND("推荐"), VIDEO("视频取流"),
}

/** UI-facing account data contains no cookies, refresh tokens or access keys. */
data class Account(
    val id: String,
    val mid: Long,
    val name: String,
    val avatarUrl: String = "",
    val roles: Set<AccountRole> = emptySet(),
    val needsLogin: Boolean = false,
    // Published accounts change identity on credential replacement, even with the same public profile.
    val sessionKey: String = id,
    // A role assignment also ends when switching away and back without replacing credentials.
    val roleKey: String = sessionKey,
    val expiresIn: Long? = null,
    val credentialRevision: Long = 0,
)

/** Binds an explicit import to the accounts and role choices at confirmation. */
data class AccountRoleImportSnapshot internal constructor(
    internal val temporaryRevisions: Map<AccountRole, Long>,
    internal val persistedRevisions: Map<AccountRole, Long>,
    internal val accountRevisions: Map<String, Any>,
    internal val resetGeneration: Any,
) {
    internal val importRevision = Any()
}

@Serializable
internal data class StoredAccount(
    val mid: Long,
    val name: String,
    val avatarUrl: String = "",
    val cookies: List<String>,
    val accessKey: String? = null,
    val refresh: String? = null,
    val buvid: String? = null,
    val needsLogin: Boolean = false,
    val expiresIn: Long? = null,
) {
    val id: String get() = mid.toString()
}

@Serializable
internal data class StoredSessions(
    val accounts: List<StoredAccount> = emptyList(),
    val roles: Map<AccountRole, String?> = AccountRole.entries.associateWith { null },
)

internal fun normalizeAccountBuvid(buvid: String?): String? = buvid?.takeIf { it.isNotBlank() }

internal fun StoredSessions.withAccountBuvid(accountId: String, buvid: String?): StoredSessions {
    require(accounts.any { it.id == accountId }) { "账号不存在" }
    val normalized = normalizeAccountBuvid(buvid)
    return copy(accounts = accounts.map { account ->
        if (account.id == accountId) account.copy(buvid = normalized) else account
    })
}

internal fun temporaryRoleSelection(
    current: Map<AccountRole, String?>,
    accounts: List<StoredAccount>,
    accountId: String?,
    role: AccountRole,
): Map<AccountRole, String?> {
    require(accountId == null || accounts.any { it.id == accountId }) { "账号不存在" }
    return current + (role to accountId)
}

internal fun effectiveRoleId(
    role: AccountRole,
    persisted: Map<AccountRole, String?>,
    temporary: Map<AccountRole, String?>,
): String? = if (role in temporary) temporary[role] else persisted[role]

/** A separate ephemeral jar is mandatory when adding a second account. */
class LoginSession internal constructor(internal val resetGeneration: Any = Any()) : NetworkSession {
    private val lock = Any()
    private var cookies: List<Cookie> = emptyList()
    override val csrf: String? get() = synchronized(lock) { cookies.firstOrNull { it.name == "bili_jct" }?.value }
    override val accessKey: String? = null
    override fun cookieHeader(url: String): String? = synchronized(lock) { headerFor(cookies, url) }
    override fun onCookies(url: String, cookies: List<Cookie>) {
        if (!trustedBiliUrl(url)) return
        synchronized(lock) { this.cookies = mergeCookies(this.cookies, cookies.filter(::trustedCookie)) }
    }

    fun importCookieHeader(header: String) {
        require(header.length <= 65536) { "Cookie 内容过长" }
        val parsed = header.split(';').mapNotNull { piece ->
            val separator = piece.indexOf('=')
            if (separator <= 0) return@mapNotNull null
            val name = piece.substring(0, separator).trim()
            val value = piece.substring(separator + 1).trim()
            if (name.isBlank() || value.isBlank()) return@mapNotNull null
            runCatching { Cookie.Builder().name(name).value(value).domain("bilibili.com").path("/").secure().build() }.getOrNull()
        }
        require(parsed.any { it.name == "SESSDATA" }) { "Cookie 中缺少 SESSDATA" }
        synchronized(lock) { cookies = mergeCookies(cookies, parsed) }
    }

    fun acceptRedirect(url: String) {
        val parsed = url.toHttpUrlOrNull() ?: return
        if (!trustedBiliUrl(url)) return
        val names = listOf("SESSDATA", "bili_jct", "DedeUserID", "DedeUserID__ckMd5")
        val values = names.mapNotNull { name -> parsed.queryParameter(name)?.let { "$name=$it" } }
        if (values.any { it.startsWith("SESSDATA=") }) importCookieHeader(values.joinToString("; "))
    }

    internal fun snapshot(): List<Cookie> = synchronized(lock) { cookies.toList() }
}

private fun List<Cookie>.verifiedMid(id: String): Long {
    val mid = accountMid(id)
    require(mid != null && mid > 0) { "账号 ID 无效" }
    require(any { it.name == "SESSDATA" && it.value.isNotBlank() }) { "账号凭据无效" }
    require(all { it.name != "DedeUserID" || accountMid(it.value) == mid }) {
        "账号 ID 与登录信息不一致"
    }
    return mid
}

/** Encrypted persistence plus independent role assignments from Flutter Accounts. */
class SessionRepository(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val store: DataStore<Preferences> = context.applicationContext.piliSessions,
    private val deviceBuvid: suspend () -> String,
    private val profileCache: LocalDataDao? = null,
) : NetworkSession {
    private val encryptedKey = stringPreferencesKey("encrypted_accounts_v1")
    private val profileDeletesKey = stringPreferencesKey("encrypted_profile_deletes_v1")
    private val legacyAccountsHandledKey = booleanPreferencesKey("legacy_accounts_v1_handled")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val encryption = AccountEncryption()
    private val mutex = Mutex()
    // Serialize role publication with the final history cache commit, never with its network call.
    internal val roleChanges = Mutex()
    private val lock = Any()
    internal class AccountToken {
        val sessionKey = java.util.UUID.randomUUID().toString()
        var credentialRevision = 0L
        var deleted = false
        var deletionRevision = 0L
    }
    private interface AccountBinding : NetworkSession {
        val accountId: String
        val token: AccountToken
        val credentialRevision: Long
    }
    private data class TokenSnapshot(
        val token: AccountToken,
        val deletionRevision: Long,
    )
    private data class CommitSnapshot(
        val state: StoredSessions,
        val loaded: Boolean,
        val tokens: Map<String, TokenSnapshot>,
    )
    private val accountTokens = mutableMapOf<String, AccountToken>()
    // Keep revisions after deletion so a UID added and removed during a slow read stays absent.
    private val accountRevisions = mutableMapOf<String, Any>()
    private var resetGeneration = Any()
    private var visibleMainId: String? = null
    private val temporaryRoles = mutableMapOf<AccountRole, String?>()
    private val temporaryRoleRevisions = AccountRole.entries.associateWithTo(mutableMapOf()) { 0L }
    private val persistedRoleRevisions = AccountRole.entries.associateWithTo(mutableMapOf()) { 0L }
    private var state = StoredSessions()
    private var storageLoaded = false
    // Null means the retirement scope could not be read. No profile cache is safe to use yet.
    @Volatile private var pendingProfileDeletes: Set<String>? = null
    private val initialized = CompletableDeferred<Unit>()
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()
    private val _accounts = MutableStateFlow<List<Account>>(emptyList())
    val accounts: StateFlow<List<Account>> = _accounts.asStateFlow()
    private val _currentAccount = MutableStateFlow<Account?>(null)
    val currentAccount: StateFlow<Account?> = _currentAccount.asStateFlow()
    private val _roleAccounts = MutableStateFlow<Map<AccountRole, Account?>>(AccountRole.entries.associateWith { null })
    val roleAccounts: StateFlow<Map<AccountRole, Account?>> = _roleAccounts.asStateFlow()
    private val _dynamicPageKey = MutableStateFlow(java.util.UUID.randomUUID().toString())
    val dynamicPageKey = _dynamicPageKey.asStateFlow()
    private val _mainLoginRevision = MutableStateFlow(0L)
    val mainLoginRevision = _mainLoginRevision.asStateFlow()
    @Volatile
    var guestMainKey: String = java.util.UUID.randomUUID().toString()
        private set
    private val _storageError = MutableStateFlow<String?>(null)
    val storageError: StateFlow<String?> = _storageError.asStateFlow()
    private val _profileCleanupError = MutableStateFlow<String?>(null)
    val profileCleanupError: StateFlow<String?> = _profileCleanupError.asStateFlow()

    init {
        scope.launch {
            try {
                val persisted = store.data.first()
                pendingProfileDeletes = readProfileDeletes(persisted)
                val encrypted = persisted[encryptedKey]
                val loaded = encrypted?.let { json.decodeFromString<StoredSessions>(encryption.decrypt(it)) } ?: StoredSessions()
                finishProfileDeletes()
                changeRoles {
                    state = loaded
                    accountTokens.clear()
                    loaded.accounts.forEach { accountTokens[it.id] = AccountToken() }
                    visibleMainId = loaded.roles[AccountRole.MAIN]
                    storageLoaded = true
                    publish()
                }
            } catch (cancelled: CancellationException) {
                initialized.completeExceptionally(cancelled)
                throw cancelled
            } catch (_: Exception) {
                // Retain the encrypted file: an invalidated key must not erase accounts.
                _storageError.value = "无法读取账号凭据，请重新登录或导入账号备份"
            } finally {
                if (!initialized.isCompleted) {
                    publishProfileCleanupError()
                    _ready.value = true
                    initialized.complete(Unit)
                }
            }
        }
    }

    suspend fun awaitReady() = initialized.await()
    fun accountFor(role: AccountRole): Account? = roleAccounts.value[role]
    internal fun playbackWriteAccountId(): String? = synchronized(lock) {
        // A missing watch role with stored accounts is incognito, even if MAIN is signed in.
        if (storageLoaded && state.accounts.isEmpty()) "guest"
        else accountFor(AccountRole.HEARTBEAT)?.takeUnless { it.needsLogin }?.id
    }

    fun newLoginSession(): LoginSession = synchronized(lock) { LoginSession(resetGeneration) }

    override val csrf: String? get() = csrfFor("https://api.bilibili.com/")
    override val accessKey: String? get() = accessKeyFor("https://api.bilibili.com/")
    override fun cookieHeader(url: String): String? = bind(url).cookieHeader(url)
    override fun bind(url: String): NetworkSession = synchronized(lock) {
        val role = roleForUrl(url, hasWatchAccount = effectiveRoleIdLocked(AccountRole.HEARTBEAT) != null)
        sessionFor(role)
    }
    override fun csrfFor(url: String): String? = if (trustedBiliUrl(url)) bind(url).csrf else null
    override fun accessKeyFor(url: String): String? = if (trustedBiliUrl(url)) bind(url).accessKey else null
    override suspend fun buvidFor(url: String): String? = bind(url).buvidFor(url)

    override fun onCookies(url: String, cookies: List<Cookie>) {
        bind(url).onCookies(url, cookies)
    }
    override fun onAuthenticationExpired() { markExpired(AccountRole.MAIN) }

    /** Captures the account identity so response cookies cannot cross an account switch. */
    private fun effectiveRoleIdLocked(role: AccountRole): String? =
        effectiveRoleId(role, state.roles, temporaryRoles)

    fun sessionFor(role: AccountRole): NetworkSession = synchronized(lock) {
        bindAccount(state.accounts.firstOrNull { it.id == effectiveRoleIdLocked(role) })
    }

    fun ownsPage(roleKey: String, historyRoleKey: String? = null, dynamicKey: String? = null): Boolean = synchronized(lock) {
        val roles = _roleAccounts.value
        val main = roles[AccountRole.MAIN]?.takeUnless { it.needsLogin }
        (main?.roleKey ?: guestMainKey) == roleKey &&
            (historyRoleKey == null || (roles[AccountRole.HEARTBEAT]?.roleKey ?: roleKey) == historyRoleKey) &&
            (dynamicKey == null || dynamicKey == _dynamicPageKey.value)
    }

    /** Check the page owner and bind the endpoint's credentials in the same role snapshot. */
    fun requestsWhileMain(roleKey: String, historyRoleKey: String? = null, dynamicKey: String? = null): NetworkSession = requestSession { url ->
        synchronized(lock) {
            if (!ownsPage(roleKey, historyRoleKey, dynamicKey)) throw IOException("账号已切换")
            bind(url)
        }
    }

    /** Live chat and its signing requests must use the same role assignment, even after A → B → A. */
    fun requestsWhileRole(role: AccountRole, roleKey: String?): NetworkSession = requestSession {
        fun current() = accountFor(role)?.takeUnless { it.needsLogin }?.roleKey == roleKey
        synchronized(lock) {
            if (!current()) throw IOException("账号已切换")
            bindAccount(state.accounts.firstOrNull { it.id == effectiveRoleIdLocked(role) }, ::current)
        }
    }

    /** Account mutations remain bound to the requested account's lifetime. */
    fun sessionForAccount(accountId: String): NetworkSession = synchronized(lock) {
        bindAccount(state.accounts.firstOrNull { it.id == accountId })
    }

    private val guestSession = object : NetworkSession by AnonymousSession {
        override fun bind(url: String): NetworkSession = this
        override suspend fun buvidFor(url: String): String? =
            if (trustedBiliUrl(url)) deviceBuvid() else null
    }

    /** A cached client may reuse this account ID, but each request pins its own credentials. */
    fun requestsForAccount(accountId: String): NetworkSession = requestSession { sessionForAccount(accountId) }

    private fun requestSession(resolve: (String) -> NetworkSession) = object : NetworkSession by AnonymousSession {
        override fun bind(url: String): NetworkSession = resolve(url)
        override val csrf: String? get() = bind("https://api.bilibili.com/").csrf
        override val accessKey: String? get() = bind("https://api.bilibili.com/").accessKey
        override fun csrfFor(url: String): String? = bind(url).csrfFor(url)
        override fun accessKeyFor(url: String): String? = bind(url).accessKeyFor(url)
        override suspend fun buvidFor(url: String): String? = bind(url).buvidFor(url)
        override fun cookieHeader(url: String): String? = bind(url).cookieHeader(url)
    }

    private fun bindAccount(bound: StoredAccount?, currentRole: () -> Boolean = { true }): NetworkSession {
        if (bound == null || bound.needsLogin) return guestSession
        val id = bound.id
        val generation = accountTokens[id]?.takeUnless { it.deleted } ?: return guestSession
        return object : AccountBinding {
            override val accountId = id
            override val token = generation
            override val credentialRevision = token.credentialRevision
            private val cookies = bound.cookies.mapNotNull(::restoreCookie)
            private fun active() = synchronized(lock) { currentRole() && bindingMatchesLocked(this, null) }
            override val csrf: String?
                get() = if (active()) cookies.firstOrNull { it.name == "bili_jct" }?.value else null
            override val accessKey: String?
                get() = if (active()) bound.accessKey else null
            override fun csrfFor(url: String): String? = csrf.takeIf { trustedBiliUrl(url) }
            override fun accessKeyFor(url: String): String? = accessKey.takeIf { trustedBiliUrl(url) }
            override suspend fun buvidFor(url: String): String? {
                if (!trustedBiliUrl(url) || !active()) return null
                return bound.buvid ?: inheritedBuvid()?.takeIf { active() }
            }
            override fun cookieHeader(url: String): String? =
                if (active()) headerFor(cookies, url) else null
            override fun onCookies(url: String, cookies: List<Cookie>) {
                if (!trustedBiliUrl(url) || !active()) return
                scope.launch {
                    initialized.await()
                    if (!active()) return@launch
                    try {
                        update(expectedAccountId = id, expectedToken = token) { current ->
                            if (!active()) return@update current
                            current.copy(accounts = current.accounts.map { account ->
                                if (account.id != id) account else account.copy(
                                    cookies = mergeCookies(
                                        account.cookies.mapNotNull(::restoreCookie),
                                        cookies.filter(::trustedCookie),
                                    ).map(::encodeCookie),
                                )
                            })
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        _storageError.value = SESSION_UPDATE_ERROR
                    }
                }
            }
            override fun onAuthenticationExpired() { markExpired(id, token, ::active) }
        }
    }

    suspend fun refreshStoredAccounts(client: OkHttpClient, nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 }) {
        initialized.await()
        val accounts = synchronized(lock) {
            state.accounts.mapNotNull { account ->
                // Only the refresh flow can try credentials previously rejected by a normal request.
                val binding = bindAccount(account.copy(needsLogin = false)) as? AccountBinding ?: return@mapNotNull null
                account to binding
            }
        }
        coroutineScope {
            for ((account, binding) in accounts) launch {
                try {
                    refreshAccount(account, binding, client, nowSeconds)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // An unavailable account must not prevent startup or another account's refresh.
                }
            }
        }
    }

    private suspend fun refreshAccount(
        account: StoredAccount, binding: AccountBinding, client: OkHttpClient, now: () -> Long,
    ) {
        val id = account.id
        fun current() = synchronized(lock) { bindingMatchesLocked(binding, null) }
        if (!current()) return
        // Keep response cookies out of the live jar until confirmation. Signed POSTs have an empty body.
        val session = object : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession = this
            override fun cookieHeader(url: String) = binding.cookieHeader(url)
        }
        val api = BiliApiClient(session, client.newBuilder().followRedirects(false).build())
        val params = mutableMapOf("access_key" to account.accessKey)
        fun signed() = AppSigner.sign(params, now())
        fun lifetime(data: JsonObject): Long {
            val seconds = data.getValue("expires_in").jsonPrimitive
            require(!seconds.isString)
            return seconds.content.toLong()
        }
        val expiry = account.expiresIn ?: run {
            val info = api.get(BiliEndpoints.oauthInfo, signed())
            val deadline = Math.addExact(now(), lifetime(info))
            update(refreshBinding = binding) { current ->
                current.copy(accounts = current.accounts.map { if (it.id == id) it.copy(expiresIn = deadline) else it })
            }
            deadline
        }
        if (expiry >= now() + 5 * 86_400 || !current()) return
        params["refresh_token"] = account.refresh
        val result = api.post(BiliEndpoints.refreshToken, query = signed())
        if (result["status"] != JsonPrimitive(0)) return
        val info = result.getValue("token_info").jsonObject
        fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.let {
            require(it.isString && it.content.isNotBlank())
            it.content
        }
        val access = info.text("access_token")
        val refresh = info.text("refresh_token")
        val seconds = lifetime(info)
        val cookies = result.getValue("cookie_info").jsonObject.getValue("cookies").jsonArray.mapNotNull {
            val cookie = it.jsonObject
            when (val name = cookie.text("name")) {
                "SESSDATA", "bili_jct", "DedeUserID", "DedeUserID__ckMd5", "sid" -> backupCookie(name, cookie.text("value"))
                else -> null
            }
        }
        cookies.verifiedMid(id)
        if ("mid" in info) require(accountMid(info.getValue("mid").jsonPrimitive.content) == account.mid)
        params["mid"] = id
        params["session"] = cookies.single { it.name == "SESSDATA" }.value
        if (!current()) return
        api.post(BiliEndpoints.confirmRefresh, query = signed())
        val confirmed = now()
        val received = cookies + backupCookie("b_nut", confirmed.toString())
        update(refreshBinding = binding, confirmedRefresh = true) { current ->
            current.copy(accounts = current.accounts.map {
                if (it.id != id) it else it.copy(
                    accessKey = access, refresh = refresh, expiresIn = Math.addExact(confirmed, seconds),
                    cookies = mergeCookies(it.cookies.mapNotNull(::restoreCookie), received).map(::encodeCookie),
                    needsLogin = false,
                )
            })
        }
    }

    suspend fun completeLogin(login: LoginSession, profile: JsonObject, accessKey: String? = null, refresh: String? = null): Account {
        initialized.await()
        val cookies = login.snapshot()
        val id = (profile["mid"] as? JsonPrimitive)?.contentOrNull
            ?: cookies.firstOrNull { it.name == "DedeUserID" }?.value
            ?: throw IllegalArgumentException("登录响应中缺少用户 ID")
        val mid = cookies.verifiedMid(id)
        val account = StoredAccount(
            mid = mid,
            name = (profile["uname"] as? JsonPrimitive)?.contentOrNull ?: "用户 $mid",
            avatarUrl = (profile["face"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            cookies = cookies.map(::encodeCookie),
            accessKey = accessKey, refresh = refresh,
            buvid = inheritedBuvid(),
        )
        val committed = update(
            recoverUnreadStorage = true,
            renewedAccountIds = setOf(account.id),
            publishMainSelection = true,
            expectedResetGeneration = login.resetGeneration,
        ) { current ->
                val isFirstAccount = current.accounts.isEmpty()
                current.copy(
                    accounts = current.accounts.filterNot { it.mid == mid } + account,
                    roles = if (isFirstAccount) AccountRole.entries.associateWith { account.id }
                    else current.roles + (AccountRole.MAIN to account.id),
                )
        }
        return committed.first { it.id == account.id }
    }

    /** The settings editor never needs an account export or access to cookies. */
    class DeviceIds internal constructor(
        val anonymous: String,
        val accounts: Map<Long, String?>,
        internal val tokens: Map<String, AccountToken>,
    )

    suspend fun deviceIds(): DeviceIds {
        initialized.await()
        val anonymous = deviceBuvid()
        return synchronized(lock) {
            val tokens = accountTokens.filterValues { !it.deleted }
            val values = state.accounts.filter { it.id in tokens }.associate { it.mid to it.buvid }
            DeviceIds(anonymous, values, tokens)
        }
    }

    suspend fun setAccountBuvid(source: DeviceIds, mid: Long, buvid: String) {
        val id = mid.toString()
        val token = source.tokens[id] ?: return
        update(expectedAccountId = id, expectedToken = token) { current ->
            current.withAccountBuvid(id, buvid)
        }
    }

    private suspend fun <T> changeRoles(change: () -> T): T = roleChanges.withLock {
        synchronized(lock, change)
    }

    /** Override a role in memory for the current process without persisting to disk. */
    suspend fun selectTemporarily(accountId: String?, role: AccountRole) {
        changeRoles {
            val updated = temporaryRoleSelection(temporaryRoles, state.accounts, accountId, role)
            temporaryRoleRevisions[role] = temporaryRoleRevisions.getValue(role) + 1
            temporaryRoles.clear()
            temporaryRoles.putAll(updated)
            publishRoles()
        }
    }

    suspend fun select(accountId: String?, role: AccountRole = AccountRole.MAIN) {
        initialized.await()
        update(publishMainSelection = role == AccountRole.MAIN, clearTemporaryRoles = setOf(role)) { current ->
                require(accountId == null || current.accounts.any { it.id == accountId }) { "账号不存在" }
                current.copy(roles = current.roles + (role to accountId))
        }
    }

    suspend fun selectAll(accountId: String?) {
        initialized.await()
        update(publishMainSelection = true, clearTemporaryRoles = AccountRole.entries.toSet()) { current ->
                require(accountId == null || current.accounts.any { it.id == accountId })
                current.copy(roles = AccountRole.entries.associateWith { accountId })
        }
    }

    /** Confirm the complete role draft in one persisted transaction. */
    suspend fun selectRoles(roles: Map<AccountRole, String?>) {
        val selection = roles.toMap()
        initialized.await()
        update(publishMainSelection = true, clearTemporaryRoles = AccountRole.entries.toSet()) { current ->
            require(selection.keys == AccountRole.entries.toSet()) { "请选择完整的账号模式" }
            require(selection.values.all { id -> id == null || current.accounts.any { it.id == id } }) {
                "所选账号已被移除，请重新选择"
            }
            current.copy(roles = selection)
        }
    }

    suspend fun removeAccounts(accountIds: Set<String>) {
        val targets = accountIds.toSet()
        initialized.await()
        removeAccounts(accounts.value.filter { it.id in targets }.associate { it.id to it.sessionKey })
    }

    /** Accounts.deleteAll invalidates the selected accounts before awaiting their deletion. */
    suspend fun removeAccounts(selection: Map<String, String>): Set<String> {
        val selected = selection.toMap()
        initialized.await()
        val targets = changeRoles {
            accountTokens.filter { (id, token) -> token.sessionKey == selected[id] }
                .takeIf { beginRemovalLocked(it.keys) }
        } ?: run {
            retryProfileDeletes()
            return emptySet()
        }
        // Flutter's started deletion Future survives the settings page being popped.
        return withContext(NonCancellable) {
            mutex.withLock {
                // An earlier queued login or import may have replaced only part of this batch.
                val remaining = synchronized(lock) {
                    targets.filter { (id, token) -> accountTokens[id] === token }.keys
                }
                if (remaining.isNotEmpty()) persistRemoval(remaining)
                remaining
            }
        }
    }

    /** Clear all sessions and retire the startup Hive snapshot, including on an empty store. */
    suspend fun resetAccounts() {
        initialized.await()
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            val retired = synchronized(lock) {
                check(storageLoaded) { "账号存储读取失败，请先重新登录或导入有效账号备份" }
                state.accounts.mapTo(mutableSetOf()) { it.id }
            }
            withContext(ioDispatcher + NonCancellable) {
                // About clears Room independently. Its cache transaction may still roll back.
                persistSessions(null, retired)
                changeRoles {
                    resetGeneration = Any()
                    AccountRole.entries.forEach { role -> persistedRoleRevisions[role] = 0L }
                    state = StoredSessions()
                    accountTokens.clear()
                    accountRevisions.clear()
                    temporaryRoles.clear()
                    visibleMainId = null
                    publish()
                }
                _storageError.value = null
                finishProfileDeletes()
            }
        }
    }

    fun isCurrent(binding: NetworkSession, role: AccountRole): Boolean = synchronized(lock) {
        binding is AccountBinding && bindingMatchesLocked(binding, role)
    }

    /** A response can only delete the credential generation used for its request. */
    suspend fun removeBoundAccounts(bindings: Collection<NetworkSession>, role: AccountRole? = null): Set<String> {
        initialized.await()
        // Let an in-progress credential replacement commit before checking its old response.
        return mutex.withLock {
            currentCoroutineContext().ensureActive()
            val targets = changeRoles {
                bindings.filterIsInstance<AccountBinding>()
                    .filter { bindingMatchesLocked(it, role) }
                    .mapTo(mutableSetOf()) { it.accountId }
                    .takeIf { it.isNotEmpty() && beginRemovalLocked(it) }
            } ?: return@withLock emptySet()
            withContext(NonCancellable) { persistRemoval(targets) }
            targets
        }
    }

    private fun bindingMatchesLocked(binding: AccountBinding, role: AccountRole?) =
        isActiveLocked(binding.accountId, binding.token) &&
            binding.token.credentialRevision == binding.credentialRevision &&
            (role == null || effectiveRoleIdLocked(role) == binding.accountId)

    private fun beginRemovalLocked(targets: Set<String>): Boolean {
        check(storageLoaded) { "账号存储读取失败，请先重新登录或导入有效账号备份" }
        if (state.accounts.none { it.id in targets } && state.roles.values.none { it in targets }) return false
        state.accounts.filter { it.id in targets }.forEach { account ->
            accountRevisions[account.id] = Any()
            accountTokens.getOrPut(account.id) { AccountToken() }.apply {
                deleted = true
                deletionRevision++
            }
        }
        AccountRole.entries.filter { state.roles[it] in targets }.forEach { role ->
            persistedRoleRevisions[role] = persistedRoleRevisions.getValue(role) + 1
        }
        temporaryRoles.filterValues { it in targets }.keys.forEach { role ->
            temporaryRoleRevisions[role] = temporaryRoleRevisions.getValue(role) + 1
        }
        state = state.copy(roles = state.roles.mapValues { if (it.value in targets) null else it.value })
        temporaryRoles.entries.removeAll { it.value in targets }
        publishRoles()
        return true
    }

    private suspend fun persistRemoval(targets: Set<String>) = withContext(ioDispatcher) {
        val next = synchronized(lock) {
            state.copy(
                accounts = state.accounts.filterNot { it.id in targets },
                roles = state.roles.mapValues { if (it.value in targets) null else it.value },
            )
        }
        persistSessions(next, targets)
        val previousMain = currentAccount.value
        changeRoles {
            state = withoutDeletedRoles(next, accountTokens)
            accountTokens.keys.retainAll(state.accounts.mapTo(mutableSetOf()) { it.id })
            targets.forEach { accountRevisions[it] = Any() }
            if (visibleMainId in targets) visibleMainId = null
            publish()
        }
        _storageError.value = null
        finishMainLogout(previousMain)
        finishProfileDeletes()
    }

    // Role invalidation precedes the write. Clear the browser only when the visible MAIN logout commits.
    private suspend fun finishMainLogout(previous: Account?) {
        if (previous == null || currentAccount.value != null) return
        try {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                val manager = CookieManager.getInstance()
                suspendCoroutine<Unit> { done -> manager.removeAllCookies { done.resume(Unit) } }
                withContext(ioDispatcher) { manager.flush() }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            _storageError.value = SESSION_UPDATE_ERROR
        }
    }

    private fun readProfileDeletes(prefs: Preferences): Set<String>? = try {
        prefs[profileDeletesKey]?.let {
            json.decodeFromString<Set<String>>(encryption.decrypt(it)).also { ids ->
                require(ids.all { id -> id.toLongOrNull()?.let { it > 0 && it.toString() == id } == true })
            }
        }.orEmpty()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    // Publish the retirement only after the credential change and its cleanup record commit together.
    private suspend fun persistSessions(next: StoredSessions?, retired: Set<String>) {
        val encrypted = next?.let { encryption.encrypt(json.encodeToString(it)) }
        val before = pendingProfileDeletes
        val pending = if (profileCache == null) before else before?.plus(retired)
        store.edit { prefs ->
            if (encrypted == null) {
                prefs.remove(encryptedKey)
                prefs[legacyAccountsHandledKey] = true
            } else prefs[encryptedKey] = encrypted
            if (pending != null && pending != before) {
                prefs[profileDeletesKey] = encryption.encrypt(json.encodeToString(pending))
            }
        }
        pendingProfileDeletes = pending
    }

    internal fun profilePending(id: String) = pendingProfileDeletes?.let { id in it } ?: true
    internal fun hasPendingProfileDeletes() = pendingProfileDeletes?.isNotEmpty() ?: true

    internal suspend fun <T> withProfileCleanupState(action: suspend () -> T): T {
        initialized.await()
        return mutex.withLock { action() }
    }

    internal suspend fun retryProfileDeletes() {
        initialized.await()
        if (hasPendingProfileDeletes()) mutex.withLock {
            if (hasPendingProfileDeletes()) finishProfileDeletes()
        }
    }

    // Only run before startup publication or with the session writer mutex held. A failed
    // acknowledgement must leave the row hidden and prevent a later retry deleting a fresh save.
    private suspend fun finishProfileDeletes() {
        val pending = pendingProfileDeletes
        val cache = profileCache
        if (cache != null && hasPendingProfileDeletes()) {
            val remaining = if (pending == null) {
                // A damaged journal cannot tell us which profile rows have been retired.
                if (tryProfileCleanup { cache.deleteAllProfiles() }) emptySet() else null
            } else pending.filterTo(mutableSetOf()) { id ->
                !tryProfileCleanup { cache.deleteProfiles(setOf(id)) }
            }
            if (remaining != pending) {
                if (tryProfileCleanup {
                    store.edit { prefs ->
                        if (remaining.isNullOrEmpty()) prefs.remove(profileDeletesKey)
                        else prefs[profileDeletesKey] = encryption.encrypt(json.encodeToString(remaining))
                    }
                }) {
                    pendingProfileDeletes = remaining
                }
            }
        }
        publishProfileCleanupError()
    }

    private suspend fun tryProfileCleanup(action: suspend () -> Unit): Boolean = try {
        action()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    private fun publishProfileCleanupError() {
        _profileCleanupError.value = PROFILE_CLEANUP_ERROR.takeIf { hasPendingProfileDeletes() }
    }

    // Flutter's BiliCookieJar.toList and toJson both read only the domain jar at the root path.
    private fun StoredAccount.flutterCookies() = cookies.mapNotNull(::restoreCookie).filter {
        !it.hostOnly && it.domain == "bilibili.com" && it.path == "/"
    }

    fun webViewCookies(role: AccountRole = AccountRole.MAIN): List<String> = synchronized(lock) {
        val id = accountFor(role)?.takeUnless { it.needsLogin }?.id ?: return emptyList()
        state.accounts.firstOrNull { it.id == id }?.flutterCookies().orEmpty().map(Cookie::toString)
    }

    /** Explicit account backup uses the existing Flutter account JSON shape. */
    fun exportAccounts(): String = synchronized(lock) {
        buildJsonObject {
            state.accounts.forEach { account ->
                put(account.id, buildJsonObject {
                    val cookies = account.flutterCookies()
                    cookies.verifiedMid(account.id)
                    put("cookies", JsonObject(cookies.associate { it.name to JsonPrimitive(it.value) }))
                    account.accessKey?.let { put("accessKey", it) }
                    account.refresh?.let { put("refresh", it) }
                    account.expiresIn?.let { put("expires_in", it) }
                    put("buvid", account.buvid)
                    put("type", JsonArray(AccountRole.entries.filter { state.roles[it] == account.id }.map { JsonPrimitive(it.ordinal) }))
                    put("name", account.name)
                    put("face", account.avatarUrl)
                })
            }
        }.toString()
    }

    fun accountRoleImportSnapshot(): AccountRoleImportSnapshot = synchronized(lock) {
        AccountRoleImportSnapshot(temporaryRoleRevisions.toMap(), persistedRoleRevisions.toMap(), accountRevisions.toMap(), resetGeneration)
    }

    fun canRestoreProfile(id: String, snapshot: AccountRoleImportSnapshot, requireImport: Boolean): Boolean = synchronized(lock) {
        val revision = accountRevisions[id]
        snapshot.resetGeneration === resetGeneration &&
            (revision === snapshot.importRevision || (!requireImport && revision === snapshot.accountRevisions[id]))
    }

    /** Join earlier account writes, then release the lock before reading a potentially slow file. */
    suspend fun beginAccountImport(): AccountRoleImportSnapshot {
        val temporary = synchronized(lock) { temporaryRoleRevisions.toMap() }
        return mutex.withLock { accountRoleImportSnapshot().copy(temporaryRevisions = temporary) }
    }

    suspend fun importAccounts(text: String, snapshot: AccountRoleImportSnapshot? = null) {
        val temporary = snapshot?.temporaryRevisions ?: synchronized(lock) { temporaryRoleRevisions.toMap() }
        checkAccountSize(text)
        initialized.await()
        val source = text.removePrefix("\uFEFF")
        val imported = try {
            // JsonObject retains only the last occurrence of a duplicate account, field or cookie.
            JsonReader(source.reader()).use { reader ->
                fun checkKeys(depth: Int) {
                    val keys = mutableSetOf<String>()
                    reader.beginObject()
                    while (reader.hasNext()) {
                        require(keys.add(reader.nextName()))
                        if (depth < 2 && reader.peek() == JsonToken.BEGIN_OBJECT) checkKeys(depth + 1)
                        else reader.skipValue()
                    }
                    reader.endObject()
                }
                checkKeys(0)
            }
            parseAccountBackup(json.parseToJsonElement(source).jsonObject)
        } catch (_: Exception) {
            // Parser diagnostics can contain fragments of a credential.
            throw IllegalArgumentException("账号备份格式错误")
        }
        mutex.withLock {
            // Removal can invalidate a binding before it queues its disk write.
            val (before, now) = synchronized(lock) {
                commitSnapshotLocked(snapshot?.resetGeneration) to accountRoleImportSnapshot()
            }
            val eligible = if (snapshot == null) imported else imported.mapNotNull { (account, roles) ->
                if (snapshot.accountRevisions[account.id] !== now.accountRevisions[account.id]) return@mapNotNull null
                account to roles.filter { snapshot.persistedRevisions[it] == now.persistedRevisions[it] }
            }
            val skipped = eligible.size != imported.size
            if (eligible.isNotEmpty() || !skipped) commitLocked(
                before,
                recoverUnreadStorage = eligible.isNotEmpty(),
                renewedAccountIds = eligible.mapTo(mutableSetOf()) { it.first.id },
                publishMainSelection = eligible.any { AccountRole.MAIN in it.second },
                roleImportSnapshot = snapshot ?: now.copy(temporaryRevisions = temporary),
            ) { current -> current.mergeImportedAccounts(eligible) }
            check(!skipped) { "账号信息已更改，已跳过这些账号" }
        }
    }

    /** A verified login replaces credentials without assigning any roles. */
    suspend fun saveVerifiedLogin(attempt: LoginSession, mid: Long, identity: JsonObject) {
        val account = buildJsonObject { put(mid.toString(), JsonObject(identity - "type")) }
        checkAccountSize(account.toString())
        initialized.await()
        val imported = parseAccountBackup(account)
        update(
            recoverUnreadStorage = true,
            renewedAccountIds = setOf(imported.single().first.id),
            expectedResetGeneration = attempt.resetGeneration,
        ) { it.mergeImportedAccounts(imported) }
    }

    internal suspend fun hasHandledLegacyAccounts(): Boolean = store.data.first()[legacyAccountsHandledKey] == true

    internal suspend fun rememberLegacyAccounts() {
        mutex.withLock { store.edit { it[legacyAccountsHandledKey] = true } }
    }

    /** Import the original Hive snapshot once, even if the external completion marker is lost. */
    internal suspend fun importLegacyAccounts(data: LegacyHiveImportResult, buvid: String?) {
        initialized.await()
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            if (hasHandledLegacyAccounts()) return
            check(data.issues.isEmpty())
            val existing = synchronized(lock) {
                check(storageLoaded) { "账号存储读取失败，请先重新登录或导入有效账号备份" }
                _accounts.value
            }
            val missing = data.missingAccounts(existing, buvid)
            val merged = if (missing.isEmpty()) null else {
                checkAccountSize(missing.toString())
                synchronized(lock) { state }.mergeImportedAccounts(parseAccountBackup(missing))
            }
            currentCoroutineContext().ensureActive()
            withContext(ioDispatcher + NonCancellable) {
                var committed: StoredSessions? = null
                store.edit { prefs ->
                    if (prefs[legacyAccountsHandledKey] == true) return@edit
                    if (merged != null) prefs[encryptedKey] = encryption.encrypt(json.encodeToString(merged))
                    prefs[legacyAccountsHandledKey] = true
                    committed = merged
                }
                committed?.let { next ->
                    changeRoles {
                        // An ordinary deletion can invalidate existing roles while the commit runs.
                        val firstImport = state.accounts.isEmpty()
                        next.accounts.forEach { account ->
                            accountTokens.getOrPut(account.id) {
                                accountRevisions[account.id] = Any()
                                AccountToken()
                            }
                        }
                        state = withoutDeletedRoles(next, accountTokens)
                        if (firstImport) visibleMainId = state.roles[AccountRole.MAIN]
                        publish()
                    }
                    _storageError.value = null
                    finishProfileDeletes()
                }
            }
        }
    }

    private fun checkAccountSize(text: String) {
        require(text.toByteArray(Charsets.UTF_8).size <= JsonBackup.MAX_BYTES) { "账号文件过大" }
    }

    private fun parseAccountBackup(root: JsonObject): List<Pair<StoredAccount, List<AccountRole>>> {
        val ids = mutableSetOf<Long>()
        return root.map { (id, element) ->
            val source = element.jsonObject
            fun text(key: String): String? {
                val value = source[key]?.jsonPrimitive ?: return null
                require(value == JsonNull || value.isString)
                return value.contentOrNull
            }
            val cookieMap = source["cookies"]?.jsonObject ?: throw IllegalArgumentException("账号缺少 cookies")
            val cookies = cookieMap.map { (name, value) ->
                require(value.jsonPrimitive.isString)
                backupCookie(name, value.jsonPrimitive.content)
            }
            val mid = cookies.verifiedMid(id)
            require(ids.add(mid))
            val roleList = when (val types = source["type"]) {
                null, JsonNull -> emptyList()
                is JsonArray -> types.map {
                    require(!it.jsonPrimitive.isString)
                    AccountRole.entries[it.jsonPrimitive.content.toInt()]
                }
                else -> throw IllegalArgumentException("账号类型格式错误")
            }
            val expiresIn = source["expires_in"]?.takeUnless { it == JsonNull }?.jsonPrimitive?.let {
                require(!it.isString)
                it.content.toLong()
            }
            StoredAccount(
                mid, text("name") ?: "用户 $mid", text("face").orEmpty(), cookies.map(::encodeCookie),
                text("accessKey"), text("refresh"), text("buvid"), expiresIn = expiresIn,
            ) to roleList
        }
    }

    // A damaged settings store must not block recovery of valid credentials.
    private suspend fun inheritedBuvid(): String? = try {
        deviceBuvid()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun StoredSessions.mergeImportedAccounts(imported: List<Pair<StoredAccount, List<AccountRole>>>): StoredSessions {
        // Resolve missing IDs in account write order, before opening the encrypted store's edit.
        val inherited = if (imported.any { it.first.buvid == null }) inheritedBuvid() else null
        val restored = imported.map { (account, _) ->
            if (account.buvid == null) account.copy(buvid = inherited) else account
        }
        val accounts = (accounts + restored).associateBy { it.id }.values.toList()
        val roles = roles.toMutableMap()
        imported.forEach { (account, types) -> types.forEach { roles[it] = account.id } }
        return StoredSessions(accounts, roles)
    }

    private fun markExpired(role: AccountRole) {
        val identity = synchronized(lock) {
            val id = state.roles[role] ?: return@synchronized null
            val token = accountTokens[id] ?: return@synchronized null
            (id to token).takeIf { isActiveLocked(id, token) }
        }
        identity?.let { (id, token) -> markExpired(id, token) }
    }

    private fun markExpired(id: String, token: AccountToken, currentRole: () -> Boolean = { true }) {
        if (!currentRole() || !isActive(id, token)) return
        scope.launch {
            initialized.await()
            if (!isActive(id, token)) return@launch
            try {
                update(expectedAccountId = id, expectedToken = token) { current ->
                    if (!currentRole()) return@update current
                    current.copy(accounts = current.accounts.map {
                        if (it.id == id) it.copy(needsLogin = true) else it
                    })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _storageError.value = "无法保存账号登录状态"
            }
        }
    }

    private fun publish(refreshMainLogin: Boolean = false) {
        val publicAccounts = state.accounts.map { account ->
            Account(
                account.id, account.mid, account.name, account.avatarUrl,
                AccountRole.entries.filterTo(mutableSetOf()) { state.roles[it] == account.id },
                account.needsLogin,
                accountTokens.getValue(account.id).sessionKey,
                expiresIn = account.expiresIn,
                credentialRevision = accountTokens.getValue(account.id).credentialRevision,
            )
        }
        _accounts.value = publicAccounts
        publishRoles(refreshMainLogin)
        val visibleId = visibleMainId
        val retained = _currentAccount.value
        _currentAccount.value = if (visibleId != null &&
            accountTokens[visibleId]?.deleted == true && retained?.id == visibleId) {
            // LoginUtils.onLogoutMain runs only after account deletion succeeds.
            retained
        } else {
            publicAccounts.firstOrNull { it.id == visibleId }
        }
    }

    private fun publishRoles(refreshMainLogin: Boolean = false) {
        val previous = _roleAccounts.value
        val next = AccountRole.entries.associateWith { role ->
            val id = effectiveRoleIdLocked(role)
            if (id == null || accountTokens[id]?.deleted != false) null
            else _accounts.value.firstOrNull { it.id == id }?.let { account ->
                val same = previous[role]?.takeIf {
                    it.sessionKey == account.sessionKey && it.needsLogin == account.needsLogin
                }
                account.copy(roleKey = same?.roleKey ?: java.util.UUID.randomUUID().toString())
            }
        }
        if (previous[AccountRole.MAIN]?.needsLogin == false && next[AccountRole.MAIN]?.needsLogin != false) {
            guestMainKey = java.util.UUID.randomUUID().toString()
        }
        // A return to incognito has no account roleKey, but must still retire the previous page.
        if (previous[AccountRole.MAIN]?.roleKey != next[AccountRole.MAIN]?.roleKey ||
            previous[AccountRole.HEARTBEAT]?.roleKey != next[AccountRole.HEARTBEAT]?.roleKey ||
            previous[AccountRole.RECOMMEND]?.roleKey != next[AccountRole.RECOMMEND]?.roleKey) {
            _dynamicPageKey.value = java.util.UUID.randomUUID().toString()
        }
        _roleAccounts.value = next
        // Flutter reruns main login after explicit JSON import, but not a manual watch-only switch.
        if (previous[AccountRole.MAIN]?.roleKey != next[AccountRole.MAIN]?.roleKey ||
            (refreshMainLogin && next[AccountRole.MAIN]?.needsLogin == false)) {
            _mainLoginRevision.value++
        }
    }

    private fun commitSnapshotLocked(expectedResetGeneration: Any?): CommitSnapshot {
        check(expectedResetGeneration == null || expectedResetGeneration === resetGeneration) {
            "账号数据已重置，请重新登录"
        }
        return CommitSnapshot(state, storageLoaded, accountTokens.mapValues { (_, token) ->
            TokenSnapshot(token, token.deletionRevision)
        })
    }

    private suspend fun update(
        recoverUnreadStorage: Boolean = false,
        renewedAccountIds: Set<String> = emptySet(),
        publishMainSelection: Boolean = false,
        clearTemporaryRoles: Set<AccountRole> = emptySet(),
        expectedAccountId: String? = null,
        expectedToken: AccountToken? = null,
        refreshBinding: AccountBinding? = null,
        confirmedRefresh: Boolean = false,
        expectedResetGeneration: Any? = null,
        transform: suspend (StoredSessions) -> StoredSessions,
    ): List<Account> = mutex.withLock {
        val snapshot = synchronized(lock) {
            if (refreshBinding != null && !bindingMatchesLocked(refreshBinding, null)) return@withLock _accounts.value
            if (expectedToken != null &&
                (expectedAccountId == null || !isActiveLocked(expectedAccountId, expectedToken))) {
                return@withLock _accounts.value
            }
            commitSnapshotLocked(expectedResetGeneration)
        }
        commitLocked(snapshot, recoverUnreadStorage, renewedAccountIds, publishMainSelection,
            clearTemporaryRoles = clearTemporaryRoles, changedAccountId = refreshBinding?.accountId ?: expectedAccountId,
            confirmedRefresh = confirmedRefresh, transform = transform)
    }

    private suspend fun commitLocked(
        snapshot: CommitSnapshot,
        recoverUnreadStorage: Boolean = false,
        renewedAccountIds: Set<String> = emptySet(),
        publishMainSelection: Boolean = false,
        clearTemporaryRoles: Set<AccountRole> = emptySet(),
        roleImportSnapshot: AccountRoleImportSnapshot? = null,
        changedAccountId: String? = null,
        confirmedRefresh: Boolean = false,
        transform: suspend (StoredSessions) -> StoredSessions,
    ): List<Account> {
        currentCoroutineContext().ensureActive()
        val refreshMainLogin = roleImportSnapshot != null
        val clearTemporaryRolesAfterImport = if (refreshMainLogin) setOf(AccountRole.HEARTBEAT) else emptySet()
        require(snapshot.loaded || recoverUnreadStorage) {
            "账号存储读取失败，请先重新登录或导入有效账号备份"
        }
        val next = transform(snapshot.state)
        val proposedTokens = next.accounts.associate { account ->
            val previous = snapshot.tokens[account.id]
            // Replacing credentials invalidates in-flight responses even when the UID is unchanged.
            account.id to if (previous == null || account.id in renewedAccountIds) {
                AccountToken()
            } else {
                previous.token
            }
        }
        val hasFreshToken = proposedTokens.any { (id, token) -> snapshot.tokens[id]?.token !== token }
        val visibleBefore = currentAccount.value
        if (snapshot.loaded && next == snapshot.state && !hasFreshToken) {
            if (publishMainSelection || refreshMainLogin || clearTemporaryRoles.isNotEmpty() ||
                clearTemporaryRolesAfterImport.isNotEmpty()) {
                if (hasPendingProfileDeletes()) finishProfileDeletes()
                changeRoles {
                    clearTemporaryRoles.forEach { role ->
                        temporaryRoles.remove(role)
                        persistedRoleRevisions[role] = persistedRoleRevisions.getValue(role) + 1
                    }
                    clearTemporaryRolesAfterImport.forEach { role ->
                        val roleSnapshot = roleImportSnapshot ?: return@forEach
                        if (temporaryRoleRevisions.getValue(role) == roleSnapshot.temporaryRevisions.getValue(role) &&
                            persistedRoleRevisions.getValue(role) == roleSnapshot.persistedRevisions.getValue(role)) {
                            temporaryRoles.remove(role)
                        }
                    }
                    if (publishMainSelection && !mainProposalWasInvalidatedLocked(next, snapshot.tokens)) {
                        visibleMainId = state.roles[AccountRole.MAIN]
                    }
                    publish(refreshMainLogin)
                }
                finishMainLogout(visibleBefore)
            }
            return _accounts.value
        }
        currentCoroutineContext().ensureActive()
        // Finish a started commit even if its screen goes away.
        return withContext(ioDispatcher + NonCancellable) {
            val persisted = synchronized(lock) {
                withoutDeletedRoles(next, resolveTokensLocked(next, snapshot.tokens, proposedTokens))
            }
            val previousMain = snapshot.state.roles[AccountRole.MAIN]
            val logout = publishMainSelection && next.roles[AccountRole.MAIN] == null
            persistSessions(persisted, if (logout) setOfNotNull(previousMain) else emptySet())
            val committed = changeRoles {
                val mainInvalidated = mainProposalWasInvalidatedLocked(next, snapshot.tokens)
                val committedTokens = resolveTokensLocked(next, snapshot.tokens, proposedTokens)
                val nextState = withoutDeletedRoles(next, committedTokens)
                val clearImportedOverrides = clearTemporaryRolesAfterImport.filterTo(mutableSetOf()) { role ->
                    val roleSnapshot = roleImportSnapshot ?: return@filterTo false
                    temporaryRoleRevisions.getValue(role) == roleSnapshot.temporaryRevisions.getValue(role) &&
                        persistedRoleRevisions.getValue(role) == roleSnapshot.persistedRevisions.getValue(role)
                }
                (AccountRole.entries.filterTo(mutableSetOf()) { state.roles[it] != nextState.roles[it] } + clearTemporaryRoles)
                    .forEach { role ->
                    persistedRoleRevisions[role] = persistedRoleRevisions.getValue(role) + 1
                }
                // Retire in-flight credential callbacks without changing the owner of open pages.
                if (confirmedRefresh && changedAccountId != null) {
                    committedTokens[changedAccountId]?.let { it.credentialRevision++ }
                }
                state = nextState
                clearTemporaryRoles.forEach(temporaryRoles::remove)
                clearImportedOverrides.forEach(temporaryRoles::remove)
                accountTokens.clear()
                accountTokens.putAll(committedTokens)
                renewedAccountIds.forEach { id ->
                    if (committedTokens[id]?.deleted == false) accountRevisions[id] = roleImportSnapshot?.importRevision ?: Any()
                }
                if (changedAccountId != null) accountRevisions[changedAccountId] = Any()
                storageLoaded = true
                if (publishMainSelection && !mainInvalidated) {
                    visibleMainId = state.roles[AccountRole.MAIN]
                }
                publish(refreshMainLogin)
                _accounts.value
            }
            _storageError.value = null
            finishMainLogout(visibleBefore)
            finishProfileDeletes()
            committed
        }
    }

    private fun isActiveLocked(id: String, token: AccountToken): Boolean =
        accountTokens[id] === token && !token.deleted

    private fun isActive(id: String, token: AccountToken): Boolean = synchronized(lock) {
        isActiveLocked(id, token)
    }

    private fun resolveTokensLocked(
        next: StoredSessions,
        captured: Map<String, TokenSnapshot>,
        proposed: Map<String, AccountToken>,
    ): Map<String, AccountToken> = next.accounts.associate { account ->
        val previous = captured[account.id]
        val current = accountTokens[account.id]
        val token = if (previous != null &&
            (current !== previous.token || current?.deletionRevision != previous.deletionRevision)) {
            current ?: previous.token
        } else {
            proposed.getValue(account.id)
        }
        account.id to token
    }

    private fun mainProposalWasInvalidatedLocked(
        next: StoredSessions,
        captured: Map<String, TokenSnapshot>,
    ): Boolean {
        val id = next.roles[AccountRole.MAIN] ?: return false
        val previous = captured[id] ?: return false
        val current = accountTokens[id]
        return current !== previous.token || current?.deletionRevision != previous.deletionRevision
    }

    private fun withoutDeletedRoles(
        sessions: StoredSessions,
        tokens: Map<String, AccountToken>,
    ): StoredSessions = sessions.copy(
        roles = sessions.roles.mapValues { (_, id) ->
            id?.takeIf { tokens[it]?.deleted == false }
        },
    )

}

private fun trustedBiliUrl(url: String): Boolean = url.toHttpUrlOrNull()?.let {
    it.isHttps && (it.host == "bilibili.com" || it.host.endsWith(".bilibili.com"))
} == true

private fun trustedCookie(cookie: Cookie): Boolean = cookie.domain == "bilibili.com" || cookie.domain.endsWith(".bilibili.com")

private fun headerFor(cookies: List<Cookie>, url: String): String? {
    val parsed = url.toHttpUrlOrNull() ?: return null
    if (!trustedBiliUrl(url)) return null
    return cookies.filter { it.expiresAt > System.currentTimeMillis() && it.matches(parsed) }
        .sortedByDescending { it.path.length }.joinToString("; ") { "${it.name}=${it.value}" }.ifBlank { null }
}

private fun mergeCookies(existing: List<Cookie>, received: List<Cookie>): List<Cookie> =
    (existing + received).associateBy { "${it.name}|${it.domain}|${it.path}" }.values
        .filter { it.expiresAt > System.currentTimeMillis() }

private fun restoreCookie(value: String): Cookie? {
    if (value.startsWith("{")) return runCatching {
        val data = Json.parseToJsonElement(value).jsonObject
        val builder = Cookie.Builder().name(data.getValue("name").jsonPrimitive.content)
            .value(data.getValue("value").jsonPrimitive.content).path(data.getValue("path").jsonPrimitive.content)
        val domain = data.getValue("domain").jsonPrimitive.content
        if (data.getValue("hostOnly").jsonPrimitive.booleanOrNull == true) builder.hostOnlyDomain(domain) else builder.domain(domain)
        if (data.getValue("secure").jsonPrimitive.booleanOrNull == true) builder.secure()
        if (data.getValue("httpOnly").jsonPrimitive.booleanOrNull == true) builder.httpOnly()
        if (data.getValue("persistent").jsonPrimitive.booleanOrNull == true) builder.expiresAt(data.getValue("expiresAt").jsonPrimitive.longOrNull ?: 0)
        builder.build().takeIf(::trustedCookie)
    }.getOrNull()
    val domain = Regex("(?:^|;\\s*)domain=([^;]+)", RegexOption.IGNORE_CASE).find(value)?.groupValues?.get(1)?.trim()?.trimStart('.') ?: "bilibili.com"
    return "https://$domain/".toHttpUrlOrNull()?.let { Cookie.parse(it, value) }?.takeIf(::trustedCookie)
}

private fun encodeCookie(cookie: Cookie): String = buildJsonObject {
    put("name", cookie.name); put("value", cookie.value); put("domain", cookie.domain); put("path", cookie.path)
    put("secure", cookie.secure); put("httpOnly", cookie.httpOnly); put("hostOnly", cookie.hostOnly)
    put("persistent", cookie.persistent); put("expiresAt", cookie.expiresAt)
}.toString()

/** Accounts are encrypted at rest using a non-exportable Android Keystore key. */
private class AccountEncryption {
    private val alias = "piliplus.accounts.aes.v1"
    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }
    fun decrypt(encrypted: String): String {
        val bytes = Base64.decode(encrypted, Base64.NO_WRAP)
        require(bytes.size > 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
    }
}
