package com.example.piliplus

import android.app.Application
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.LegacyHiveMigrationCoordinator
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.PiliDynamicColors
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.browse.BrowseHomeTab
import com.example.piliplus.feature.player.PlaybackPosition
import com.example.piliplus.feature.player.PlaybackProgressStore
import com.example.piliplus.feature.player.VideoDanmakuRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class PiliPlusApplication : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _graph = MutableStateFlow<AppGraph?>(null)
    val graph: StateFlow<AppGraph?> = _graph.asStateFlow()
    private val _startupError = MutableStateFlow<String?>(null)
    val startupError: StateFlow<String?> = _startupError.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        initialize()
    }

    fun initialize() {
        if (_graph.value != null) return
        scope.launch {
            try {
                _startupError.value = null
                val created = AppGraph(this@PiliPlusApplication, scope)
                LegacyHiveMigrationCoordinator(
                    this@PiliPlusApplication,
                    created.settings,
                    created.sessions,
                    created.history,
                ).migrate()
                created.settings.initializeDynamicColor(this@PiliPlusApplication)
                launch(start = CoroutineStart.UNDISPATCHED) {
                    created.sessions.refreshStoredAccounts(created.api.httpClient)
                }
                created.observeHistoryPause()
                _graph.value = created
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                _startupError.value = "无法初始化本地数据，请重试"
            }
        }
    }
}

internal suspend fun SettingsRepository.initializeDynamicColor(app: Application) {
    if (preferences.value.dynamicColor && !PiliDynamicColors.initialize(app)) {
        disableUnavailableDynamicColor()
    }
}

class AppGraph(
    context: Application,
    val operationScope: CoroutineScope,
    val settings: SettingsRepository = SettingsRepository(context, operationScope),
    val database: PiliDatabase = PiliDatabase.create(context),
    val sessions: SessionRepository = SessionRepository(context, operationScope, deviceBuvid = settings::deviceBuvid,
        profileCache = database.localDataDao()),
    val api: BiliApiClient = BiliApiClient(sessions),
) {
    // First read after startup data is ready. Activity recreation is not an app restart.
    internal val launchNavigation by lazy {
        LaunchNavigation(settings.preferences.value, context.resources.configuration.smallestScreenWidthDp >= 600)
    }
    val videoDanmaku = VideoDanmakuRepository(settings, sessions)
    val history = LocalHistoryRepository(database, sessions, settings)
    internal fun apiForAccount(id: String?) =
        BiliApiClient(id?.let(sessions::requestsForAccount) ?: AnonymousSession, api.httpClient)
    internal fun apiWhileRole(role: AccountRole, key: String?) =
        BiliApiClient(sessions.requestsWhileRole(role, key), api.httpClient)

    val repository = BiliRepository(api, bindReplyHistory = history::bindReplyHistory, operationScope = operationScope,
        heartbeatApi = { historyReportApi(api, it) })
    internal fun apiWhileMain(roleKey: String, historyRoleKey: String? = null, dynamicKey: String? = null) =
        BiliApiClient(sessions.requestsWhileMain(roleKey, historyRoleKey, dynamicKey), api.httpClient)
    internal fun replyRepository(roleKey: String, dynamicKey: String? = null) =
        BiliRepository(apiWhileMain(roleKey, dynamicKey = dynamicKey), bindReplyHistory = history::bindReplyHistory)

    internal fun observeHistoryPause() {
        val startup = sessions.mainLoginRevision.value
        operationScope.launch {
            sessions.mainLoginRevision.collectLatest { revision ->
                val login = revision != startup
                val roles = sessions.roleAccounts.value
                val main = roles[AccountRole.MAIN]?.takeUnless { it.needsLogin }?.roleKey
                if (login && main == null) return@collectLatest
                try {
                    val watch = roles[AccountRole.HEARTBEAT]?.roleKey ?: main ?: return@collectLatest
                    val client = apiWhileMain(main ?: sessions.guestMainKey, watch.takeUnless { login })
                    if (login) BiliRepository(client).nav()
                    history.syncHistoryPause(client)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A failed background lookup leaves the last successful cache value intact.
                }
            }
        }
    }

    private fun historyReportApi(client: BiliApiClient, endpoint: String): BiliApiClient? {
        if (settings.preferences.value.bool("historyPause")) return null
        val bound = client.boundTo(endpoint)
        return bound.takeIf { sessions.isCurrent(it.session, AccountRole.HEARTBEAT) }
    }

    internal fun articleHistoryApi(page: BiliRepository) = historyReportApi(page.api, BiliEndpoints.historyReport)

    internal val mine = MineRepository(this)
    val progress = object : PlaybackProgressStore {
        override fun bind(): PlaybackProgressStore {
            val bound = history.bindPlaybackProgress()
            return object : PlaybackProgressStore {
                override suspend fun read(bvid: String, cid: Long): Long? =
                    bound.read(bvid, cid)?.positionMs
                override suspend fun write(progress: PlaybackPosition) {
                    bound.save(progress.bvid, progress.cid, progress.positionMs,
                        progress.durationMs, progress.title, progress.cover)
                }
            }
        }
        override suspend fun read(bvid: String, cid: Long): Long? = bind().read(bvid, cid)
        override suspend fun write(progress: PlaybackPosition) = bind().write(progress)
    }
}

internal class LaunchNavigation(preferences: AppPreferences, tablet: Boolean) {
    val dynamicsWaterfallFlow = preferences.bool("dynamicsWaterfallFlow", preferences.bool("horizontalScreen", tablet))
    val dynamicCardWidth = preferences.double("smallCardWidth", 240.0).toFloat()
    val rootIds = preferences.navigationTabs
    val homeIds = preferences.homeTabs
    val homeTabs = homeIds.map { BrowseHomeTab.entries[it] }
    val initialRootId = initialRootTabId(rootIds, preferences.defaultHomePage)
    val hasHome = RootTab.HOME.id in rootIds
}
