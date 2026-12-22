package com.example.piliplus

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.media3.common.util.UnstableApi
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.savedstate.serialization.SavedStateConfiguration
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.ThemeMode
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.RootFeedbackHost
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.feature.account.AccountScreen
import com.example.piliplus.feature.browse.BrowseRoutes
import com.example.piliplus.feature.browse.BrowseScreen
import com.example.piliplus.feature.download.DownloadScreen
import com.example.piliplus.feature.player.AudioScreen
import com.example.piliplus.feature.player.LiveRoomScreen
import com.example.piliplus.feature.player.PlayerPreferences
import com.example.piliplus.feature.player.VideoScreen
import com.example.piliplus.feature.settings.SettingsScreen
import com.example.piliplus.feature.settings.WebDavScreen
import com.example.piliplus.feature.settings.WebDavViewModel
import com.example.piliplus.feature.tools.DeepLinkParser
import com.example.piliplus.feature.tools.ToolsScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

class MainActivity : ComponentActivity() {
    private val incomingRoute = MutableStateFlow<AppRoute?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) incomingRoute.value = routeFromIntent(intent)
        val piliApplication = application as PiliPlusApplication
        setContent {
            val graph by piliApplication.graph.collectAsStateWithLifecycle()
            val error by piliApplication.startupError.collectAsStateWithLifecycle()
            val appGraph = graph
            if (appGraph == null) {
                PiliPlusTheme { StartupScreen(error, piliApplication::initialize) }
            } else {
                val preferences by appGraph.settings.preferences.collectAsStateWithLifecycle()
                val settingsReady by appGraph.settings.ready.collectAsStateWithLifecycle()
                val sessionsReady by appGraph.sessions.ready.collectAsStateWithLifecycle()
                val requestedRoute by incomingRoute.collectAsStateWithLifecycle()
                val dark = when (preferences.themeMode) {
                    ThemeMode.LIGHT -> false
                    ThemeMode.DARK -> true
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                }
                PiliPlusTheme(
                    darkTheme = dark,
                    dynamicColor = preferences.dynamicColor,
                    customColor = preferences.customColor,
                    pureBlack = preferences.pureBlack,
                    textScale = preferences.textScale,
                    fontWeightIndex = preferences.fontWeight,
                ) {
                    if (!settingsReady || !sessionsReady) {
                        StartupScreen(null, piliApplication::initialize)
                    } else {
                        PiliPlusApp(appGraph, preferences, requestedRoute) { instanceId ->
                            if (incomingRoute.value?.instanceId == instanceId) incomingRoute.value = null
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingRoute.value = routeFromIntent(intent)
    }
}

/** Keep link parsing pure and deliver each external intent once to the active saved stack. */
internal fun routeFromIntent(intent: Intent?): AppRoute? {
    if (intent == null) return null
    val uri = intent.data
    if (uri?.scheme == "piliplus") {
        val arguments = uri.queryParameterNames.associateWith { uri.getQueryParameter(it).orEmpty() }
        return AppRoute(canonicalRoute(uri.host.orEmpty()), arguments)
    }
    if (intent.action == "com.example.piliplus.SHORTCUT" && uri?.host in setOf("search", "download")) {
        return AppRoute(uri?.host.orEmpty())
    }
    val shared = if (intent.action == Intent.ACTION_SEND) {
        intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.clipData?.getItemAt(0)?.text?.toString()
    } else uri?.toString()
    if (shared.isNullOrBlank()) return null
    val target = DeepLinkParser.parseSharedText(shared)
    return target?.let { AppRoute(canonicalRoute(it.route), it.arguments) }
        ?: AppRoute("unavailable", mapOf("reason" to "无法识别此链接"))
}

private data class MainRootDestination(val route: String, val label: String, val tag: String, val icon: ImageVector)
private val rootTabs = listOf(
    MainRootDestination("home", "首页", "nav-home", Icons.Default.Home),
    MainRootDestination("dynamic", "动态", "nav-dynamics", Icons.Default.People),
    MainRootDestination("profile", "我的", "nav-profile", Icons.Default.AccountCircle),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PiliPlusApp(
    graph: AppGraph,
    preferences: AppPreferences,
    incoming: AppRoute?,
    onIntentConsumed: (String) -> Unit,
) {
    val feedback = rememberRootFeedbackState()
    LaunchedEffect(feedback) {
        WebDavViewModel.notices.collect(feedback::showNotice)
    }
    val configuration = remember {
        SavedStateConfiguration {
            serializersModule = SerializersModule {
                polymorphic(NavKey::class) { subclass(AppRoute::class, AppRoute.serializer()) }
            }
        }
    }
    val initialRoutes = remember { rootTabs.map { AppRoute(it.route) } }
    val stacks = listOf(
        rememberNavBackStack(configuration, initialRoutes[0]),
        rememberNavBackStack(configuration, initialRoutes[1]),
        rememberNavBackStack(configuration, initialRoutes[2]),
    )
    var selectedTab by rememberSaveable { mutableIntStateOf(preferences.defaultHomePage.coerceIn(rootTabs.indices)) }
    val backStack = stacks[selectedTab]
    val atRoot = backStack.size == 1
    val back: () -> Unit = {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
        else if (selectedTab != 0) selectedTab = 0
    }
    val navigate: (String, Map<String, String>) -> Unit = { name, arguments ->
        val canonical = canonicalRoute(name)
        val tab = rootTabs.indexOfFirst { it.route == canonical }
        when {
            canonical == "back" -> back()
            tab >= 0 && arguments.isEmpty() -> selectedTab = tab
            else -> backStack.add(AppRoute(canonical, arguments))
        }
    }
    LaunchedEffect(incoming?.instanceId) {
        incoming?.let { route ->
            val tab = rootTabs.indexOfFirst { it.route == route.name }
            if (tab >= 0 && route.arguments.isEmpty()) selectedTab = tab else stacks[selectedTab].add(route)
            onIntentConsumed(route.instanceId)
        }
    }
    BackHandler(atRoot && selectedTab != 0) { selectedTab = 0 }

    // Decorate every stack while it remains in composition. Changing tabs must not dispose
    // the entries of an inactive stack as if those entries had been popped.
    val entries = stacks.mapIndexed { index, stack ->
        key(rootTabs[index].route) {
        rememberDecoratedNavEntries(
            backStack = stack,
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
                rememberViewModelStoreNavEntryDecorator<NavKey>(),
            ),
            entryProvider = entryProvider<NavKey> {
                entry<AppRoute> { route ->
                    val root = stack.firstOrNull() == route
                    AppDestination(route, graph, preferences, navigate, back, root, rootTabs[index].route, feedback)
                }
            },
        )
        }
    }
    RootFeedbackHost(feedback, toastOpacity = preferences.toastOpacity) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = if (atRoot) ScaffoldDefaults.contentWindowInsets else WindowInsets(0, 0, 0, 0),
        topBar = {
            if (atRoot) TopAppBar(
                title = { Text(if (selectedTab == 0) "PiliPlus" else rootTabs[selectedTab].label) },
                actions = {
                    IconButton(onClick = { navigate("search", emptyMap()) }) {
                        Icon(Icons.Default.Search, contentDescription = "搜索")
                    }
                    IconButton(onClick = { navigate("account", emptyMap()) }) {
                        Icon(Icons.Default.AccountCircle, contentDescription = "账号管理")
                    }
                },
            )
        },
        bottomBar = {
            if (atRoot) NavigationBar(Modifier.testTag("root-navigation")) {
                rootTabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(tab.label) },
                        modifier = Modifier.testTag(tab.tag),
                    )
                }
            }
        },
    ) { padding ->
        NavDisplay(
            entries = entries[selectedTab],
            onBack = back,
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
        )
    }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun AppDestination(
    route: AppRoute,
    graph: AppGraph,
    preferences: AppPreferences,
    navigate: (String, Map<String, String>) -> Unit,
    onBack: () -> Unit,
    root: Boolean,
    rootName: String,
    feedback: RootFeedbackState,
) {
    val account by graph.sessions.currentAccount.collectAsStateWithLifecycle()
    val playerPreferences = remember(preferences) {
        PlayerPreferences(
            videoQuality = preferences.defaultVideoQuality,
            audioQuality = preferences.defaultAudioQuality,
            speed = preferences.playbackSpeed,
            longPressSpeed = preferences.longPressSpeed,
            preferredCodecs = preferences.preferredCodecs,
            backgroundPlay = preferences.continuePlayInBackground,
            autoPip = preferences.autoPiP,
            showDanmaku = preferences.showDanmaku,
            danmakuOpacity = preferences.danmakuOpacity,
            danmakuArea = preferences.danmakuArea,
            danmakuFontScale = preferences.danmakuFontScale,
            danmakuDurationMs = (preferences.danmakuDurationSeconds.coerceIn(1.0, 30.0) * 1000).toLong(),
            repeatMode = preferences.playRepeat,
            autoPlay = preferences.autoPlay,
        )
    }
    val args = route.arguments
    when (route.name) {
        "profile" -> ProfileScreen(graph, navigate)
        "settings" -> SettingsScreen(
            settings = graph.settings,
            history = graph.history,
            onBack = onBack,
            onAccount = { navigate("account", emptyMap()) },
            onOpenTool = { navigate(it, emptyMap()) },
        )
        "webdav" -> WebDavScreen(graph.settings, onBack, graph.operationScope)
        "account" -> AccountScreen(
            graph.sessions, graph.repository, onBack,
            onNotice = feedback::showNotice,
            onRemoteLoading = feedback::setRemoteLoading,
        )
        "download" -> DownloadScreen(graph.repository, onBack, progressStore = graph.progress)
        "video" -> {
            val bvid = args["bvid"].orEmpty()
            val aid = args["aid"]?.toLongOrNull()?.takeIf { it > 0 }
            val episodeId = args["epId"]?.toLongOrNull()?.takeIf { it > 0 }
            if (bvid.isBlank() && aid == null && episodeId == null) {
                PageNotice("视频", "此视频链接缺少受支持的视频编号", onBack)
            } else VideoScreen(
                repository = graph.repository,
                bvid = bvid,
                episodeId = episodeId,
                aid = aid,
                cid = args["cid"]?.toLongOrNull(),
                page = args["p"]?.toIntOrNull(),
                startMs = args["startMs"]?.toLongOrNull(),
                progressStore = graph.progress,
                preferences = playerPreferences,
                onBack = onBack,
                onVideo = { navigate("video", mapOf("bvid" to it)) },
                onUploader = { navigate("member", mapOf("mid" to it.toString())) },
                onReplies = { navigate("reply", mapOf("oid" to it.toString(), "type" to "1")) },
                onAudio = { videoId, cid, startMs ->
                    navigate("audio", buildMap {
                        put("bvid", videoId)
                        put("cid", cid.toString())
                        startMs?.let { put("startMs", it.toString()) }
                    })
                },
            )
        }
        "live" -> {
            val roomId = args["roomId"]?.toLongOrNull()
            if (roomId == null || roomId <= 0) PageNotice("直播", "此链接缺少直播间编号", onBack)
            else LiveRoomScreen(
                graph.repository, roomId, onBack,
                onUploader = { navigate("member", mapOf("mid" to it.toString())) },
                preferences = playerPreferences.copy(showDanmaku = preferences.showLiveDanmaku),
            )
        }
        "audio" -> {
            val bvid = args["bvid"].orEmpty()
            if (args["itemType"] == "3") {
                val oid = args["oid"]?.toLongOrNull()?.takeIf { it > 0 }
                val reason = if (oid != null) "AU 音频播放尚未完成迁移" else "此音频链接缺少有效的 AU 编号"
                PageNotice("AU 音频", reason, onBack)
            } else if (bvid.isBlank()) PageNotice("音频", "此链接缺少受支持的视频编号", onBack)
            else AudioScreen(
                graph.repository, bvid, onBack, cid = args["cid"]?.toLongOrNull(),
                progressStore = graph.progress, preferences = playerPreferences,
                startMs = args["startMs"]?.toLongOrNull(),
            )
        }
        "musicDetail" -> PageNotice("音乐详情", "BGM 音乐详情尚未完成迁移", onBack)
        "tools", "webview", "dlna", "sponsorBlock", "danmakuBlock", "liveDmBlockPage", "logs" ->
            PageFrame(if (route.name == "tools") "工具" else toolTitle(route.name), onBack) {
                ToolsScreen(
                    route = "/" + route.name,
                    args = args,
                    navigate = navigate,
                    cookieHeader = graph.sessions::cookieHeader,
                    webViewCookies = { graph.sessions.webViewCookies() },
                    wbiQuery = { graph.api.signWbi(it) },
                )
            }
        else -> {
            val name = BrowseRoutes.normalize(route.name)
            if (name in BrowseRoutes.supported) {
                val browse: @Composable () -> Unit = {
                    BrowseScreen(
                        route = name, args = args, navigate = navigate, api = graph.api,
                        currentMid = account?.mid, showTopBar = false,
                    )
                }
                if (root && name == rootName) browse()
                else PageFrame(BrowseRoutes.title(name), onBack, browse)
            } else PageNotice("页面", args["reason"] ?: "此页面暂未完成迁移", onBack)
        }
    }
}

private data class ProfileLink(val title: String, val route: String, val tag: String)
@Composable
private fun ProfileScreen(graph: AppGraph, navigate: (String, Map<String, String>) -> Unit) {
    val account by graph.sessions.currentAccount.collectAsStateWithLifecycle()
    val links = remember {
        listOf(
            ProfileLink("设置", "settings", "profile-settings"),
            ProfileLink("账号", "account", "profile-account"),
            ProfileLink("下载管理", "download", "profile-downloads"),
            ProfileLink("消息", "message", "profile-messages"),
            ProfileLink("观看历史", "history", "profile-history"),
            ProfileLink("稍后再看", "later", "profile-later"),
            ProfileLink("收藏夹", "favorite", "profile-favorites"),
            ProfileLink("工具", "tools", "profile-tools"),
        )
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(account?.name ?: "游客", style = MaterialTheme.typography.headlineSmall)
                Text(account?.let { "UID ${it.mid}" } ?: "登录后管理个人内容")
            }
        }
        items(links, key = ProfileLink::route) { link ->
            OutlinedCard(
                onClick = { navigate(link.route, emptyMap()) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag(link.tag),
            ) { Text(link.title, Modifier.padding(20.dp)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PageFrame(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) { content() }
    }
}

@Composable
private fun PageNotice(title: String, message: String, onBack: () -> Unit) {
    PageFrame(title, onBack) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(message, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun StartupScreen(error: String?, retry: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (error == null) CircularProgressIndicator() else {
                Text(error)
                Button(onClick = retry) { Text("重试") }
            }
        }
    }
}

private fun toolTitle(route: String) = when (route) {
    "webview" -> "网页"
    "dlna" -> "投屏"
    "sponsorBlock" -> "SponsorBlock"
    "danmakuBlock" -> "弹幕屏蔽"
    "liveDmBlockPage" -> "直播弹幕屏蔽"
    "logs" -> "日志"
    else -> "工具"
}
