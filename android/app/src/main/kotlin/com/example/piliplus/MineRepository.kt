package com.example.piliplus

import com.example.piliplus.core.data.Account
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.LocalHistoryRepository.BoundProfile
import com.example.piliplus.core.data.ThemeMode
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.core.network.array
import com.example.piliplus.core.network.boolean
import com.example.piliplus.core.network.long
import com.example.piliplus.core.network.resolveEpisode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal data class MineAccounts(
    val main: Account?,
    val heartbeat: Account?,
    val hasAccounts: Boolean,
) {
    val historyRoleKey get() = (heartbeat ?: main)?.roleKey
    val anonymous get() = hasAccounts && heartbeat == null

    fun owns(tab: MineTab, current: MineAccounts) = main != null && main.roleKey == current.main?.roleKey &&
        (tab != MineTab.HISTORY || historyRoleKey == current.historyRoleKey)
}

internal fun mineAccounts(roles: Map<AccountRole, Account?>, hasAccounts: Boolean) = MineAccounts(
    roles[AccountRole.MAIN]?.takeUnless { it.needsLogin },
    roles[AccountRole.HEARTBEAT]?.takeUnless { it.needsLogin },
    hasAccounts,
)

internal class MineRepository(private val graph: AppGraph) {
    private val sessions = graph.sessions
    private val api = graph.api
    private val bili = graph.repository
    val preferences = graph.settings.preferences
    val accounts = combine(sessions.roleAccounts, sessions.accounts) { roles, available ->
        mineAccounts(roles, available.isNotEmpty())
    }.distinctUntilChanged()

    fun current() = mineAccounts(sessions.roleAccounts.value, sessions.accounts.value.isNotEmpty())

    suspend fun theme(mode: ThemeMode) = graph.settings.set("themeMode", JsonPrimitive(mode.ordinal))

    suspend fun heartbeat(anonymous: Boolean) {
        sessions.select(if (anonymous) null else current().main?.id, AccountRole.HEARTBEAT)
    }

    fun temporaryHeartbeat() {
        sessions.selectTemporarily(null, AccountRole.HEARTBEAT)
    }

    fun bindProfile(main: Account) = graph.history.bindProfile(main.mid).takeIf { it.roleKey == main.roleKey }

    suspend fun cachedProfile(owner: BoundProfile): MineProfile? = try {
        owner.read()?.let {
            Json.decodeFromString<MineProfile>(it).takeIf { profile -> profile.mid == owner.mid }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    suspend fun profile(owner: BoundProfile): MineProfile? {
        val binding = owner.session
        if (!owner.isCurrent()) return null
        val data = try {
            BiliApiClient(session = binding, client = api.httpClient).get(BiliEndpoints.userInfo)
        } catch (failure: ApiException) {
            if (!owner.isCurrent()) return null
            if (failure.message == "账号未登录") {
                sessions.removeBoundAccounts(listOf(binding), AccountRole.MAIN)
            }
            throw failure
        }
        if (!owner.isCurrent()) return null
        if (data["isLogin"] == JsonPrimitive(false)) {
            sessions.removeBoundAccounts(listOf(binding), AccountRole.MAIN)
            return null
        }
        check(data.boolean("isLogin") && data.long("mid") == owner.mid) { "用户信息异常" }
        return data.mineProfile()
    }

    private val identities = MutableSharedFlow<Pair<BoundProfile, MineProfile>>()
    val identityChanges = identities.asSharedFlow()

    fun profileEditorRepository(owner: BoundProfile): BiliRepository {
        val session = object : NetworkSession by owner.session {
            override fun bind(url: String): NetworkSession {
                check(owner.isCurrent()) { "账号已切换" }
                return owner.session.bind(url)
            }
        }
        return BiliRepository(BiliApiClient(session, api.httpClient))
    }

    fun bindProfileEditor(owner: BoundProfile): suspend (Long, String, String) -> Unit {
        return edit@{ mid, name, face ->
            if (owner.mid != mid || !owner.isCurrent()) return@edit
            val updated = cachedProfile(owner)?.copy(name = name, face = face) ?: MineProfile(mid, name, face)
            if (!owner.isCurrent()) return@edit
            identities.emit(owner to updated)
            cache(owner, updated)
        }
    }

    suspend fun cache(owner: BoundProfile, profile: MineProfile) {
        if (profile.mid == owner.mid) owner.save(Json.encodeToString(profile))
    }

    suspend fun stats() = bili.ownerStats().mineStats()

    suspend fun section(accounts: MineAccounts, tab: MineTab, previous: MineSection): MineSection {
        val main = requireNotNull(accounts.main)
        val data = when (tab) {
            MineTab.FAVORITE -> bili.favoriteFolders(main.mid, previous.page)
            MineTab.SUB -> bili.subscribedFolders(main.mid, previous.page)
            MineTab.LATER -> api.get(BiliEndpoints.seeYouLater, mapOf(
                "pn" to previous.page, "ps" to 20, "viewed" to 0, "key" to "", "asc" to false,
                "need_split" to true, "web_location" to 333.881,
            ), wbi = true)
            MineTab.HISTORY -> bili.history(previous.max, previous.viewAt)
        }
        return data.minePage(tab, previous)
    }

    suspend fun resolve(target: MineTarget): MineTarget? {
        if (target.route != "video") return target
        val args = target.args
        if ("seasonId" in args || "epId" in args) {
            val data = api.get(
                if (args["videoType"] == "pugv") BiliEndpoints.pugvInfo else BiliEndpoints.pgcInfo,
                mapOf("season_id" to args["seasonId"], "ep_id" to args["epId"]),
            )
            return data.mineEpisode(args)
        }
        if ("cid" in args) return target
        val pages = try {
            api.get(BiliEndpoints.ab2c, mapOf("aid" to args["aid"], "bvid" to args["bvid"])).array("items")
        } catch (error: ApiException) {
            error("ab2c error: ${error.message}")
        }
        val index = (args["p"]?.toIntOrNull() ?: 1) - 1
        val page = (pages.getOrNull(index) ?: pages.firstOrNull()) as? JsonObject ?: return null
        val cid = page.long("cid").takeIf { it > 0 } ?: return null
        return target.copy(args = (args - "p") + ("cid" to cid.toString()))
    }
}

internal fun JsonObject.mineEpisode(args: Map<String, String>) = MineTarget("video", resolveEpisode(args))
