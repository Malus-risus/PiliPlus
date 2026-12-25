package com.example.piliplus

import com.example.piliplus.core.data.Account
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.ThemeMode
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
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
    val historyId get() = heartbeat?.id ?: main?.id
    val anonymous get() = hasAccounts && heartbeat == null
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

    suspend fun cachedProfile(mid: Long): MineProfile? = try {
        graph.history.cache("userInfoCache:$mid")?.let {
            Json.decodeFromString<MineProfile>(it).takeIf { profile -> profile.mid == mid }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    suspend fun profile(account: Account): MineProfile? {
        val data = try {
            bili.nav()
        } catch (failure: ApiException) {
            if (failure.message == "账号未登录" && sessions.accountFor(AccountRole.MAIN)?.id == account.id) {
                sessions.logout(account.id)
            }
            throw failure
        }
        if (current().main?.id != account.id) return null
        if (data["isLogin"] == JsonPrimitive(false)) {
            sessions.logout(account.id)
            return null
        }
        check(data.boolean("isLogin") && data.long("mid") == account.mid) { "用户信息异常" }
        return data.mineProfile()
    }

    private val identities = MutableSharedFlow<MineProfile>()
    val identityChanges = identities.asSharedFlow()

    suspend fun updateIdentity(mid: Long, name: String, face: String) {
        if (mid != current().main?.mid) return
        val updated = cachedProfile(mid)?.copy(name = name, face = face) ?: MineProfile(mid, name, face)
        identities.emit(updated)
        cache(updated)
    }

    suspend fun cache(profile: MineProfile) {
        if (profile.mid == current().main?.mid) {
            graph.history.putCache(
                "userInfoCache:${profile.mid}", Json.encodeToString(profile), Long.MAX_VALUE / 2,
            )
        }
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
            MineTab.HISTORY -> {
                // The cursor endpoint defaults to MAIN. Accounts.history prefers the watch account.
                val id = accounts.historyId
                val reader = if (id == null || id == main.id) bili else {
                    BiliRepository(BiliApiClient(sessions.sessionForAccount(id), api.httpClient))
                }
                reader.history(previous.max, previous.viewAt)
            }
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
