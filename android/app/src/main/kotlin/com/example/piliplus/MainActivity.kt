package com.example.piliplus

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.ViewConfiguration
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.media3.common.util.UnstableApi
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.savedstate.serialization.SavedStateConfiguration
import androidx.savedstate.serialization.decodeFromSavedState
import androidx.savedstate.serialization.encodeToSavedState
import com.example.piliplus.core.data.Account
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.SessionRepository
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.ThemeMode
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.RootFeedbackHost
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.account.AccountScreen
import com.example.piliplus.feature.account.LoginScreen
import com.example.piliplus.feature.browse.BiliBrowseDataSource
import com.example.piliplus.feature.browse.BrowseDataSource
import com.example.piliplus.feature.browse.BrowseHomeTab
import com.example.piliplus.feature.browse.BrowsePreferences
import com.example.piliplus.feature.browse.BrowseRecommendSource
import com.example.piliplus.feature.browse.BrowseRoutes
import com.example.piliplus.feature.browse.BrowseScreen
import com.example.piliplus.feature.browse.LocalBrowsePageActive
import com.example.piliplus.feature.browse.BrowseScrollAction
import com.example.piliplus.feature.browse.BubbleScreen
import com.example.piliplus.feature.browse.CreateFavScreen
import com.example.piliplus.feature.browse.DynamicFeedFilters
import com.example.piliplus.feature.browse.DynamicPublications
import com.example.piliplus.feature.browse.DynamicVisibilityDialog
import com.example.piliplus.feature.browse.VideoDynamicShareSheet
import com.example.piliplus.feature.browse.EditProfileScreen
import com.example.piliplus.feature.browse.FansMedalScreen
import com.example.piliplus.feature.browse.LiveMedalPicker
import com.example.piliplus.feature.browse.MessageShareSheet
import com.example.piliplus.feature.browse.FollowRelationExtraScreen
import com.example.piliplus.feature.browse.MatchInfoScreen
import com.example.piliplus.feature.browse.MemberGuardScreen
import com.example.piliplus.feature.browse.MemberSearchScreen
import com.example.piliplus.feature.browse.MemberSeasonSeriesScreen
import com.example.piliplus.feature.browse.SpaceSettingScreen
import com.example.piliplus.feature.browse.UpowerRankScreen
import com.example.piliplus.feature.download.DownloadScreen
import com.example.piliplus.feature.player.AudioScreen
import com.example.piliplus.feature.player.LiveRoomScreen
import com.example.piliplus.feature.player.SeasonAccounts
import com.example.piliplus.feature.player.PlayerPreferences
import com.example.piliplus.feature.player.VideoDynamicShare
import com.example.piliplus.feature.player.VideoScreen
import com.example.piliplus.feature.settings.AboutScreen
import com.example.piliplus.feature.settings.BarSettingScreen
import com.example.piliplus.feature.settings.SettingsScreen
import com.example.piliplus.feature.settings.loadAppFontFamily
import com.example.piliplus.feature.settings.restoreDisplayMode
import com.example.piliplus.feature.settings.WebDavScreen
import com.example.piliplus.feature.settings.WebDavViewModel
import com.example.piliplus.feature.tools.DeepLinkParser
import com.example.piliplus.feature.tools.ToolsScreen
import com.example.piliplus.feature.tools.rememberImageWriter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass

private const val PENDING_ROUTES = "pendingRoutes"

class MainActivity : ComponentActivity() {
    private val pendingRoutes = MutableStateFlow<List<AppRoute>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingRoutes.value = if (savedInstanceState == null) listOfNotNull(routeFromIntent(intent))
        else savedInstanceState.getBundle(PENDING_ROUTES)?.let { decodeFromSavedState<List<AppRoute>>(it) }.orEmpty()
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
                val requests by pendingRoutes.collectAsStateWithLifecycle()
                val dark = when (preferences.themeMode) {
                    ThemeMode.LIGHT -> false
                    ThemeMode.DARK -> true
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                }
                val appFontName = preferences.string("appFont")
                var appFontFamily by remember { mutableStateOf<FontFamily?>(null) }
                LaunchedEffect(appFontName) {
                    appFontFamily = if (appFontName.isEmpty()) null else loadAppFontFamily(applicationContext, appFontName)
                }
                PiliPlusTheme(
                    darkTheme = dark,
                    dynamicColor = preferences.dynamicColor,
                    customColor = preferences.customColor,
                    pureBlack = preferences.pureBlack,
                    textScale = preferences.textScale,
                    fontWeightIndex = preferences.fontWeight,
                    schemeVariant = preferences.int("schemeVariant", 10).takeIf { it in 0..20 } ?: 10,
                    uiScale = preferences.double("uiScale", 1.0).toFloat(),
                    defaultTextScale = preferences.textScale,
                    fontFamily = appFontFamily,
                ) {
                    if (!settingsReady || !sessionsReady) {
                        StartupScreen(null, piliApplication::initialize)
                    } else {
                        LaunchedEffect(preferences.string("displayMode")) {
                            restoreDisplayMode(window, preferences.string("displayMode"))
                        }
                        val navigation = appGraph.launchNavigation
                        // Pager and back stack positions belong to this startup's tab order.
                        key(navigation.rootIds, navigation.homeIds, navigation.initialRootId) {
                            PiliPlusApp(appGraph, preferences, requests.firstOrNull()) { instanceId ->
                                val pending = pendingRoutes.value
                                if (pending.firstOrNull()?.instanceId == instanceId) pendingRoutes.value = pending.drop(1)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Consumed routes are already in the saved navigation stacks.
        val pending = pendingRoutes.value
        if (pending.isNotEmpty()) outState.putBundle(PENDING_ROUTES, encodeToSavedState(pending))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        routeFromIntent(intent)?.let { pendingRoutes.value += it }
    }
}

/** Keep link parsing pure and deliver each external intent once to the active saved stack. */
internal fun routeFromIntent(intent: Intent?): AppRoute? {
    if (intent == null) return null
    val uri = intent.data
    if (uri?.scheme == "piliplus") {
        val arguments = uri.queryParameterNames.associateWith { uri.getQueryParameter(it).orEmpty() }
        val route = routeFromTarget(uri.host.orEmpty(), arguments)
        // Typed editor payloads belong to the account-bound detail page.
        if (route.name == "dynamicEditor" && ("editNodes" in route.arguments || "editPics" in route.arguments)) return null
        return route
    }
    if (intent.action == "com.example.piliplus.SHORTCUT" && uri?.host in setOf("search", "download")) {
        return AppRoute(uri?.host.orEmpty())
    }
    val shared = if (intent.action == Intent.ACTION_SEND) {
        intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.clipData?.getItemAt(0)?.text?.toString()
    } else uri?.toString()
    if (shared.isNullOrBlank()) return null
    val target = (if (intent.action == Intent.ACTION_VIEW) DeepLinkParser.parseRegionalViewLink(shared) else null)
        ?: DeepLinkParser.parseSharedText(shared)
    return target?.let { routeFromTarget(it.route, it.arguments) }
        ?: AppRoute("unavailable", mapOf("reason" to "无法识别此链接"))
}

@Composable
internal fun PiliPlusApp(
    graph: AppGraph,
    preferences: AppPreferences,
    incoming: AppRoute?,
    onIntentConsumed: (String) -> Unit,
) {
    val feedback = rememberRootFeedbackState()
    LaunchedEffect(feedback) { WebDavViewModel.notices.collect(feedback::showNotice) }
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current.density
    val window = LocalWindowInfo.current.containerSize
    val bottom = rootUsesBottomNavigation(window.width / density, window.height / density, preferences.useSideBar)
    val tablet = minOf(window.width, window.height) / density >= 600f
    val navigation = graph.launchNavigation
    val tabs = remember(navigation) {
        navigation.rootIds.map { id -> RootTab.entries.first { it.id == id } }
    }
    val rootPager = rememberHomePagerState(
        tabs.indexOfFirst { it.id == navigation.initialRootId },
    )
    val selectedTab = tabs[rootPager.selectedIndex.coerceIn(tabs.indices)]
    val scope = rememberCoroutineScope()
    val bars = rememberSaveable(saver = RootBarState.Saver) { RootBarState() }
    val spring = remember(preferences.value("springDescription")) { homeSpringDescription(preferences) }
    val headerModel: HomeHeaderViewModel = viewModel(
        factory = remember(graph) { HomeHeaderViewModel.factory(graph.api, graph.sessions, navigation.hasHome) },
    )
    val header by headerModel.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(preferences) { headerModel.configure(preferences) }
    DisposableEffect(lifecycle, headerModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) headerModel.resumed()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val configuration = remember {
        SavedStateConfiguration {
            serializersModule = SerializersModule {
                polymorphic(NavKey::class) { subclass(AppRoute::class, AppRoute.serializer()) }
            }
        }
    }
    val initialRoutes = remember { RootTab.entries.map { AppRoute(it.route) } }
    val stacks = RootTab.entries.map { tab ->
        key(tab.id) { rememberNavBackStack(configuration, initialRoutes[tab.id]) }
    }
    val actions = RootTab.entries.map { tab ->
        key(tab.id) { remember { MutableSharedFlow<BrowseScrollAction>(extraBufferCapacity = 1) } }
    }
    var reselect by remember { mutableStateOf(RootReselectState()) }
    val backStack = stacks[selectedTab.id]
    val atRoot = backStack.count { (it as AppRoute).name != "vote" } == 1
    LaunchedEffect(atRoot, bottom, selectedTab.id) { headerModel.visible(atRoot, bottom, selectedTab.id) }
    val feedbackOnTap: () -> Unit = {
        if (preferences.feedBackEnable) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }
    val select: (RootTab) -> Unit = { tab ->
        feedbackOnTap()
        val index = tabs.indexOf(tab)
        if (index >= 0 && tab == selectedTab) {
            val (next, action) = reselect.selectedAgain(SystemClock.uptimeMillis())
            reselect = next
            if (tab != RootTab.MINE) actions[tab.id].tryEmit(action)
        } else if (index >= 0) {
            if (preferences.bool("mainTabBarView")) scope.launch { rootPager.animateToPage(index, tabs.size) }
            else rootPager.snapToPage(index)
        }
    }
    val account by graph.sessions.currentAccount.collectAsStateWithLifecycle()
    val roles by graph.sessions.roleAccounts.collectAsStateWithLifecycle()
    val main = roles[AccountRole.MAIN]?.takeUnless { it.needsLogin }
    val mainKey = main?.roleKey ?: graph.sessions.guestMainKey
    // Keep an in-progress picker across process recreation, but retire it on every live MAIN change.
    val folderOwner = "${main?.id}:${rememberSaveable(mainKey) { mainKey }}"
    var pickerResults by rememberSaveable(folderOwner) { mutableStateOf(emptyMap<String, Map<String, String>>()) }
    fun pop(stack: MutableList<NavKey>, result: Map<String, String> = emptyMap()) {
        val route = stack.last() as? AppRoute
        val caller = stack[stack.lastIndex - 1] as? AppRoute
        if (caller != null) {
            // An empty return restores the media picker without inventing a new folder.
            val picker = route?.name == "createFav" && route.mainOwnerKey == folderOwner &&
                caller.name in setOf("video", "audio")
            val browse = result.isNotEmpty() && route?.name != "dynamicEditor" && (caller.name == "favorite" ||
                route?.name == "createFav" && caller.name == "favoriteFolder")
            val topic = route?.pickingDynamicTopic == true && route.mainOwnerKey == mainKey &&
                caller.name == "dynamicEditor" && caller.mainOwnerKey == mainKey &&
                result.keys == setOf("topicId", "topicName")
            val edited = route?.name == "dynamicEditor" && route.mainOwnerKey == mainKey &&
                caller.name == "dynamicDetail" && result.keys == setOf("editedDynamicId") &&
                result["editedDynamicId"] == route.arguments["id"]
            if (picker || browse || topic || edited) {
                if (!graph.sessions.ownsPage(mainKey)) return
                pickerResults = pickerResults + ("$folderOwner:${caller.instanceId}" to result)
            }
        }
        stack.removeAt(stack.lastIndex)
    }
    val back: () -> Unit = {
        if (backStack.size > 1) {
            pop(backStack)
        } else when (rootBackAction(navigation.rootIds, selectedTab.id, preferences.directExitOnBack)) {
            RootBackAction.FIRST_TAB -> {
                select(tabs.first())
                bars.reset()
            }
            RootBackAction.PLATFORM_HOME -> context.startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
    LaunchedEffect(mainKey) {
        stacks.forEach { stack ->
            stack.removeAll { it is AppRoute && it.expiredForMain(main?.roleKey, graph.sessions.guestMainKey) }
        }
    }
    val navigate: (String, Map<String, String>) -> Unit = { name, arguments ->
        val route = routeFromTarget(name, arguments)
        val tab = tabs.firstOrNull { it.route == route.name }
        when {
            route.name == "back" -> back()
            route.name == "createFav" -> if (graph.sessions.ownsPage(mainKey)) {
                backStack.add(route.copy(mainOwnerKey = folderOwner))
            }
            tab != null && route.arguments.isEmpty() -> select(tab)
            else -> route.forEntry(main?.roleKey, main?.mid, graph.sessions.guestMainKey)?.let { backStack.add(it) }
        }
    }
    val mine: () -> Unit = { navigate("profile", emptyMap()) }
    val message: () -> Unit = {
        headerModel.clearUnread()
        navigate("whisper", emptyMap())
    }
    val search: () -> Unit = { navigate("search", emptyMap()) }
    LaunchedEffect(incoming?.instanceId) {
        incoming?.let { route ->
            val tab = tabs.firstOrNull { it.route == route.name }
            if (tab != null && route.arguments.isEmpty()) select(tab)
            else route.forEntry(main?.roleKey, main?.mid, graph.sessions.guestMainKey)?.let { stacks[selectedTab.id].add(it) }
            onIntentConsumed(route.instanceId)
        }
    }
    BackHandler(atRoot, onBack = back)

    // Flutter reloads the feeds on login changes but keeps temporary blocks until restart.
    val dynamicFilters: DynamicFeedFilters = viewModel {
        DynamicFeedFilters(graph.settings.preferences)
    }
    val publications: DynamicPublications = viewModel(key = "publications:$mainKey") {
        DynamicPublications(graph.replyRepository(mainKey), graph.settings.preferences, main?.mid) {
            graph.sessions.accountFor(AccountRole.MAIN)?.takeUnless { it.needsLogin }?.roleKey == mainKey
        }
    }
    // Each configured root keeps its own decorated stack while another root is displayed.
    val entries = RootTab.entries.map { tab ->
        key(tab.id) {
            val stack = stacks[tab.id]
            rememberDecoratedNavEntries(
                backStack = stack,
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
                    rememberViewModelStoreNavEntryDecorator<NavKey>(),
                ),
                entryProvider = entryProvider<NavKey> {
                    entry<AppRoute> { route ->
                        val resultKey = "$folderOwner:${route.instanceId}"
                        fun returnResult(result: Map<String, String>) {
                            if (stack.lastOrNull() != route || stack.size < 2) return
                            pop(stack, result)
                        }
                        fun active() = tab == tabs[rootPager.selectedIndex.coerceIn(tabs.indices)] && stack.lastOrNull() == route
                        val dynamic = if (BrowseRoutes.normalize(route.name) in dynamicPages) {
                            viewModel<DynamicPageOwner> { DynamicPageOwner(graph.sessions) }
                        } else null
                        CompositionLocalProvider(
                            LocalBrowsePageActive provides active(),
                            LocalViewModelStoreOwner provides (dynamic ?: checkNotNull(LocalViewModelStoreOwner.current)),
                        ) {
                            AppDestination(
                                route, graph, preferences, { name, args ->
                                    if (dynamic != null && !active()) return@AppDestination
                                    if (route.name == "vote" && stack.lastOrNull() != route) return@AppDestination
                                    if (name == "back" && (route.pickingDynamicTopic || route.name == "dynamicEditor" ||
                                            route.name == "favoriteFolder" && "deletedFolderId" in args)) returnResult(args)
                                    else navigate(name, args)
                                }, back,
                                stack.firstOrNull() == route, tab.route, feedback,
                                bars, header, bottom, actions[tab.id], mine, message, feedbackOnTap,
                                onHome = { while (stack.size > 1) stack.removeAt(stack.lastIndex) },
                                account = account,
                                roles = roles,
                                dynamicKey = dynamic?.key,
                                publications = publications,
                                dynamicFilters = dynamicFilters,
                                folderOwner = folderOwner,
                                pickerResult = pickerResults[resultKey],
                                onPickerResultConsumed = { pickerResults = pickerResults - resultKey },
                                onFolderSaved = { raw -> returnResult(if (raw == null) emptyMap() else mapOf("folder" to raw)) },
                            )
                        }
                    }
                },
            )
        }
    }
    val hideBottom = preferences.hideTabBar && !preferences.useSideBar && tabs.size > 1
    val animatedTranslation by animateFloatAsState(
        if (bars.shown) 0f else 1f,
        tween(500, easing = emphasizedBarEasing),
        label = "root-bottom-translation",
    )
    val translation = if (!hideBottom) 0f
    else if (preferences.barHideType == 1) bars.offset / HOME_SEARCH_HEADER_HEIGHT
    else animatedTranslation
    val style = rootNavigationStyle(bottom, tablet, preferences.enableMYBar, preferences.floatingNavBar, preferences.optTabletNav)
    RootFeedbackHost(
        feedback, toastOpacity = preferences.double("defaultToastOp", 1.0).coerceIn(0.0, 1.0).toFloat(),
    ) {
        key(publications) { DynamicVisibilityDialog(publications, preferences, feedback, navigate) }
        Row(Modifier.fillMaxSize()) {
            if (atRoot && !bottom) {
                RootSideNavigation(
                    tabs = tabs, selectedId = selectedTab.id,
                    hideLabels = preferences.hideSideBarLabel, tabletDrawer = style == RootNavigationStyle.DRAWER,
                    header = header, messageBadgeMode = preferences.msgBadgeMode,
                    onSelect = select, onMine = mine, onMessage = message, onSearch = search,
                    modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start)),
                )
            }
            Box(Modifier.weight(1f).fillMaxSize()) {
                HomePager(
                    state = rootPager, pageKeys = tabs.map(RootTab::id), spring = spring,
                    touchSlop = 0.0, userScrollEnabled = false,
                    vertical = preferences.bool("mainTabBarView") && !bottom,
                    modifier = Modifier.testTag("root-pager"),
                ) { page, active ->
                    val tab = tabs[page]
                    val stack = stacks[tab.id]
                    // Keep the caller on screen while the decorated vote entry owns its dialog and state.
                    val pages = entries[tab.id].filterIndexed { index, _ -> (stack[index] as AppRoute).name != "vote" }
                    val root = pages.size == 1
                    val insets = if (!root) WindowInsets(0, 0, 0, 0)
                    else WindowInsets.safeDrawing.only(
                        if (bottom) WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                        else WindowInsetsSides.Top + WindowInsetsSides.End,
                    )
                    Box(Modifier.fillMaxSize().windowInsetsPadding(insets).consumeWindowInsets(insets)) {
                        NavDisplay(entries = pages, onBack = back, modifier = Modifier.fillMaxSize())
                        val top = stack.last() as AppRoute
                        if (tab == selectedTab && top.name == "vote") key(top.instanceId) {
                            entries[tab.id].last().Content()
                        }
                    }
                }
                if (atRoot && bottom) {
                    RootBottomNavigation(
                        tabs = tabs, selectedId = selectedTab.id,
                        material3 = preferences.enableMYBar, floating = preferences.floatingNavBar, onSelect = select,
                        modifier = Modifier.align(Alignment.BottomCenter).graphicsLayer {
                            translationY = size.height * translation
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
private fun HomeRootScreen(
    graph: AppGraph,
    preferences: AppPreferences,
    navigate: (String, Map<String, String>) -> Unit,
    bars: RootBarState,
    header: RootHeaderState,
    bottomNavigation: Boolean,
    scrollActions: Flow<BrowseScrollAction>,
    onMine: () -> Unit,
    onMessage: () -> Unit,
    onTabFeedback: () -> Unit,
) {
    val account by graph.sessions.currentAccount.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val tabs = graph.launchNavigation.homeTabs
    val pager = rememberHomePagerState(tabs.indexOf(BrowseHomeTab.RECOMMEND).coerceAtLeast(0))
    val states = tabs.map { tab -> key(tab) { rememberLazyListState() } }
    val source = remember(graph) {
        BiliBrowseDataSource(graph.repository, preferenceProvider = { homeBrowsePreferences(graph.settings.preferences.value, tabs) })
    }
    val reselect = remember { MutableSharedFlow<BrowseScrollAction>(extraBufferCapacity = 1) }
    val actions = remember(scrollActions, reselect) { merge(scrollActions, reselect) }
    val currentStates = rememberUpdatedState(states)
    val activeList = { currentStates.value.getOrNull(pager.selectedIndex) }
    val connection = remember(bars, density, bottomNavigation, preferences.hideSearchBar, preferences.hideTabBar, preferences.barHideType) {
        rootScrollConnection(
            bars, density,
            enabled = bottomNavigation && (preferences.hideSearchBar || preferences.hideTabBar),
            synchronize = preferences.barHideType == 1,
            collapseHeader = preferences.hideSearchBar,
            canScrollBackward = { activeList()?.canScrollBackward == true },
        )
    }
    val deviceTouchSlop = ViewConfiguration.get(context).scaledTouchSlop / density.toDouble()
    val touchSlop = preferences.double("touchSlopH", deviceTouchSlop + 6.0).coerceAtLeast(0.0)
    val spring = remember(preferences.value("springDescription")) { homeSpringDescription(preferences) }
    Column(Modifier.fillMaxSize().nestedScroll(connection)) {
        if (bottomNavigation) {
            HomeOffsetHeader(
                bars, header, preferences.hideSearchBar, preferences.barHideType, preferences.msgBadgeMode,
                onSearch = { navigate("search", homeSearchArguments(preferences.enableSearchWord, header.searchHint)) },
                onMine = onMine, onMessage = onMessage,
            )
        }
        HomeTabsPager(
            tabs, pager, spring, touchSlop,
            onReselect = { reselect.tryEmit(BrowseScrollAction.SCROLL_TO_TOP) },
            onTabFeedback = onTabFeedback, modifier = Modifier.weight(1f),
        ) { page, active ->
            BrowseScreen(
                route = tabs[page].route, args = emptyMap(), navigate = navigate, api = graph.api,
                currentMid = account?.mid, dataSource = source, showTopBar = false,
                showRouteLinks = false, showRefreshControl = false, showHomeTabs = false,
                listState = states[page], scrollActions = if (active) actions else emptyFlow(),
            )
        }
    }
}

private fun homeBrowsePreferences(preferences: AppPreferences, tabs: List<BrowseHomeTab>): BrowsePreferences {
    val index = preferences.int("rcmdSource", -1)
    val source = BrowseRecommendSource.entries.getOrNull(index)
        ?: if (preferences.bool("appRcmd", true)) BrowseRecommendSource.APP else BrowseRecommendSource.WEB
    return BrowsePreferences(
        recommendSource = source,
        homeTabs = tabs,
        showPgcTimeline = preferences.bool("showPgcTimeline", true),
        showHotRcmd = preferences.bool("showHotRcmd"),
        saveLastRecommend = preferences.bool("enableSaveLastData", true),
        savedRecommendTip = preferences.bool("savedRcmdTip", true),
        recommendCardWidth = preferences.double("recommendCardWidth", 240.0).toFloat(),
        smallCardWidth = preferences.double("smallCardWidth", 240.0).toFloat(),
        bannedTitle = preferences.banWordForRecommend,
        blackMids = preferences.blackMids,
        bannedZone = preferences.string("banWordForZone"),
        minimumDuration = preferences.long("minDurationForRcmd"),
        minimumPlay = preferences.long("minPlayForRcmd"),
        minimumLikePercent = preferences.long("minLikeRatioForRecommend"),
        exemptFollowed = preferences.bool("exemptFilterForFollowed", true),
    )
}

private val dynamicPages = setOf("dynamic", "dynamicDetail", "memberSearch", "memberDynamics", "topic", "whisperDetail")

// The navigation entry outlives its composition while a child page covers it.
private class DynamicPageOwner(sessions: SessionRepository) : ViewModel(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    var key by mutableStateOf(sessions.dynamicPageKey.value)
        private set

    init {
        viewModelScope.launch {
            sessions.dynamicPageKey.collect { next ->
                if (key != next) {
                    viewModelStore.clear()
                    key = next
                }
            }
        }
    }

    override fun onCleared() = viewModelStore.clear()
}

@Composable
internal fun rememberReplySource(graph: AppGraph, roleKey: String, dynamicKey: String? = null): BiliBrowseDataSource {
    val context = LocalContext.current.applicationContext
    return remember(graph, roleKey, dynamicKey) {
        val repository = graph.replyRepository(roleKey, dynamicKey)
        BiliBrowseDataSource(repository,
            replyGrpc = com.example.piliplus.core.data.ReplyGrpc(repository.api, graph.settings::deviceBuvid),
            dynamicLists = com.example.piliplus.core.data.DynamicListGrpc(repository.api, graph.settings::deviceBuvid),
            replyContext = context,
            replyPreferences = { graph.settings.preferences.value },
            dynamicDetailOwner = dynamicKey)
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
    bars: RootBarState,
    header: RootHeaderState,
    bottomNavigation: Boolean,
    scrollActions: Flow<BrowseScrollAction>,
    onMine: () -> Unit,
    onMessage: () -> Unit,
    onTabFeedback: () -> Unit,
    onHome: () -> Unit,
    account: Account?,
    roles: Map<AccountRole, Account?>,
    dynamicKey: String?,
    publications: DynamicPublications,
    dynamicFilters: DynamicFeedFilters,
    folderOwner: String,
    pickerResult: Map<String, String>?,
    onPickerResultConsumed: () -> Unit,
    onFolderSaved: (String?) -> Unit,
) {
    val main = roles[AccountRole.MAIN]?.takeUnless { it.needsLogin }
    val historyAccount = roles[AccountRole.HEARTBEAT] ?: main
    val replyRoleKey = main?.roleKey ?: graph.sessions.guestMainKey
    if (route.expiredForMain(main?.roleKey, graph.sessions.guestMainKey)) return
    val historyKey = historyAccount?.roleKey ?: replyRoleKey
    if (dynamicKey != null && !graph.sessions.ownsPage(replyRoleKey, dynamicKey = dynamicKey)) return
    fun isCurrentMain() = graph.sessions.ownsPage(replyRoleKey)
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    fun openWeb(url: String) {
        if (preferences.bool("openInBrowser")) {
            try {
                uriHandler.openUri(url)
            } catch (_: IllegalArgumentException) {
                feedback.showNotice("Could not launch $url")
            }
        } else navigate("webview", mapOf("url" to url, "inApp" to "true"))
    }
    fun mainApi(key: String) = if (key == graph.sessions.guestMainKey) graph.apiWhileMain(key)
        else graph.apiWhileRole(AccountRole.MAIN, key)
    fun canNavigateFrom(page: String) = when (page) {
        "history", "historySearch" -> graph.sessions.ownsPage(replyRoleKey, historyKey)
        "later", "laterSearch", "favorite", "favoriteFolder", "favSearch", "vote",
        "member", "dynamicEditor", "topicSearch" -> isCurrentMain()
        in dynamicPages -> graph.sessions.ownsPage(replyRoleKey, dynamicKey = checkNotNull(dynamicKey))
        else -> true
    }
    fun navigateFromBrowse(page: String, target: String, values: Map<String, String>) {
        if (!canNavigateFrom(page)) return
        val url = values["url"]
        if (target == "webview" && values["inApp"] == "true" && url != null &&
            page in setOf("topic", "dynamic", "dynamicDetail", "memberDynamics", "memberSearch", "articleList", "article")) openWeb(url)
        else navigate(target, values)
    }
    val playerPreferences = remember(preferences) {
        PlayerPreferences(
            videoQuality = preferences.defaultVideoQuality,
            audioQuality = preferences.defaultAudioQuality,
            speed = preferences.playbackSpeed,
            longPressSpeed = preferences.longPressSpeed,
            preferredCodecs = preferences.preferredCodecs,
            backgroundPlay = preferences.continuePlayInBackground,
            autoPip = preferences.autoPiP,
            repeatMode = preferences.playRepeat,
            autoPlay = preferences.autoPlay,
        )
    }
    val shareToDynamic: @Composable (VideoDynamicShare, () -> Unit) -> Unit = { content, dismiss ->
        if (main != null) {
            val shareRepository = remember(graph, replyRoleKey) { graph.replyRepository(replyRoleKey) }
            VideoDynamicShareSheet(shareRepository, main.mid, content.rid, content.dynType, content.picture,
                content.title, content.author, content.authorMid, content.commentAid, navigate,
                publications, feedback, dismiss)
        }
    }
    val args = route.arguments
    when (route.name) {
        "home" -> HomeRootScreen(
            graph, preferences, navigate, bars, header, bottomNavigation, scrollActions,
            onMine, onMessage, onTabFeedback,
        )
        "blacklist" -> key(replyRoleKey) {
            val page = remember(graph, replyRoleKey) { graph.replyRepository(replyRoleKey) }
            PageFrame("黑名单管理", onBack) {
                com.example.piliplus.feature.browse.BlacklistScreen(
                    page, main?.mid, replyRoleKey, ::isCurrentMain,
                    graph.settings, graph.history, graph.operationScope, feedback, navigate,
                )
            }
        }
        "myReply" -> key(replyRoleKey) {
            val page = remember(graph, replyRoleKey) { graph.replyRepository(replyRoleKey) }
            com.example.piliplus.feature.browse.MyReplyScreen(
                graph.history, page, graph.settings, main?.mid, feedback,
                preferences, BuildConfig.DEBUG, onBack, replyRoleKey, navigate,
            )
        }
        "article" -> key(replyRoleKey) {
            val page = remember(graph, replyRoleKey) { graph.replyRepository(replyRoleKey) }
            com.example.piliplus.feature.browse.ArticleScreen(
                repository = page,
                replyApi = graph.api,
                args = args,
                replySource = rememberReplySource(graph, replyRoleKey),
                sessionKey = replyRoleKey,
                settings = graph.settings,
                feedback = feedback,
                currentMid = main?.mid,
                historyApi = { graph.articleHistoryApi(page) },
                navigate = { target, values -> navigateFromBrowse("article", target, values) },
                onBack = onBack,
                shareToMessage = { content, dismiss -> MainAccountMessageShare(graph, feedback, content, dismiss) },
                publications = publications,
            )
        }
        "profile" -> MineScreen(
            graph = graph,
            navigate = navigate,
            onBack = onBack,
            showBackBtn = !root,
            bars = if (root) bars else null,
            bottomNavigation = bottomNavigation,
            header = header,
            onMessage = onMessage,
            onNotice = feedback::showNotice,
            onRemoteLoading = feedback::setRemoteLoading,
        )
        "settings", "colorSetting", "fontSetting", "displayModeSetting", "playSpeedSet", "settingsSearch" -> SettingsScreen(
            settings = graph.settings,
            history = graph.history,
            onBack = onBack,
            onAccount = { navigate("loginPage", emptyMap()) },
            onOpenTool = { navigate(it, emptyMap()) },
            sessions = graph.sessions,
            operationScope = graph.operationScope,
            repository = graph.repository,
            onNotice = feedback::showNotice,
            onRemoteLoading = feedback::setRemoteLoading,
            initialRoute = route.name.takeUnless { it == "settings" },
        )
        "barSetting" -> BarSettingScreen(
            settings = graph.settings, key = args["key"].orEmpty(),
            onBack = onBack, onNotice = feedback::showNotice,
        )
        "about" -> AboutScreen(
            settings = graph.settings, sessions = graph.sessions, history = graph.history,
            onBack = onBack, onOpenTool = { navigate(it, emptyMap()) },
        )
        "webdav" -> WebDavScreen(graph.settings, onBack, graph.operationScope)
        "account" -> AccountScreen(
            graph.sessions, graph.repository, onBack,
            onNotice = feedback::showNotice,
            onRemoteLoading = feedback::setRemoteLoading,
            settings = graph.settings,
            onOpenWebView = { navigate("webview", it) },
        )
        "loginPage" -> LoginScreen(
            sessions = graph.sessions,
            repository = graph.repository,
            onBack = onBack,
            onNotice = feedback::showNotice,
            settings = graph.settings,
            onOpenWebView = { navigate("webview", it) },
            initialPage = args["page"]?.toIntOrNull() ?: 0,
        )
        "download" -> DownloadScreen(
            repository = graph.repository,
            videoDanmaku = graph.videoDanmaku,
            onBack = onBack,
            feedback = feedback,
            onOpenVideo = { dl ->
                navigate("video", buildMap {
                    if (dl.bvid.isNotBlank()) put("bvid", dl.bvid)
                    if (dl.cid > 0) put("cid", dl.cid.toString())
                    dl.episodeId?.let { put("epId", it.toString()) }
                })
            },
            onOpenAudio = { dl ->
                navigate("audio", buildMap {
                    if (dl.bvid.isNotBlank()) put("bvid", dl.bvid)
                    if (dl.cid > 0) put("cid", dl.cid.toString())
                })
            },
            onOpenOwner = { mid, _ -> navigate("member", mapOf("mid" to mid.toString())) },
        )
        "video" -> {
            val replySource = rememberReplySource(graph, replyRoleKey)
            val images = MineImages(preferences.int("defaultPicQa", 10), preferences.long("reduceLuxColor", 0xffffffffL))
            val bvid = args["bvid"].orEmpty()
            val aid = args["aid"]?.toLongOrNull()?.takeIf { it > 0 }
            val episodeId = args["epId"]?.toLongOrNull()?.takeIf { it > 0 }
            val seasonId = args["seasonId"]?.toLongOrNull()?.takeIf { it > 0 }
            if (bvid.isBlank() && aid == null && episodeId == null && seasonId == null) {
                PageNotice("视频", "此视频链接缺少受支持的视频编号", onBack)
            } else VideoScreen(
                repository = graph.repository,
                settingsRepository = graph.settings,
                videoDanmaku = graph.videoDanmaku,
                onManageDanmaku = { navigate("danmakuBlock", emptyMap()) },
                mediaArguments = args,
                mediaQueueApi = remember(graph, route.mainOwnerKey, replyRoleKey) {
                    route.mainOwnerKey?.takeIf { it == replyRoleKey }?.let {
                        mainApi(it)
                    }
                },
                mediaCover = { raw, addLater, dismiss ->
                    com.example.piliplus.feature.browse.MediaListCoverDialog(raw, graph.api, addLater, dismiss)
                },
                onNotice = feedback::showNotice,
                bvid = bvid,
                episodeId = episodeId,
                aid = aid,
                cid = args["cid"]?.toLongOrNull(),
                page = args["p"]?.toIntOrNull(),
                startMs = args["startMs"]?.toLongOrNull(),
                progressStore = graph.progress,
                preferences = playerPreferences,
                seasonId = seasonId,
                pugvAid = aid.takeIf { args["videoType"] == "pugv" || args["isPgc"] == "false" },
                pugv = when {
                    args["videoType"] == "pugv" || args["isPgc"] == "false" -> true
                    args["videoType"] == "pgc" || args["isPgc"] == "true" -> false
                    else -> null
                },
                onBack = onBack,
                onHome = onHome,
                accountId = account?.id,
                seasonAccounts = SeasonAccounts.from(roles, graph.sessions.guestMainKey),
                ownsMain = { it != null && graph.sessions.ownsPage(it) },
                apiWhileMain = { mainApi(checkNotNull(it)) },
                folderOwner = folderOwner,
                shareToMessage = { content, dismiss -> MainAccountMessageShare(graph, feedback, content, dismiss) },
                shareToDynamic = shareToDynamic,
                courseImage = { url, modifier, avatar -> MineImage(url, images, modifier, avatar) },
                onCreateFavoriteFolder = { navigate("createFav", emptyMap()) },
                folderResult = pickerResult,
                onFolderResultConsumed = onPickerResultConsumed,
                onVideo = { navigate("video", mapOf("bvid" to it)) },
                onUploader = { navigate("member", mapOf("mid" to it.toString())) },
                replies = { target, list, onCount, position, frame, openThread ->
                    key(replyRoleKey) {
                        BrowseScreen(
                            "reply", target - listOf("videoPart", "videoEpisode"), navigate, graph.api, currentMid = main?.mid,
                            sessionKey = replyRoleKey,
                            replyOrigin = target,
                            dataSource = replySource, showTopBar = false, showRouteLinks = false, showRefreshControl = false,
                            listState = list, searchSettings = graph.settings, searchFeedback = feedback,
                            videoReplies = true, onReplyCount = onCount, videoPositionMs = position, videoFrame = frame,
                            onOpenVideoThread = openThread,
                        )
                    }
                },
                replyThread = { target, origin, position, dismiss ->
                    key(replyRoleKey) {
                        BrowseScreen("replyDetail", target, navigate, graph.api, currentMid = main?.mid,
                            sessionKey = replyRoleKey,
                            dataSource = replySource, showTopBar = false, showRouteLinks = false, showRefreshControl = false,
                            searchSettings = graph.settings, searchFeedback = feedback, videoPositionMs = position,
                            replyOrigin = origin, dismissVideoThread = dismiss)
                    }
                },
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
            val writeImage = rememberImageWriter("live-sc")
            if (roomId == null || roomId <= 0) PageNotice("直播", "此链接缺少直播间编号", onBack)
            else LiveRoomScreen(
                graph.repository, roomId, graph.settings, onBack,
                onUploader = { navigate("member", mapOf("mid" to it.toString())) },
                preferences = playerPreferences,
                onNotice = feedback::showNotice,
                roles = graph.sessions.roleAccounts,
                apiForRole = graph::apiWhileRole,
                onRemoteLoading = feedback::setRemoteLoading,
                onSaveImage = { name, render -> writeImage(false, name, render) },
                navigate = navigate,
                shareToMessage = { content, dismiss -> MainAccountMessageShare(graph, feedback, content, dismiss) },
                medalPicker = { repository, changed, dismiss, leaving ->
                    LiveMedalPicker(repository, changed, onManage = {
                        leaving()
                        navigate("fansMedal", emptyMap())
                    }, onDismiss = dismiss, onNotice = feedback::showNotice)
                },
            )
        }
        "audio" -> {
            val bvid = args["bvid"].orEmpty()
            val oid = args["oid"]?.toLongOrNull()?.takeIf { it > 0 }
            val memberId = args["mid"]?.toLongOrNull()?.takeIf { it > 0 }
            if (args["itemType"] == "3") {
                if (oid == null) PageNotice("AU 音频", "此音频链接缺少有效的 AU 编号", onBack)
                else AudioScreen(
                    repository = graph.repository, settingsRepository = graph.settings, bvid = bvid, onBack = onBack,
                    cid = args["cid"]?.toLongOrNull(), progressStore = graph.progress,
                    preferences = playerPreferences, startMs = args["startMs"]?.toLongOrNull(),
                    oid = oid, memberId = memberId, onNavigate = navigate,
                    shareToDynamic = shareToDynamic,
                    accountId = replyRoleKey,
                    actionRepository = remember(graph, replyRoleKey) { BiliRepository(mainApi(replyRoleKey)) },
                    ownsMain = ::isCurrentMain,
                    folderOwner = folderOwner,
                    onCreateFavoriteFolder = { navigate("createFav", emptyMap()) },
                    folderResult = pickerResult,
                    onFolderResultConsumed = onPickerResultConsumed,
                )
            } else if (bvid.isBlank()) PageNotice("音频", "此链接缺少受支持的视频编号", onBack)
            else AudioScreen(
                repository = graph.repository, settingsRepository = graph.settings, bvid = bvid, onBack = onBack,
                cid = args["cid"]?.toLongOrNull(), progressStore = graph.progress,
                preferences = playerPreferences, startMs = args["startMs"]?.toLongOrNull(),
                onNavigate = navigate,
                accountId = replyRoleKey,
                shareToDynamic = shareToDynamic,
                actionRepository = remember(graph, replyRoleKey) { BiliRepository(mainApi(replyRoleKey)) },
                ownsMain = ::isCurrentMain,
                folderOwner = folderOwner,
                onCreateFavoriteFolder = { navigate("createFav", emptyMap()) },
                folderResult = pickerResult,
                onFolderResultConsumed = onPickerResultConsumed,
                shareToMessage = { content, dismiss -> MainAccountMessageShare(graph, feedback, content, dismiss) },
            )
        }
        "favSearch", "laterSearch", "historySearch" -> {
            val historySearch = route.name == "historySearch"
            val owner = if (historySearch) historyAccount else main
            val sessionKey = if (historySearch) "$historyKey:$replyRoleKey" else replyRoleKey
            key(sessionKey) {
                val page = remember(graph, sessionKey) {
                    graph.apiWhileMain(replyRoleKey, historyKey.takeIf { historySearch })
                }
                com.example.piliplus.feature.browse.LibrarySearchScreen(
                    page, route.name, args, owner?.takeUnless { it.needsLogin }?.mid, onBack,
                    { target, values -> if (canNavigateFrom(route.name)) navigate(target, values) }, feedback,
                    preferences.double("smallCardWidth", 240.0).toFloat(), preferences.bool("enablePlayAll", true),
                    sessionKey = sessionKey,
                )
            }
        }
        "followSearch" -> if (main != null) {
            val view = LocalView.current
            val page = remember(graph, replyRoleKey) { graph.replyRepository(replyRoleKey) }
            com.example.piliplus.feature.browse.FollowSearchScreen(
                page, main.mid, replyRoleKey, onBack,
                onMember = { mid ->
                    if (isCurrentMain()) {
                        if (preferences.feedBackEnable) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        navigate("member", mapOf("mid" to mid))
                    }
                },
            )
        }
        "memberSearch" -> {
            val mid = (args["mid"] ?: account?.mid?.toString())?.toLongOrNull()?.takeIf { it > 0 }
            if (mid == null) PageNotice("空间搜索", "缺少有效的用户编号", onBack)
            else key(dynamicKey) {
                MemberSearchScreen(
                    repository = remember(graph, replyRoleKey) { graph.replyRepository(replyRoleKey, dynamicKey) },
                    mid = mid, uname = args["uname"].orEmpty(), currentMid = main?.mid, sessionKey = checkNotNull(dynamicKey),
                    smallCardWidth = graph.launchNavigation.dynamicCardWidth,
                    dynamicsWaterfallFlow = graph.launchNavigation.dynamicsWaterfallFlow,
                    dynamicFilters = dynamicFilters, feedback = feedback, publications = publications,
                    shareToMessage = { content, dismiss -> MainAccountMessageShare(graph, feedback, content, dismiss) },
                    onBack = onBack,
                    navigate = { target, values -> navigateFromBrowse("memberSearch", target, values) },
                )
            }
        }
        "createFav" -> {
            val owner = rememberSaveable { route.mainOwnerKey ?: folderOwner }
            if (owner != folderOwner) LaunchedEffect(Unit) { onFolderSaved(null) }
            else CreateFavScreen(
                repository = remember(graph, replyRoleKey) { BiliRepository(mainApi(replyRoleKey)) },
                owner = folderOwner,
                mediaId = (args["mediaId"] ?: args["id"])?.toLongOrNull()?.takeIf { it > 0 },
                onBack = { onFolderSaved(null) },
                onSaved = { if (isCurrentMain()) onFolderSaved(it) },
                onNotice = { if (isCurrentMain()) feedback.showNotice(it) },
            )
        }
        "editProfile" -> if (main != null) {
            val owner = remember(graph, route, main.credentialRevision) { graph.mine.bindProfile(main) } ?: return
            val editor = remember(owner) { graph.mine.profileEditorRepository(owner) }
            EditProfileScreen(
                editor, onBack, expectedMid = main.mid, onNotice = feedback::showNotice,
                onIdentity = remember(owner) { graph.mine.bindProfileEditor(owner) },
                onOpenWeb = ::openWeb,
            )
        }
        "spaceSetting" -> SpaceSettingScreen(graph.repository, onBack, onNotice = feedback::showNotice)
        "matchInfo" -> {
            val cid = (args["cid"] ?: args["id"])?.toLongOrNull()?.takeIf { it > 0 }
            if (cid == null) PageNotice("赛事详情", "缺少有效的赛事编号", onBack)
            else MatchInfoScreen(graph.repository, cid, onBack, navigate, settings = graph.settings)
        }
        "followed", "sameFollowing" -> {
            val mid = (args["mid"] ?: account?.mid?.toString())?.toLongOrNull()?.takeIf { it > 0 }
            if (mid == null) PageNotice("关注关系", "缺少有效的用户编号", onBack)
            else FollowRelationExtraScreen(
                repository = graph.repository,
                sameFollowing = route.name == "sameFollowing",
                mid = mid,
                name = args["name"].orEmpty(),
                onBack = onBack,
                navigate = navigate,
                onNotice = feedback::showNotice,
            )
        }
        "upowerRank" -> {
            val upMid = (args["mid"] ?: args["upMid"] ?: account?.mid?.toString())?.toLongOrNull()?.takeIf { it > 0 }
            if (upMid == null) PageNotice("充电排行", "缺少有效的 UP 主编号", onBack)
            else UpowerRankScreen(
                repository = graph.repository,
                upMid = upMid,
                privilegeType = args["privilegeType"]?.toIntOrNull(),
                onBack = onBack,
                navigate = navigate,
            )
        }
        "ssWeb" -> {
            val mid = (args["mid"] ?: account?.mid?.toString())?.toLongOrNull()?.takeIf { it > 0 }
            if (mid == null) PageNotice("合集与列表", "缺少有效的用户编号", onBack)
            else MemberSeasonSeriesScreen(graph.repository, mid, onBack, navigate)
        }
        "memberGuard" -> {
            val mid = (args["mid"] ?: account?.mid?.toString())?.toLongOrNull()?.takeIf { it > 0 }
            if (mid == null) PageNotice("大航海", "缺少有效的用户编号", onBack)
            else MemberGuardScreen(graph.repository, mid, onBack, navigate)
        }
        "bubble" -> {
            val id = args["id"]?.toLongOrNull()?.takeIf { it > 0 }
            if (id == null) PageNotice("社区动态", "缺少有效的社区编号", onBack)
            else BubbleScreen(graph.repository, id, onBack, navigate, onNotice = feedback::showNotice)
        }
        "fansMedal" -> FansMedalScreen(graph.repository, onBack, navigate, onNotice = feedback::showNotice)
        "musicDetail", "dlna", "logs" -> ToolsScreen(
            route = "/" + route.name,
            args = args,
            navigate = navigate,
            feedback = feedback,
            operationScope = graph.operationScope,
            cookieHeader = graph.sessions::cookieHeader,
            webViewCookies = { graph.sessions.webViewCookies() },
            wbiQuery = { graph.api.signWbi(it) },
            repository = graph.repository,
            settings = graph.settings,
            onBack = onBack,
        )
        "tools", "webview", "sponsorBlock", "danmakuBlock", "liveDmBlockPage" ->
            PageFrame(if (route.name == "tools") "工具" else toolTitle(route.name), onBack) {
                ToolsScreen(
                    route = "/" + route.name,
                    args = args,
                    navigate = navigate,
                    feedback = feedback,
                    operationScope = graph.operationScope,
                    cookieHeader = graph.sessions::cookieHeader,
                    webViewCookies = { graph.sessions.webViewCookies() },
                    webViewSession = main?.let { it.roleKey to it.credentialRevision },
                    wbiQuery = { graph.api.signWbi(it) },
                    repository = graph.repository,
                    settings = graph.settings,
                    onBack = onBack,
                )
            }
        else -> {
            val name = BrowseRoutes.normalize(route.name)
            if (name in BrowseRoutes.supported) {
                val density = LocalDensity.current.density
                val connection = remember(bars, density, root, bottomNavigation, preferences.hideTabBar, preferences.barHideType) {
                    rootScrollConnection(
                        bars, density, root && bottomNavigation && preferences.hideTabBar,
                        preferences.barHideType == 1, collapseHeader = false,
                    )
                }
                val sessionKey = when (name) {
                    "reply", "replyDetail", "favorite", "favoriteFolder", "message", "whisper", "later", "vote" -> replyRoleKey
                    "history" -> "$historyKey:$replyRoleKey"
                    in dynamicPages -> dynamicKey
                    "member", "following", "fans", "followGroups", "dynamicEditor", "topicSearch" -> replyRoleKey
                    else -> null
                }
                val browse: @Composable () -> Unit = { key(sessionKey) {
                    val pageApi = when (name) {
                        "history" -> remember(graph, sessionKey) { graph.apiWhileMain(replyRoleKey, historyKey) }
                        "favorite", "vote", "dynamicEditor" -> remember(graph, replyRoleKey) { mainApi(replyRoleKey) }
                        // Like articles, the report form needs the live session. The source owns page requests.
                        "dynamicDetail" -> graph.api
                        in dynamicPages, "topicSearch", "favoriteFolder", "message", "whisper", "later" -> remember(graph, replyRoleKey) {
                            graph.apiWhileMain(replyRoleKey, dynamicKey = dynamicKey)
                        }
                        else -> graph.api
                    }
                    BrowseScreen(
                        route = name, args = args, api = pageApi,
                        navigate = { target, values -> navigateFromBrowse(name, target, values) },
                        sessionKey = sessionKey,
                        dynamicFilters = dynamicFilters,
                        dataSource = when (name) {
                            "reply", "replyDetail", "dynamicDetail" -> rememberReplySource(graph, replyRoleKey, dynamicKey)
                            "member", "following", "fans", "followGroups" -> remember(graph, replyRoleKey) {
                                BiliBrowseDataSource(graph.replyRepository(replyRoleKey),
                                    blacklistSettings = graph.settings, isCurrentMain = ::isCurrentMain)
                            }
                            "message", "whisper" -> remember(graph, pageApi) {
                                BiliBrowseDataSource(BiliRepository(pageApi, operationScope = graph.operationScope),
                                    replyPreferences = { graph.settings.preferences.value },
                                    inbox = com.example.piliplus.core.data.ShareGrpc(pageApi, graph.settings::deviceBuvid))
                            }
                            else -> BrowseDataSource.Unavailable
                        },
                        currentMid = when (name) {
                            "history" -> historyAccount?.takeUnless { it.needsLogin }?.mid
                            "reply", "replyDetail", "member", "following", "fans", "followGroups", "later",
                            "dynamic", "dynamicDetail", "memberDynamics", "dynamicEditor", "topic", "topicSearch",
                            "favorite", "favoriteFolder", "favSearch", "message", "whisper", "whisperDetail", "vote" -> main?.mid
                            else -> account?.mid
                        },
                        showTopBar = false,
                        modifier = if (root) Modifier.nestedScroll(connection) else Modifier,
                        scrollActions = if (root) scrollActions else emptyFlow(),
                        searchSettings = graph.settings,
                        searchHistory = graph.history,
                        searchFeedback = feedback,
                        enablePlayAll = preferences.bool("enablePlayAll", true),
                        smallCardWidth = if (name in setOf("dynamic", "topic", "dynamicDetail", "articleList")) graph.launchNavigation.dynamicCardWidth
                            else preferences.double("smallCardWidth", 240.0).toFloat(),
                        dynamicsWaterfallFlow = graph.launchNavigation.dynamicsWaterfallFlow,
                        refreshDisplacement = preferences.double("refreshDisplacement", 20.0).toFloat(),
                        folderImage = { url, imageModifier, shape ->
                            MineImage(url, MineImages(preferences.int("defaultPicQa", 10),
                                preferences.long("reduceLuxColor", 0xffffffffL)), imageModifier, shape = shape)
                        },
                        publications = publications,
                        pickerResult = pickerResult,
                        onPickerResultConsumed = onPickerResultConsumed,
                        shareToMessage = { content, dismiss -> MainAccountMessageShare(graph, feedback, content, dismiss) },
                        onBack = if (name == "vote") null else onBack,
                    )
                } }
                if ((root && name == rootName) || name in setOf("search", "searchResult", "searchTrending", "favorite", "favoriteFolder", "later", "history", "member", "dynamicDetail", "articleList", "topic", "popularWeekly", "vote")) browse()
                else if (name == "following") key(replyRoleKey) {
                    val mid = route.followingMid(main?.mid)
                    val owner = mid != null && mid == main?.mid
                    val title = when {
                        owner -> "我的关注"
                        mid == null -> ""
                        else -> followingTitle(graph, mid, args["name"], replyRoleKey)
                    }
                    PageFrame(title, onBack, actions = {
                        if (owner) FollowListActions { target ->
                            if (isCurrentMain()) navigate(target,
                                if (target == "followSearch") mapOf("mid" to mid.toString()) else emptyMap())
                        }
                    }, content = browse)
                }
                else PageFrame(when {
                    name == "message" && args["type"] == "sys" -> "系统通知"
                    name == "dynamicEditor" && !args["id"].isNullOrBlank() -> "编辑动态"
                    else -> BrowseRoutes.title(name)
                }, onBack, actions = {
                    if (name == "replyDetail") CommentSourceButton(args["enterUri"], navigate)
                }, content = browse)
            } else PageNotice("页面", args["reason"] ?: "此页面暂未完成迁移", onBack)
        }
    }
}

@Composable
private fun MainAccountMessageShare(
    graph: AppGraph, feedback: RootFeedbackState, content: JsonObject, onDismiss: () -> Unit,
) {
    val roles by graph.sessions.roleAccounts.collectAsStateWithLifecycle()
    val main = roles[AccountRole.MAIN]?.takeUnless { it.needsLogin }
    val repository = remember(graph, main?.id) { BiliRepository(graph.apiForAccount(main?.id)) }
    MessageShareSheet(repository, main?.mid ?: 0L, graph.settings::deviceBuvid, content,
        feedback::showNotice, feedback::setRemoteLoading, onDismiss)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CommentSourceButton(enterUri: String?, navigate: (String, Map<String, String>) -> Unit) {
    val source = remember(enterUri) { DeepLinkParser.commentSource(enterUri) }
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text("前往") } }, state = rememberTooltipState(),
    ) {
        IconButton(enabled = source != null, onClick = {
            source?.let { navigate(it.route, it.arguments) }
        }) { Icon(Icons.Filled.OpenInBrowser, contentDescription = "前往") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PageFrame(
    title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}, content: @Composable () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, Modifier.testTag("page-frame-title")) },
                actions = { actions() },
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
