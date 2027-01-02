package com.example.piliplus.feature.browse

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.material.icons.outlined.PlaylistPlay
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.ViewComfy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.tools.DetailRatioButton
import com.example.piliplus.feature.tools.rememberDetailRatio
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlin.math.roundToInt
import kotlin.math.ceil

/** Commands from the original root-tab and Home-tab reselect gestures. */
enum class BrowseScrollAction { SCROLL_TO_TOP, TOP_OR_REFRESH, REFRESH }

val LocalBrowsePageActive = compositionLocalOf { true }

/** Image presentation shared with the Home header; account loading remains outside this UI. */
@Composable
fun BrowseAvatarImage(url: String, modifier: Modifier = Modifier) {
    AsyncImage(model = url, contentDescription = null, modifier = modifier.clip(CircleShape), contentScale = ContentScale.Crop)
}

/**
 * Public integration point. The default reader uses the supplied API and its bound account session.
 */
@OptIn(ExperimentalCoroutinesApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(
    route: String,
    args: Map<String, String>,
    navigate: (String, Map<String, String>) -> Unit,
    api: BiliApiClient,
    currentMid: Long? = null,
    modifier: Modifier = Modifier,
    dataSource: BrowseDataSource = BrowseDataSource.Unavailable,
    showTopBar: Boolean = true,
    showRouteLinks: Boolean = true,
    showRefreshControl: Boolean = true,
    listState: LazyListState = rememberLazyListState(),
    scrollActions: Flow<BrowseScrollAction> = emptyFlow(),
    showHomeTabs: Boolean = showRouteLinks,
    searchSettings: com.example.piliplus.core.data.SettingsRepository? = null,
    searchHistory: com.example.piliplus.core.data.LocalHistoryRepository? = null,
    searchFeedback: com.example.piliplus.core.designsystem.RootFeedbackState? = null,
    enablePlayAll: Boolean = true,
    videoReplies: Boolean = false,
    onReplyCount: ((Int) -> Unit)? = null,
    videoPositionMs: (() -> Long)? = null,
    videoFrame: (suspend () -> android.graphics.Bitmap?)? = null,
    replyOrigin: Map<String, String> = args,
    onOpenVideoThread: ((Map<String, String>) -> Unit)? = null,
    dismissVideoThread: (() -> Unit)? = null,
    pickerResult: Map<String, String>? = null,
    onPickerResultConsumed: () -> Unit = {},
    smallCardWidth: Float = 240f,
    dynamicsWaterfallFlow: Boolean = false,
    publications: DynamicPublications? = null,
    dynamicFilters: DynamicFeedFilters? = null,
    refreshDisplacement: Float = 20f,
    sessionKey: String? = null,
    folderImage: @Composable (String, Modifier, Shape) -> Unit = { url, imageModifier, shape ->
        AsyncImage(url, null, imageModifier.clip(shape), contentScale = ContentScale.Crop)
    },
    shareToMessage: (@Composable (JsonObject, () -> Unit) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    replyPreamble: (@Composable () -> Unit)? = null,
    locateMainReply: Boolean = videoReplies,
    model: BrowseViewModel? = null,
    replyHeaderState: LazyListState? = null,
    replyLayout: (@Composable (Modifier, @Composable (Modifier) -> Unit) -> Unit)? = null,
) {
    val normalized = BrowseRoutes.normalize(route)
    if (normalized == "search" || normalized == "searchResult" || normalized == "searchTrending") {
        BrowseSearchScreen(normalized, args, navigate, api, currentMid, dataSource, modifier,
            searchSettings, searchHistory, searchFeedback)
        return
    }
    if (normalized == "favorite") {
        key(currentMid, args, sessionKey) {
            FavoriteScreen(args, navigate, api, currentMid, dataSource, modifier, searchFeedback, smallCardWidth,
                refreshDisplacement, folderImage, pickerResult, onPickerResultConsumed, sessionKey)
        }
        return
    }
    if (normalized == "history") {
        key(currentMid, sessionKey) {
            HistoryScreen(api, currentMid, dataSource, sessionKey, searchHistory, searchFeedback,
                smallCardWidth, modifier, navigate, onBack)
        }
        return
    }
    if (normalized == "later") {
        key(currentMid, sessionKey) {
            LaterScreen(api, currentMid, dataSource, sessionKey, searchSettings, searchFeedback, enablePlayAll,
                smallCardWidth, modifier, navigate, onBack)
        }
        return
    }
    if (normalized == "favoriteFolder") {
        FavoriteFolderScreen(args, navigate, api, currentMid, dataSource, modifier, searchSettings, searchFeedback,
            enablePlayAll, smallCardWidth, pickerResult, onPickerResultConsumed, publications, sessionKey)
        return
    }
    val source = remember(api, dataSource, dynamicFilters, sessionKey) {
        if (dataSource === BrowseDataSource.Unavailable) BiliBrowseDataSource(BiliRepository(api),
            dynamicFilters = dynamicFilters, dynamicDetailOwner = sessionKey)
        else dataSource
    }
    if (normalized == "home" && showHomeTabs) {
        BrowseHomeScreen(args, navigate, api, currentMid, source, showTopBar, modifier, listState, scrollActions)
        return
    }
    if (normalized == "rank") {
        BrowseRankScreen(args, navigate, api, currentMid, source, showTopBar, modifier, listState, scrollActions)
        return
    }
    if (normalized == "dynamic" && showRouteLinks) {
        val initial = dynamicTabs.indexOfFirst { it.first == args["type"] }.takeIf { it >= 0 }
            ?: dynamicFilters?.defaultTab ?: 0
        val pager = rememberPagerState(initialPage = initial) { dynamicTabs.size }
        val scope = rememberCoroutineScope()
        val reselect = remember { MutableSharedFlow<BrowseScrollAction>(extraBufferCapacity = 1) }
        val actions = remember(scrollActions, reselect) { merge(scrollActions, reselect) }
        Column(modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(50.dp), verticalAlignment = Alignment.CenterVertically) {
                PrimaryScrollableTabRow(selectedTabIndex = pager.currentPage, modifier = Modifier.weight(1f),
                    edgePadding = 0.dp, minTabWidth = 0.dp, divider = {}) {
                    dynamicTabs.forEachIndexed { index, (_, label) ->
                        val selected = pager.currentPage == index
                        Tab(selected, onClick = {
                            if (selected && !pager.isScrollInProgress) reselect.tryEmit(BrowseScrollAction.SCROLL_TO_TOP)
                            else scope.launch { pager.animateScrollToPage(index, animationSpec = browseTabAnimation) }
                        }, text = { Text(label, fontSize = 13.sp) },
                            unselectedContentColor = MaterialTheme.colorScheme.onSurface)
                    }
                }
                IconButton(onClick = { navigate("dynamicEditor", emptyMap()) }, modifier = Modifier.padding(end = 9.dp)) {
                    Box(Modifier.size(34.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Add, "发布动态", Modifier.size(18.dp))
                    }
                }
            }
            val active = LocalBrowsePageActive.current
            HorizontalPager(pager, Modifier.weight(1f)) { index ->
                val type = dynamicTabs[index].first
                CompositionLocalProvider(LocalBrowsePageActive provides (active && index == pager.currentPage)) {
                    BrowseScreen("dynamic", args + ("type" to type), navigate, api, currentMid,
                        dataSource = source, showTopBar = false, showRouteLinks = false, showRefreshControl = false,
                        listState = if (index == 0) listState else rememberLazyListState(),
                        scrollActions = if (index == pager.currentPage) actions else emptyFlow(),
                        searchFeedback = searchFeedback, smallCardWidth = smallCardWidth,
                        dynamicsWaterfallFlow = dynamicsWaterfallFlow, publications = publications,
                        dynamicFilters = dynamicFilters, sessionKey = sessionKey, shareToMessage = shareToMessage)
                }
            }
        }
        return
    }
    val factory = remember(normalized, args, currentMid, source, publications) {
        BrowseViewModel.Factory(source, normalized, args, currentMid, publications)
    }
    val vm: BrowseViewModel = model ?: viewModel(
        key = normalized + ":" + args.toSortedMap().toString() + ":" + currentMid +
            ":" + (sessionKey ?: System.identityHashCode(if (dataSource === BrowseDataSource.Unavailable) api else source)),
        factory = factory,
    )
    // Equal rows from a previous session must not replace the current model's row references.
    val state = key(vm) { vm.state.collectAsStateWithLifecycle().value }
    if (normalized == "articleList") {
        ArticleListScreen(state, vm, smallCardWidth, modifier, navigate, onBack ?: { navigate("back", emptyMap()) })
        return
    }
    if (normalized == "vote") {
        VoteDialog(state, vm, navigate, searchFeedback, onBack ?: { navigate("back", emptyMap()) })
        return
    }
    val pickingTopic = normalized == "topicSearch" && args["returnTo"] == "dynamicEditor"
    val topicDetail = normalized == "topic"
    val dynamicList = vm.dynamicList
    val grid = if (dynamicList && dynamicsWaterfallFlow) rememberLazyStaggeredGridState() else null
    val topicScroll = remember(listState, grid) { TopicScroll(listState, grid) }
    val scrollable: ScrollableState = grid ?: listState
    if (normalized == "dynamic" && publications != null) {
        LaunchedEffect(vm, state.items.firstOrNull()?.rowId) {
            if (!topicScroll.collapsed && (grid?.firstVisibleItemScrollOffset ?: listState.firstVisibleItemScrollOffset) == 0) {
                grid?.requestScrollToItem(0) ?: listState.requestScrollToItem(0)
            }
        }
    }
    val topicHeader = state.topicTop?.takeIf { it.error == null }?.items?.singleOrNull()
    if (dynamicList) LoadMoreAtLastRow(state, vm, listState, grid)
    fun reloadDynamicList(sort: String? = null) {
        val sortIndex = if (topicHeader == null) 0 else 1
        if ((grid?.firstVisibleItemIndex ?: listState.firstVisibleItemIndex) >= sortIndex) {
            grid?.requestScrollToItem(sortIndex) ?: listState.requestScrollToItem(sortIndex)
        }
        if (sort == null) vm.refresh(clear = true) else vm.filters(mapOf("sort_by" to sort))
    }
    val detail = normalized == "replyDetail"
    val mainReplies = normalized == "reply"
    val replies = detail || mainReplies
    if (videoReplies) LaunchedEffect(vm, state.totalResults) {
        state.totalResults?.let { onReplyCount?.invoke(it) }
    }
    val thread = detail && args["dialog"].isNullOrBlank()
    var openDialog by rememberSaveable(vm) { mutableStateOf<String?>(null) }
    var menuItem by remember(vm) { mutableStateOf<BrowseItem?>(null) }
    var dynamicMenu by remember(vm) { mutableStateOf<BrowseItem?>(null) }
    var repost by remember(vm) { mutableStateOf<Long?>(null) }
    fun openRepost(post: BrowseItem) { repost = post.rowId }
    var dynamicCover by remember(vm) { mutableStateOf<BrowseItem?>(null) }
    fun longPressDynamic(post: BrowseItem) {
        val media = post.raw.dynamicMedia()
        if (media == null) {
            dynamicMenu = post
            return
        }
        val video = dynamicMenuBvid(post.raw)
        dynamicCover = post.copy(title = media.str("title"), cover = secureImage(media.str("cover")),
            arguments = if (video == null) emptyMap() else mapOf("bvid" to video))
    }
    var messageContent by remember(vm) { mutableStateOf<JsonObject?>(null) }
    val dynamicDetail = normalized == "dynamicDetail"
    if (dynamicDetail && pickerResult != null) LaunchedEffect(vm, pickerResult, state.loading) {
        val edited = pickerResult["editedDynamicId"]
        if (edited != null && !state.loading) {
            vm.refreshEditedDynamic(edited)
            onPickerResultConsumed()
        }
    }
    val weekly = normalized == "popularWeekly"
    val detailAuthor = if (dynamicDetail) state.items.firstOrNull { it.kind == BrowseKind.Dynamic } else null
    val detailReplies = if (detailAuthor != null) vm.dynamicReplies else null
    val tabs = vm.detailTabs
    val portrait = LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    val postScroll = if (dynamicDetail) key(args) {
        val jump = args["viewComment"] == "true" || "rootRpId" in args || "comment_root_id" in args
        rememberLazyListState(if (portrait && jump) 1 else 0)
    } else null
    val detailRatio = if (dynamicDetail && !portrait) rememberDetailRatio(searchSettings, vm.replySettings) else null
    val detailScroll = if (tabs != null && detailRatio != null) rememberScrollState() else null
    val showMenu: ((BrowseItem) -> Unit)? = if (searchSettings != null && !state.busy) ({ menuItem = it }) else null
    fun openThread(item: BrowseItem, child: String?) {
        val target = buildMap {
            putAll(item.arguments)
            replyOrigin["enterUri"]?.let { put("enterUri", it) }
            if (child != null) put("secondRpId", child)
            if (state.replyUpperMid > 0) put("upMid", state.replyUpperMid.toString())
        }
        onOpenVideoThread?.invoke(target) ?: navigate("replyDetail", target)
    }
    val articleReplies = mainReplies && locateMainReply && !videoReplies
    val rootTarget = if (mainReplies && locateMainReply) args["rootRpId"] ?: args["comment_root_id"] else null
    val childTarget = args["secondRpId"] ?: args["comment_secondary_id"] ?: args["anchor"]
    val pageActive = LocalBrowsePageActive.current
    if (pageActive && rootTarget != null && childTarget != null) {
        LaunchedEffect(vm, listState, rootTarget, childTarget, state.loading, state.error, state.items) {
            if (vm.replyTargetShown || state.loading || state.error != null) return@LaunchedEffect
            val index = state.items.indexOfFirst { it.kind == BrowseKind.Reply && it.id == rootTarget }
            if (index < 0) return@LaunchedEffect
            val root = state.items[index]
            if (articleReplies) {
                val key = browseRowKey(index, root)
                snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.key == key } }.first { it }
            }
            val current = vm.state.value
            if (current.loading || current.error != null || current.items.getOrNull(index) != root) return@LaunchedEffect
            vm.replyTargetShown = true
            openThread(root, childTarget)
        }
    }
    val threadRoot = if (thread) state.threadRoot else null
    val tree = state.replyTree?.takeIf { state.showThread }
    var parentTarget by remember(vm, state.showThread) { mutableStateOf<String?>(null) }
    val replyHighlight = if (detail || rootTarget != null && childTarget == null) {
        replyHighlight(if (mainReplies) rootTarget else childTarget.takeIf { thread }, vm, state, listState,
            hasSortHeader = thread || mainReplies, main = mainReplies, parentTarget = parentTarget) { parentTarget = null }
    } else null
    if (vm.opensPosts && pageActive) {
        DisposableEffect(vm) { onDispose { vm.cancelOpen() } }
    }
    val navigation = key(vm) { vm.navigation.collectAsStateWithLifecycle().value }
    val snackbar = remember { SnackbarHostState() }
    var prompt by remember(vm) { mutableStateOf<ActionPrompt?>(null) }
    fun requestAction(action: ActionPrompt) {
        if (action.action == "sendReply") vm.openReplyEditor(action.item) else prompt = action
    }
    var scrollPixels by rememberSaveable(normalized, args, currentMid) { mutableFloatStateOf(0f) }
    var geometry by remember(listState, normalized, args, currentMid) { mutableStateOf<BrowseScrollGeometry?>(null) }
    val measuredSizes = remember(listState, normalized, args, currentMid) { mutableMapOf<Int, Int>() }
    val localActions = remember(vm) {
        MutableSharedFlow<BrowseScrollAction>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }
    val allActions = remember(scrollActions, localActions) { merge(scrollActions, localActions) }
    val scrollConnection = remember(listState, normalized, args, currentMid) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                scrollPixels = (scrollPixels - consumed.y).coerceAtLeast(0f)
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(listState, grid, normalized, args, currentMid) {
        if (grid != null) {
            snapshotFlow { grid.canScrollBackward }.collect { if (!it) scrollPixels = 0f }
            return@LaunchedEffect
        }
        snapshotFlow {
            geometry to BrowseScrollLayout(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset,
                listState.layoutInfo.mainAxisItemSpacing,
                listState.layoutInfo.visibleItemsInfo.map { it.index to it.size })
        }.collect { (feedGeometry, layout) ->
            layout.sizes.forEach { (index, size) -> measuredSizes[index] = size }
            val measured = feedGeometry?.pixels(layout.index, layout.offset)
                ?: measuredBrowseScrollPixels(layout.index, layout.offset, layout.spacing, measuredSizes)
            if (measured != null) scrollPixels = measured
        }
    }
    LaunchedEffect(vm, state.notice) {
        state.notice?.let {
            if ((replies || dynamicDetail || normalized == "dynamicEditor" || dynamicList || normalized == "whisperDetail" ||
                    normalized == "message" || normalized == "whisper") && searchFeedback != null) searchFeedback.showNotice(it)
            else snackbar.showSnackbar(it)
            vm.clearNotice()
        }
    }
    LaunchedEffect(vm, navigation, pageActive) {
        navigation?.takeIf { it == vm.navigation.value }?.let {
            if (!vm.opensPosts || pageActive) navigate(it.first, it.second)
            vm.clearNavigation()
        }
    }
    LaunchedEffect(vm, listState, grid, allActions) {
        suspend fun jumpToTop() {
            grid?.scrollToItem(0) ?: listState.scrollToItem(0)
            scrollPixels = 0f
        }
        collectBrowseScrollActions(
            actions = allActions,
            position = {
                BrowseScrollPosition(scrollPixels,
                    grid?.layoutInfo?.viewportSize?.height ?:
                        (listState.layoutInfo.viewportEndOffset - listState.layoutInfo.viewportStartOffset),
                    if (grid != null) !grid.canScrollBackward
                    else listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0)
            },
            jumpToTop = { jumpToTop() },
            animateToTop = { pixels, spec ->
                scrollable.scroll {
                    var previous = 0f
                    animate(0f, pixels, animationSpec = spec) { value, _ ->
                        val consumed = scrollBy(previous - value)
                        scrollPixels = (scrollPixels + consumed).coerceAtLeast(0f)
                        previous = value
                    }
                }
                jumpToTop()
            },
            refresh = { vm.refresh() },
        )
    }
    val body: @Composable (Modifier) -> Unit = { bodyModifier ->
        Scaffold(
            modifier = bodyModifier,
            topBar = {
                if (topicDetail) TopicAppBar(topicHeader, state.topicTop?.loading == true,
                    state.topicTop?.items?.singleOrNull()?.title ?: args["name"].orEmpty(),
                    topicScroll, vm, navigate, onBack ?: { navigate("back", emptyMap()) })
                else if ((weekly || normalized == "member") && onBack != null) TopAppBar(
                    expandedHeight = 56.dp,
                    title = { Text(state.header?.title ?: BrowseRoutes.title(normalized), Modifier.testTag("page-frame-title")) },
                    actions = {
                        if (normalized == "member") state.items.singleOrNull()?.let { author ->
                            IconButton(onClick = {
                                navigate("memberSearch", mapOf("mid" to author.id, "uname" to author.title))
                            }) { Icon(Icons.Outlined.Search, "搜索") }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                    },
                ) else if (dynamicDetail && onBack != null) TopAppBar(
                    expandedHeight = 56.dp,
                    actions = {
                        if (detailRatio != null) {
                            DetailRatioButton(detailRatio)
                            Spacer(Modifier.width(16.dp))
                        }
                    },
                    title = {
                        val threshold = with(LocalDensity.current) { 55.dp.toPx() }
                        val scroll = postScroll.takeIf { tabs != null } ?: listState
                        val showAuthor by remember(scroll, detailScroll, threshold) {
                            derivedStateOf {
                                if (detailScroll != null) detailScroll.value > threshold
                                else scroll.firstVisibleItemIndex > 0 || scroll.firstVisibleItemScrollOffset > threshold
                            }
                        }
                        val alpha by animateFloatAsState(if (showAuthor) 1f else 0f, tween(300, easing = LinearEasing), label = "author")
                        detailAuthor?.let { item ->
                            val hidden = if (showAuthor) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }
                            DynamicAuthor(item, navigate, { dynamicMenu = item }, Modifier.then(hidden)
                                .padding(end = 12.dp).graphicsLayer { this.alpha = alpha }, interactive = showAuthor)
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
            floatingActionButton = {
                if (topicDetail) {
                    val slide by animateFloatAsState(if (scrollable.lastScrolledForward) 1f else 0f,
                        tween(100), label = "participate")
                    ExtendedFloatingActionButton(
                        onClick = vm::participateInTopic,
                        modifier = Modifier.graphicsLayer { translationY = size.height * slide },
                        icon = { Icon(Icons.Outlined.Tag, null, Modifier.size(20.dp)) },
                        text = { Text("参与话题") },
                    )
                } else if (mainReplies && replyLayout == null && "sendReply" in vm.capabilities) {
                    val scroll = replyHeaderState?.takeIf { it.firstVisibleItemIndex == 0 } ?: listState
                    val slide by animateFloatAsState(if (scroll.lastScrolledForward) 1f else 0f,
                        tween(100), label = "reply")
                    FloatingActionButton(onClick = { vm.openReplyEditor(null) },
                        modifier = Modifier.graphicsLayer { translationY = size.height * slide }) {
                        Icon(Icons.AutoMirrored.Filled.Reply, if (videoReplies) "发表评论" else "评论")
                    }
                }
            },
            contentWindowInsets = if (showTopBar || weekly || topicDetail || normalized == "member") ScaffoldDefaults.contentWindowInsets else WindowInsets(0, 0, 0, 0),
        ) { padding ->
            if (normalized == "message" && args["type"] == "sys") {
                SystemNoticeList(state, vm, listState, navigate, Modifier.padding(padding).consumeWindowInsets(padding))
            } else if (normalized == "dynamicEditor") {
                DynamicEditor(args, state, vm, navigate, publications, pickerResult, onPickerResultConsumed,
                    showTopBar, Modifier.padding(padding).consumeWindowInsets(padding))
            } else if (detailAuthor != null && tabs != null) {
                val post = detailAuthor
                val author = post.raw.obj("modules").obj("module_author")
                val replyArgs = detailReplies?.arguments.orEmpty().toMutableMap().apply {
                    if (author.number("mid") > 0) {
                        put("uploaderMid", author.str("mid"))
                        put("uploaderName", author.str("name"))
                        put("uploaderFace", post.cover)
                    }
                }
                val panel: @Composable () -> Unit = {
                    BrowseCard(post, normalized, currentMid, vm, navigate, ::openRepost,
                        onDynamicMore = { dynamicMenu = post }, onDynamicLongPress = ::longPressDynamic) { prompt = it }
                }
                var selected by rememberSaveable(tabs.id) { mutableIntStateOf(1) }
                val repostScroll = key(tabs.id, 0) { rememberLazyListState() }
                val likeScroll = key(tabs.id, 2) { rememberLazyListState() }
                val active = when (selected) {
                    0 -> tabs.reposts
                    2 -> tabs.likes
                    else -> null
                }
                val scroll = when (selected) {
                    0 -> repostScroll
                    2 -> likeScroll
                    else -> listState
                }
                val header = postScroll.takeIf { portrait }
                val layout: @Composable (Modifier, @Composable (Modifier) -> Unit) -> Unit = { area, repliesContent ->
                    val comments = detailReplies?.let { key(it) { it.state.collectAsStateWithLifecycle().value } }
                    val page = active?.let { key(it) { it.state.collectAsStateWithLifecycle().value } }
                    fun refreshTab() {
                        if (active != null) active.load(refresh = true)
                        else if (detailReplies == null) {
                            if (!state.loading) vm.refresh()
                        } else if (comments?.loading == false && !comments.loadingMore) detailReplies.refresh()
                    }
                    PullToRefreshBox(isRefreshing = page?.refreshing ?: (comments?.loading == true && comments.items.isNotEmpty()),
                        onRefresh = ::refreshTab, modifier = area) {
                        PostAndReplies(Modifier.fillMaxSize(), header, panel) { bodyArea ->
                            Column(bodyArea) {
                                DynamicTabBar(tabs, comments?.totalResults, selected) { index ->
                                    if (index != selected) selected = index
                                    else {
                                        // Flutter attaches the nested header in portrait and both panes in landscape.
                                        if (header == null || !header.canScrollForward) scroll.requestScrollToItem(0)
                                        if (header != null) refreshTab()
                                    }
                                }
                                if (active != null && page != null) key(active) {
                                    DynamicList(active, page, scroll, navigate)
                                } else repliesContent(Modifier.fillMaxSize())
                            }
                        }
                    }
                }
                val comments: @Composable (Modifier) -> Unit = { pane ->
                    if (detailReplies == null) {
                        layout(pane) { area ->
                            LazyColumn(area, state = listState) { items(12) { VideoReplySkeleton() } }
                        }
                    } else BrowseScreen("reply", replyArgs, navigate, api, currentMid, pane, source,
                        showTopBar = false, showRouteLinks = false, showRefreshControl = false,
                        listState = scroll,
                        searchSettings = searchSettings, searchFeedback = searchFeedback,
                        sessionKey = sessionKey, locateMainReply = active == null, model = detailReplies,
                        replyHeaderState = header, replyLayout = layout)
                }
                var hideActions by remember(tabs) { mutableStateOf(false) }
                val actionScroll = remember(tabs) {
                    object : NestedScrollConnection {
                        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                            if (source == NestedScrollSource.UserInput && available.y != 0f) hideActions = available.y < 0f
                            return Offset.Zero
                        }
                    }
                }
                BoxWithConstraints(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).nestedScroll(actionScroll)) {
                    val sidePadding = (maxWidth / 2 - smallCardWidth.dp).coerceAtLeast(0.dp)
                    if (detailScroll == null || detailRatio == null) comments(Modifier.fillMaxSize().padding(horizontal = sidePadding))
                    else Row(Modifier.fillMaxSize().padding(horizontal = sidePadding / 4)) {
                        val ratio = detailRatio.value
                        Column(Modifier.weight(ratio).fillMaxHeight().verticalScroll(detailScroll)) { panel() }
                        comments(Modifier.weight(1f - ratio).fillMaxHeight())
                    }
                    val slide by animateFloatAsState(if (hideActions) 1f else 0f, tween(100), label = "dynamic actions")
                    val showBar = remember(vm) { vm.replySettings.bool("showDynActionBar", true) }
                    Column(Modifier.align(Alignment.BottomEnd).graphicsLayer { translationY = size.height * slide }
                        .navigationBarsPadding(), horizontalAlignment = Alignment.End) {
                        if ("sendReply" in vm.capabilities) {
                            FloatingActionButton(onClick = { detailReplies?.openReplyEditor(null) },
                                modifier = Modifier.padding(16.dp)) {
                                Icon(Icons.AutoMirrored.Filled.Reply, "评论")
                            }
                        }
                        if (showBar) Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .08f))
                            DynamicActions(post, vm, ::openRepost) { header?.requestScrollToItem(1) }
                        }
                    }
                }
            } else {
                val background = if (topicHeader != null) Modifier.topicBackground(topicScroll, padding) else Modifier
                Column(background.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                    val homeFeed = normalized in browseHomeFeedRoutes
                    if (normalized != "whisper" && !topicDetail) BrowseControls(normalized, args, state, vm, navigate, showTopBar, showRouteLinks && !pickingTopic,
                        showRefreshControl && !homeFeed && !replies && !weekly && !pickingTopic && !dynamicList,
                        listState.takeIf { pickingTopic }) { prompt = it }
                    if (!homeFeed && !replies && !dynamicList && normalized != "whisper" && (state.loading || state.busy)) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (homeFeed) {
                        BrowseFeedList(normalized, state, vm, navigate, listState,
                            Modifier.weight(1f).nestedScroll(scrollConnection),
                            onGeometry = { geometry = it }, onTopAndRefresh = {
                                localActions.tryEmit(BrowseScrollAction.SCROLL_TO_TOP)
                                vm.refresh()
                            }, api = api)
                    } else if (dynamicList) {
                        PullToRefreshBox(isRefreshing = state.loading && state.items.isNotEmpty(),
                            onRefresh = { vm.refresh() }, modifier = Modifier.weight(1f).nestedScroll(scrollConnection)) {
                            DynamicFeedList(state, vm, topicScroll, topicHeader, smallCardWidth, normalized, ::reloadDynamicList) { item ->
                                BrowseCard(item, normalized, currentMid, vm, navigate, ::openRepost,
                                    onDynamicMore = { dynamicMenu = item }, onDynamicLongPress = ::longPressDynamic) { prompt = it }
                            }
                        }
                    } else {
                        val rows: @Composable (Modifier) -> Unit = { listModifier -> LazyColumn(
                            modifier = listModifier.nestedScroll(scrollConnection),
                            state = listState,
                            contentPadding = PaddingValues(if (replies || normalized == "whisper") 0.dp else 12.dp),
                            verticalArrangement = Arrangement.spacedBy(if (replies) 0.dp else 10.dp),
                        ) {
                            if (normalized == "whisper") item(key = "inbox-feeds") {
                                InboxFeeds(state.feedUnread, vm, navigate)
                            }
                            state.header?.let { header ->
                                if (weekly) {
                                    if (!state.loading && state.error == null && header.raw.obj("config").isNotEmpty()) {
                                        stickyHeader(key = "header") {
                                            WeeklyEditionHeader(header, vm::selectWeeklyEdition)
                                        }
                                    }
                                } else {
                                    item(key = "header") {
                                        BrowseCard(header, normalized, currentMid, vm, navigate, ::openRepost) { prompt = it }
                                    }
                                }
                            }
                            if (threadRoot != null) {
                                item(key = "thread-root:" + threadRoot.id) {
                                    Column {
                                        ThreadRow(threadRoot, currentMid, vm, navigate, root = true, onMore = showMenu, prompt = ::requestAction)
                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 7.dp),
                                            thickness = 6.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.1f),
                                        )
                                    }
                                }
                            }
                            if (thread) stickyHeader(key = "thread-sort") {
                                ReplySortHeader(state, vm, detail = true)
                            }
                            if (articleReplies) stickyHeader(key = "reply-sort") {
                                ReplySortHeader(state, vm, detail = false, dynamicReplies = replyLayout != null)
                            } else if (mainReplies) item(key = "reply-sort") {
                                ReplySortHeader(state, vm, detail = false, videoReplies = videoReplies)
                            }
                            if (replies && state.loading && state.items.isEmpty()) {
                                items(if (detail) 8 else if (videoReplies) 5 else if (articleReplies) 12 else 10) { VideoReplySkeleton() }
                            }
                            state.error?.let { error ->
                                item(key = "error") {
                                    OutlinedCard(Modifier.fillMaxWidth()) {
                                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(error, color = MaterialTheme.colorScheme.error)
                                            OutlinedButton(onClick = vm::retry) { Text("重试") }
                                        }
                                    }
                                }
                            }
                            if (state.items.isEmpty() && !state.loading && state.error == null && state.foldToken == null) {
                                item(key = "empty") {
                                    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(if (replies) "还没有评论" else "暂无内容", style = MaterialTheme.typography.titleMedium)
                                        TextButton(onClick = { vm.refresh() }) { Text("刷新") }
                                    }
                                }
                            }
                            if (tree != null) {
                                items(tree.rows, key = { "tree:" + it.item.id }) { node ->
                                    val toggle: (() -> Unit)? = if (node.hasChildren) ({ vm.toggleCollapse(node.item.id) }) else null
                                    val highlight = replyHighlight?.takeIf { it.first == node.item.id.toLongOrNull() }?.second
                                    Box(Modifier.background(highlight ?: Color.Transparent)) {
                                        ReplyThreadIndent(node.depth, toggle,
                                            if (node.depth > 0) ({ parentTarget = node.parentId }) else null) {
                                            ThreadRow(node.item, currentMid, vm, navigate, node = node, toggle = toggle,
                                                onMore = showMenu.takeIf { node.reason == null }, prompt = ::requestAction)
                                        }
                                    }
                                }
                            }
                            val rows = when {
                                tree != null -> emptyList()
                                threadRoot == null -> state.items
                                else -> state.items.subList(1, state.items.size)
                            }
                            itemsIndexed(rows, key = ::browseRowKey) { _, item ->
                                if (mainReplies) {
                                    val highlight = replyHighlight?.takeIf { it.first == item.id.toLongOrNull() }?.second
                                    Box(Modifier.background(highlight ?: Color.Transparent)) {
                                        ThreadRow(item, currentMid, vm, navigate, onOpenThread = { openThread(item, it) },
                                            onMore = showMenu, prompt = ::requestAction)
                                    }
                                } else if (detail) {
                                    val highlight = replyHighlight?.takeIf { it.first == item.id.toLongOrNull() }?.second
                                    val dialogId = firstText(item.raw.str("dialog_str"), item.raw.str("dialog"))
                                    val parentId = firstText(item.raw.str("parent_str"), item.raw.str("parent"))
                                    Box(Modifier.background(highlight ?: Color.Transparent)) {
                                        ThreadRow(item, currentMid, vm, navigate, dialogue = !thread, onDialog = when {
                                            thread && dialogId != item.id && (dialogId.toLongOrNull() ?: 0) > 0 -> ({ openDialog = dialogId })
                                            !thread && parentId != item.arguments["root"] && (parentId.toLongOrNull() ?: 0) > 0 -> ({
                                                if (state.items.any { it.id == parentId }) parentTarget = parentId
                                                else vm.missingReplyParent()
                                            })
                                            else -> null
                                        }, onMore = showMenu, prompt = ::requestAction)
                                    }
                                } else if (normalized == "whisperDetail" && item.chatShare != null) {
                                    ChatShareCard(item.chatShare, onOpen = { vm.open(item) }, coverImage = folderImage)
                                } else {
                                    val displayItem = if (pickingTopic && item.kind == BrowseKind.Topic) {
                                        item.copy(destination = "back", arguments = mapOf(
                                            "topicId" to item.arguments.getOrDefault("id", item.id), "topicName" to item.title,
                                        ))
                                    } else item
                                    BrowseCard(displayItem, normalized, currentMid, vm, navigate, ::openRepost,
                                        highlight = replyHighlight?.takeIf { it.first == displayItem.id.toLongOrNull() }?.second,
                                        onDynamicLongPress = ::longPressDynamic,
                                        onDynamicMore = if (displayItem.kind == BrowseKind.Dynamic &&
                                            displayItem.raw.obj("modules").obj("module_author").isNotEmpty()) {
                                            { dynamicMenu = displayItem }
                                        } else null,
                                    ) { prompt = it }
                                }
                            }
                            if (replies) {
                                if (!state.loading && state.error == null && state.foldToken != null) {
                                    item(key = "folded-replies") {
                                        Box(Modifier.fillMaxWidth().height(125.dp), contentAlignment = Alignment.TopCenter) {
                                            Text(state.foldText.orEmpty(), Modifier.fillMaxWidth()
                                                .clickable(enabled = !state.loadingMore && !state.fetchingThread,
                                                    onClick = vm::loadFold).padding(vertical = 12.dp),
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                                        }
                                    }
                                } else if (!state.loading && state.error == null && state.items.isNotEmpty()) item(key = "thread-footer") {
                                    if (state.hasMore && !state.threadConfirmation && !state.fetchingThread) {
                                        LaunchedEffect(vm, state.page, state.cursor) { vm.loadMore() }
                                    }
                                    Box(Modifier.fillMaxWidth().height(125.dp), contentAlignment = Alignment.Center) {
                                        Text(if (state.hasMore) "加载中..." else "没有更多了", fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.outline)
                                    }
                                }
                            } else if (state.loadingMore) {
                                item(key = "loadingMore") {
                                    Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center) {
                                        CircularProgressIndicator(Modifier.size(28.dp))
                                    }
                                }
                            } else if (state.hasMore && !state.loading && state.error == null) {
                                item(key = "more") {
                                    if (pickingTopic && state.items.isNotEmpty()) {
                                        LaunchedEffect(vm, state.page, state.cursor) { vm.loadMore() }
                                    } else OutlinedButton(onClick = vm::loadMore, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
                                }
                            } else if (!weekly && state.items.isNotEmpty() && state.error == null) {
                                item(key = "end") {
                                    Text("已经到底了", Modifier.fillMaxWidth().padding(16.dp),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        } }
                        if (replyLayout != null) replyLayout(Modifier.weight(1f), rows)
                        else if (weekly || normalized == "whisper" ||
                            replies && !state.showThread && replyPreamble == null) {
                            PullToRefreshBox(isRefreshing = state.loading && state.items.isNotEmpty(),
                                onRefresh = { vm.refresh() },
                                modifier = Modifier.weight(1f)) {
                                rows(Modifier.fillMaxSize())
                            }
                        } else PostAndReplies(Modifier.weight(1f), replyHeaderState, replyPreamble, rows)
                    }
                    if (normalized == "whisperDetail") {
                        TextComposer("发送私信", state.busy, "sendMessage" in vm.capabilities) { text ->
                            vm.perform("sendMessage", values = mapOf("message" to text))
                        }
                    }
                }
            }
        }
    }
    if (!detail) body(modifier)
    else Box(modifier.fillMaxSize().clipToBounds()) {
        val dismissDialog = { openDialog = null }
        BackHandler(openDialog != null, onBack = dismissDialog)
        val covered = if (openDialog != null) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier
        Box(covered.fillMaxSize()) {
            if (dismissVideoThread == null) body(Modifier)
            else VideoReplyThreadSheet("评论详情", dismissVideoThread) { body(Modifier) }
        }
        openDialog?.let { dialog ->
            VideoReplyThreadSheet("对话列表", dismissDialog) {
                // A dialogue has its own cursor and scroll target, independent of the opening deep link.
                val dialogArgs = args - listOf("secondRpId", "comment_secondary_id", "anchor") + ("dialog" to dialog)
                BrowseScreen("replyDetail", dialogArgs, navigate, api, currentMid = currentMid,
                    sessionKey = sessionKey,
                    dataSource = source, showTopBar = false, showRouteLinks = false, showRefreshControl = false,
                    searchSettings = searchSettings, searchFeedback = searchFeedback, videoPositionMs = videoPositionMs,
                    replyOrigin = replyOrigin)
            }
        }
    }
    val pageApi = (source as? BiliBrowseDataSource)?.replyApi ?: api
    if (searchSettings != null) (vm.replyReport.item ?: menuItem)?.let { item ->
        val main = mainReplies && item.id == item.arguments["root"]
        val chain = if (thread && item.id != threadRoot?.id) state.parentChain(item) else emptyList()
        ReplyMenu(item, currentMid, state.replyUpperMid.takeIf { it > 0 } ?: args["upMid"]?.toLongOrNull() ?: 0L,
            main, chain, replyOrigin, pageApi, searchSettings, vm.replySettings, navigate,
            dismiss = { menuItem = null },
            remove = { vm.removeReply(item) },
            deleted = { vm.perform("deleteReply", item) },
            pinned = { vm.pinReply(item, it) },
            notice = vm::replyNotice,
            report = vm.replyReport, reportApi = api, feedback = searchFeedback, sessionKey = sessionKey)
    }
    dynamicCover?.let { cover ->
        BrowseCoverDialog(cover, false, pageApi, addLater = { vm.perform("addLater", cover) }, onDismiss = { dynamicCover = null })
    }
    dynamicMenu?.let { item ->
        DynamicAuthorMenu(
            item = item,
            onAddLater = if ("addLater" in vm.capabilities) { bvid ->
                vm.perform("addLater", item.copy(arguments = mapOf("bvid" to bvid)))
            } else null,
            onMessage = if (shareToMessage != null) { content -> messageContent = content } else null,
            onBlock = dynamicFilters?.let { filters -> { vm.temporarilyBlockDynamic(item, filters) } },
            onEdit = if (dynamicDetail && item.ownedDynamic(currentMid)) {
                { vm.editDynamic(item) }
            } else null,
            onRemove = if (item.canDeleteDynamic(normalized, currentMid) && "deleteDynamic" in vm.capabilities) {
                { prompt = ActionPrompt("deleteDynamic", "确定删除该动态?", item, message = "", confirm = "确定") }
            } else null,
            onNotice = { searchFeedback?.showNotice(it) ?: vm.replyNotice(it) },
            dismiss = { dynamicMenu = null },
        )
    }
    if (publications != null && searchFeedback != null) repost?.let { rowId ->
        val post = state.items.firstOrNull { it.rowId == rowId } ?: return@let
        PostRepostSheet(post, currentMid ?: 0L, post.dynamicComment(detailReplies?.arguments),
            navigate, publications, searchFeedback, onPublished = { vm.reposted(post) }, onDismiss = { repost = null })
    }
    messageContent?.let { shareToMessage?.invoke(it) { messageContent = null } }
    if (state.threadConfirmation) AlertDialog(
        onDismissRequest = { vm.confirmThread(false) },
        title = { Text("是否加载全部评论以显示线程化评论？") },
        text = { Text("这将消耗一定流量\n且可能导致IP或账号风控") },
        confirmButton = { TextButton(onClick = { vm.confirmThread(true) }) { Text("确认") } },
        dismissButton = { TextButton(onClick = { vm.confirmThread(false) }) { Text("取消") } },
    )
    if (replies) vm.editor.collectAsStateWithLifecycle().value?.let { editor ->
        ReplyEditor(editor, state, vm, pageApi, searchSettings, args, navigate, videoPositionMs, videoFrame)
    }
    prompt?.let {
        ActionDialog(it, vm.capabilities, state.busy, onDismiss = { prompt = null }) { values ->
            vm.perform(it.action, it.item, it.values + values)
            prompt = null
        }
    }
}

@Composable
private fun VideoReplyThreadSheet(title: String, dismiss: () -> Unit, content: @Composable () -> Unit) {
    var height by remember { mutableFloatStateOf(0f) }
    var drag by remember { mutableFloatStateOf(0f) }
    val onDismiss by rememberUpdatedState(dismiss)
    val fling = with(LocalDensity.current) { 700.dp.toPx() }
    val headerDrag = Modifier.draggable(
        state = rememberDraggableState { drag = (drag + it).coerceIn(0f, height) },
        orientation = Orientation.Vertical,
        onDragStopped = { velocity ->
            if (velocity > fling || velocity >= -fling && drag > height / 2) onDismiss()
            else animate(drag, 0f, animationSpec = tween(150)) { value, _ -> drag = value }
        },
    )
    Column(Modifier.fillMaxSize().onSizeChanged { height = it.height.toFloat() }
        .graphicsLayer { translationY = drag }
        .background(MaterialTheme.colorScheme.surface)
        // Block touches to the covered pane without consuming child gestures.
        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
        ReplySheetHeader(title, headerDrag, dismiss)
        Box(Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun ReplySheetHeader(title: String, modifier: Modifier = Modifier, dismiss: () -> Unit) {
    Box(modifier.fillMaxWidth().height(45.dp)) {
        Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f))
            IconButton(onClick = dismiss) { Icon(Icons.Outlined.Close, "关闭", Modifier.size(20.dp)) }
        }
        HorizontalDivider(Modifier.align(Alignment.BottomCenter), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .1f))
    }
}

@Composable
private fun PostAndReplies(
    modifier: Modifier, header: LazyListState?, post: (@Composable () -> Unit)?,
    content: @Composable (Modifier) -> Unit,
) {
    if (header == null || post == null) {
        content(modifier)
        return
    }
    // The body must collapse even when there are too few replies to scroll.
    val collapse = remember(header) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y >= 0) return Offset.Zero
                return Offset(0f, -header.dispatchRawDelta(-available.y))
            }
        }
    }
    LazyColumn(modifier.fillMaxSize(), state = header) {
        item(key = "post") { post() }
        item(key = "comments") { content(Modifier.fillParentMaxSize().nestedScroll(collapse)) }
    }
}

@Composable
private fun replyHighlight(
    initial: String?, vm: BrowseViewModel, state: BrowseState, list: LazyListState, hasSortHeader: Boolean, main: Boolean,
    parentTarget: String?, onParentShown: () -> Unit,
): Pair<Long, Color>? {
    val target = (parentTarget ?: initial)
        ?.toLongOrNull()?.takeIf { it > 0 } ?: return null
    var highlight by remember(vm, parentTarget) { mutableStateOf<Float?>(null) }
    val tree = state.replyTree?.takeIf { state.showThread }
    val index = remember(target, state.items, tree) {
        if (tree != null) {
            val row = tree.rows.indexOfFirst { it.item.id.toLongOrNull() == target }
            if (row >= 0 && state.threadRoot != null) row + 1 else row
        } else state.items.indexOfFirst {
            it.kind == BrowseKind.Reply && it.id.toLongOrNull() == target && (main || it.arguments["root"]?.toLongOrNull() != target)
        }
    }
    val position = index + (if (state.header != null) 1 else 0) + (if (hasSortHeader) 1 else 0)
    LaunchedEffect(list, vm, parentTarget, position, state.loading, state.error) {
        if (index < 0) {
            if (parentTarget != null) onParentShown()
            return@LaunchedEffect
        }
        if ((parentTarget == null && vm.replyTargetShown) || state.loading || state.error != null) return@LaunchedEffect
        snapshotFlow { list.layoutInfo }.first {
            it.totalItemsCount > position && it.viewportSize.height > it.beforeContentPadding + it.afterContentPadding
        }
        list.scrollToItem(position)
        val layout = list.layoutInfo
        val row = layout.visibleItemsInfo.firstOrNull { it.index == position } ?: return@LaunchedEffect
        val space = layout.viewportSize.height - layout.beforeContentPadding - layout.afterContentPadding - row.size
        val pinned = layout.visibleItemsInfo.firstOrNull { it.key == "thread-sort" || (main && it.key == "reply-sort" && it.offset <= 0) }
        val visibleTop = pinned?.let { it.offset + it.size } ?: 0
        list.scrollToItem(position, -maxOf(visibleTop, (space * 0.25f).roundToInt()))
        if (parentTarget == null) vm.replyTargetShown = true
        highlight = 0f
    }
    if (highlight != null) LaunchedEffect(vm, parentTarget) {
        try {
            animate(0f, 1f, animationSpec = tween(200, delayMillis = 800, easing = LinearEasing)) { value, _ ->
                highlight = value
            }
        } finally { highlight = null }
        if (parentTarget != null) onParentShown()
    }
    val colors = MaterialTheme.colorScheme
    return highlight?.let { target to lerp(colors.inverseOnSurface, colors.surface, it) }
}

private data class ActionPrompt(
    val action: String,
    val title: String,
    val item: BrowseItem? = null,
    val fields: List<Pair<String, String>> = emptyList(),
    val values: Map<String, String> = emptyMap(),
    val message: String = "确认后将更新此内容。",
    val confirm: String = "确认",
)

@Composable
private fun ThreadRow(
    item: BrowseItem, currentMid: Long?, vm: BrowseViewModel, navigate: (String, Map<String, String>) -> Unit,
    root: Boolean = false, node: ReplyTreeNode? = null, toggle: (() -> Unit)? = null,
    dialogue: Boolean = false, onDialog: (() -> Unit)? = null,
    onOpenThread: ((String?) -> Unit)? = null,
    onMore: ((BrowseItem) -> Unit)? = null,
    prompt: (ActionPrompt) -> Unit,
) {
    val actions = vm.capabilities
    ReplyDetailItem(
        item, currentMid, navigate,
        onReply = if ("sendReply" in actions) ({ vm.openReplyEditor(item) }) else null,
        onLike = if ("likeReply" in actions) ({ vm.perform("likeReply", item) }) else null,
        onDelete = if (!root && "deleteReply" in actions) ({
            prompt(ActionPrompt("deleteReply", "删除这条评论？", item))
        }) else null,
        reason = node?.reason, collapsed = node?.collapsed ?: 0, onToggle = toggle,
        dialogue = dialogue, onDialog = onDialog,
        onOpenThread = onOpenThread, onMore = onMore,
        divider = !root && node == null, preferences = vm.replySettings,
    )
}

@Composable
private fun ReplySortHeader(
    state: BrowseState, vm: BrowseViewModel, detail: Boolean,
    videoReplies: Boolean = false, dynamicReplies: Boolean = false,
) {
    val key = if (detail) "threadSort" else "sort"
    val hot = state.filters[key]?.let { it == "1" } ?: !detail
    val secondary = MaterialTheme.colorScheme.secondary
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
        .padding(start = 12.dp, end = 6.dp, top = 2.5.dp, bottom = 2.5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val title = when {
            detail -> state.totalResults?.let { "相关回复共${shortCount(it.toLong())}条" }.orEmpty()
            !videoReplies && !dynamicReplies -> "${shortCount(state.totalResults?.toLong() ?: 0L)}条回复"
            state.featuredReplies -> "精选评论"
            hot -> "最热评论"
            else -> "最新评论"
        }
        if (detail) {
            Text(title, fontSize = 13.sp)
            IconButton(onClick = vm::toggleThread, modifier = Modifier.padding(horizontal = 6.dp).size(40.dp)) {
                Icon(Icons.Outlined.ViewComfy, "线程化展示", Modifier.size(22.dp), tint = MaterialTheme.colorScheme.outline)
            }
            val progress = state.threadProgress
            if (progress > 0f && progress < 1f) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.weight(1f).clip(CircleShape),
                    gapSize = 0.dp, drawStopIndicator = {})
            } else Spacer(Modifier.weight(1f))
        } else if (videoReplies) Text(title, Modifier.weight(1f), fontSize = 13.sp)
        else Text(title, Modifier.weight(1f))
        TextButton(enabled = !state.featuredReplies, onClick = {
            if (!state.loading && !state.loadingMore) vm.filters(mapOf(key to if (hot) "0" else "1"))
        }, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Icon(Icons.AutoMirrored.Filled.Sort, null, Modifier.size(16.dp), tint = secondary)
            Spacer(Modifier.width(4.dp))
            val label = when {
                detail -> if (hot) "按热度" else "按时间"
                state.featuredReplies -> "精选"
                hot -> "最热"
                else -> "最新"
            }
            Text(label, fontSize = 13.sp, color = secondary)
        }
    }
}

@Composable
internal fun LibraryPlayAllButton(
    vm: BrowseViewModel, settings: com.example.piliplus.core.data.SettingsRepository,
    enablePlayAll: Boolean, onPlay: () -> Unit,
) {
    val slide by animateFloatAsState(if (enablePlayAll) 0f else .75f, tween(120), label = "play-all")
    ExtendedFloatingActionButton(
        modifier = Modifier.graphicsLayer { translationX = size.width * slide }
            .pointerInput(vm, enablePlayAll) {
                var distance = 0f
                detectHorizontalDragGestures(
                    onDragStart = { distance = 0f },
                    onDragEnd = {
                        if (distance != 0f && (distance < 0f) != enablePlayAll)
                            vm.setPlayAll(settings, distance < 0f)
                    },
                ) { change, delta -> change.consume(); distance += delta }
            },
        onClick = {
            if (!enablePlayAll) vm.setPlayAll(settings, true)
            else onPlay()
        },
        icon = { Icon(Icons.Outlined.PlaylistPlay, null) },
        text = { Text("播放全部") },
    )
}

@Composable
private fun BrowseControls(
    route: String,
    args: Map<String, String>,
    state: BrowseState,
    vm: BrowseViewModel,
    navigate: (String, Map<String, String>) -> Unit,
    showTopBar: Boolean,
    showRouteLinks: Boolean,
    showRefreshControl: Boolean,
    topicPicker: LazyListState?,
    prompt: (ActionPrompt) -> Unit,
) {
    val links = when (route) {
        "home", "hot", "rank", "zone", "pgc", "bangumi", "cinema", "liveHome" ->
            BrowseHomeTab.entries.map { it.route to it.label }
        "popularWeekly", "popularPrecious" -> emptyList()
        "subscription" -> listOf(
            "favorite" to "收藏", "later" to "稍后看", "history" to "历史", "subscription" to "订阅",
        )
        "member", "memberVideos", "memberDynamics", "following", "fans", "followGroups", "blacklist" -> listOf(
            "member" to "主页", "memberVideos" to "投稿", "memberDynamics" to "动态",
            "following" to "关注", "fans" to "粉丝", "followGroups" to "分组",
        )
        "message", "whisperDetail" -> listOf("message" to "消息", "whisper" to "私信")
        "topicSearch" -> listOf("dynamic" to "动态", "topicSearch" to "发现话题", "dynamicEditor" to "发布")
        else -> emptyList()
    }
    if (showRouteLinks && links.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(links) { (target, label) ->
            FilterChip(selected = target == route, onClick = { navigate(target, args.filterKeys { it == "mid" }) }, label = { Text(label) })
        }
    }
    val searchable = route in setOf("memberVideos", "topicSearch")
    if (searchable) {
        var query by rememberSaveable(route, args["keyword"]) { mutableStateOf(args["keyword"].orEmpty()) }
        if (topicPicker != null) LaunchedEffect(vm, query) {
            if (query != state.filters["keyword"].orEmpty()) {
                if (query.isNotEmpty()) kotlinx.coroutines.delay(300)
                vm.filters(mapOf("keyword" to query))
                topicPicker.scrollToItem(0)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                query, { query = it }, Modifier.weight(1f),
                label = { Text(if (topicPicker != null) "搜索话题" else "关键词") },
                trailingIcon = if (topicPicker != null && query.isNotEmpty()) {
                    { IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, "清空") } }
                } else null,
                singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = if (topicPicker == null) KeyboardActions(onSearch = { vm.filters(mapOf("keyword" to query.trim())) })
                    else KeyboardActions.Default,
            )
            if (topicPicker == null) TextButton(onClick = { vm.filters(mapOf("keyword" to query.trim())) }) { Text("搜索") }
        }
    }
    when (route) {
        "message" -> FilterRow(state.filters["type"] ?: "reply", listOf(
            "reply" to "回复我的", "at" to "@我", "like" to "收到的赞", "sys" to "系统通知",
        )) { if (it == "sys") navigate("/sysMsg", emptyMap()) else vm.filters(mapOf("type" to it)) }
    }
    if (showTopBar || showRefreshControl || route == "followGroups") Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (showTopBar) {
            Text(firstText(args["name"].orEmpty(), BrowseRoutes.title(route)), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        } else {
            Spacer(Modifier.weight(1f))
        }
        when (route) {
            "followGroups" -> TextButton(onClick = {
                prompt(ActionPrompt("createGroup", "新建关注分组", fields = listOf("name" to "分组名")))
            }, enabled = "createGroup" in vm.capabilities) { Text("新建") }
        }
        if (showRefreshControl) TextButton(onClick = { vm.refresh() }, enabled = !state.loading) { Text("刷新") }
    }
}

private fun browseRowKey(index: Int, item: BrowseItem) = "$index:${item.kind}:${item.id}"

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DynamicFeedList(
    state: BrowseState, vm: BrowseViewModel, scroll: TopicScroll, header: BrowseItem?,
    smallCardWidth: Float, route: String, reload: (String?) -> Unit, card: @Composable (BrowseItem) -> Unit,
) {
    val grid = scroll.grid
    val width = smallCardWidth.takeIf { it in 150f..500f }?.times(2) ?: 480f
    val topic = route == "topic"
    val padding = PaddingValues(bottom = if (route == "dynamic") 100.dp else 0.dp)
    val showSort = topic && state.topicSortOptions.isNotEmpty()
    // A late header must not anchor the old first sort key above the viewport.
    val sortKey = if (header == null) "topic-sort-first" else "topic-sort"
    val sort: @Composable () -> Unit = {
        TopicSortRow(state.filters["sort_by"] ?: "0", state.topicSortOptions, reload)
    }
    val empty = state.items.isEmpty() && !state.loading
    val count = if (state.items.isEmpty() && state.loading) 10 else state.items.size
    val rowKey: (Int) -> Any = { index -> state.items.getOrNull(index)?.rowId ?: "skeleton:$index" }
    val row: @Composable (Int) -> Unit = { index ->
        val item = state.items.getOrNull(index)
        when {
            item == null -> BrowseFeedSkeleton(false, Modifier, "dynamic")
            item.hiddenDynamic -> Spacer(Modifier.height(0.dp))
            topic && item.isTopicFold -> {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp).background(MaterialTheme.colorScheme.outline.copy(alpha = .05f))
                    .clickable(enabled = !state.loading && !state.loadingMore, role = Role.Button) { vm.loadTopicFold(item) }
                    .padding(vertical = 10.dp), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(item.title)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp))
                }
            }
            topic && item.kind == BrowseKind.Text -> Text(item.title)
            else -> card(item)
        }
    }
    if (grid == null) {
        LazyColumn(Modifier.fillMaxSize(), state = scroll.list, contentPadding = padding,
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (header != null) item("header") { TopicHeader(header, scroll, vm, state.topicTop?.loading != true) }
            if (showSort) stickyHeader(key = sortKey) { sort() }
            if (empty) item("dynamic-error") {
                BrowseFeedError(state.error, Modifier.widthIn(max = width.dp)) { reload(null) }
            }
            items(count, key = rowKey) { index -> Box(Modifier.widthIn(max = width.dp).fillMaxWidth()) { row(index) } }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = ceil(maxWidth.value / (width + 4f)).toInt().coerceAtLeast(1)
        val cellWidth = (maxWidth - 4.dp * (columns - 1)) / columns
        val density = LocalDensity.current
        var sortHeight by remember(density) { mutableIntStateOf(with(density) { 38.dp.roundToPx() }) }
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(columns), state = grid, modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(4.dp), contentPadding = padding,
        ) {
            if (header != null) item("header", span = StaggeredGridItemSpan.FullLine) {
                TopicHeader(header, scroll, vm, state.topicTop?.loading != true)
            }
            if (showSort) item(sortKey, span = StaggeredGridItemSpan.FullLine) {
                Spacer(Modifier.height(with(density) { sortHeight.toDp() }))
            }
            if (empty) item("dynamic-error", span = StaggeredGridItemSpan.FullLine) {
                BrowseFeedError(state.error) { reload(null) }
            }
            items(count, key = rowKey) { index ->
                if (state.items.isEmpty()) {
                    Box(Modifier.padding(bottom = 4.dp).height(cellWidth / 1.6f + 50.dp).clipToBounds()) { row(index) }
                } else row(index)
            }
        }
        // Staggered grids have no stickyHeader. Reserve a full line and move the single control with the header.
        if (showSort) Box(Modifier.offset { IntOffset(0, scroll.topicRow?.bottom?.coerceAtLeast(0) ?: 0) }
            .onSizeChanged { sortHeight = it.height }) { sort() }
    }
}

@Composable
private fun TopicSortRow(selected: String, options: List<Pair<String, String>>, onSelect: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val textSize = with(LocalDensity.current) { 13.dp.toSp() }
    Row(Modifier.fillMaxWidth().background(colors.surface).padding(start = 12.dp, top = 6.dp, bottom = 6.dp)) {
        Row(Modifier.selectableGroup().clip(CircleShape).border(1.dp, colors.outlineVariant, CircleShape)) {
            options.forEachIndexed { index, (value, label) ->
                if (index > 0) Spacer(Modifier.width(1.dp).height(26.dp).background(colors.outlineVariant))
                val active = selected == value
                Box(Modifier.background(if (active) colors.secondaryContainer else colors.surface)
                    .selectable(active, role = Role.RadioButton) { onSelect(value) }
                    .widthIn(min = 54.dp).heightIn(min = 26.dp), contentAlignment = Alignment.Center) {
                    Text(label, color = if (active) colors.onSecondaryContainer else colors.onSurface,
                        fontSize = textSize, lineHeight = textSize)
                }
            }
        }
    }
}

@Composable
private fun FilterRow(selected: String, options: List<Pair<String, String>>, onSelect: (String) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(options) { (value, label) ->
            FilterChip(selected = value == selected, onClick = { onSelect(value) }, label = { Text(label) })
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun BrowseCard(
    item: BrowseItem,
    route: String,
    currentMid: Long?,
    vm: BrowseViewModel,
    navigate: (String, Map<String, String>) -> Unit,
    onRepost: (BrowseItem) -> Unit,
    highlight: Color? = null,
    onDynamicMore: (() -> Unit)? = null,
    onDynamicLongPress: ((BrowseItem) -> Unit)? = null,
    prompt: (ActionPrompt) -> Unit,
) {
    val clickable = when {
        item.kind == BrowseKind.Dynamic -> {
            val canOpen = route != "dynamicDetail" || item.raw.str("type") in setOf(
                "DYNAMIC_TYPE_AV", "DYNAMIC_TYPE_UGC_SEASON", "DYNAMIC_TYPE_PGC_UNION", "DYNAMIC_TYPE_PGC",
                "DYNAMIC_TYPE_LIVE", "DYNAMIC_TYPE_LIVE_RCMD", "DYNAMIC_TYPE_MEDIALIST", "DYNAMIC_TYPE_COURSES_SEASON",
            )
            val press = onDynamicLongPress?.let { action -> { action(item) } }
            if (canOpen) Modifier.combinedClickable(onClick = { vm.open(item) }, onLongClick = press)
            else if (press != null) {
                val show by rememberUpdatedState(press)
                Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { show() }) }
                    .semantics { onLongClick { show(); true } }
            } else Modifier
        }
        item.destination != null -> Modifier.clickable { navigate(item.destination, item.arguments) }
        else -> Modifier
    }
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (item.kind == BrowseKind.Dynamic && item.raw.obj("modules").obj("module_author").isNotEmpty()) {
                DynamicAuthor(item, navigate, onDynamicMore)
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.cover.isNotBlank()) {
                    val avatar = item.kind in setOf(BrowseKind.Member, BrowseKind.Dynamic, BrowseKind.Reply, BrowseKind.Message)
                    AsyncImage(
                        model = item.cover, contentDescription = item.title,
                        modifier = if (avatar) Modifier.size(48.dp).clip(CircleShape) else Modifier.width(116.dp).height(74.dp),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(Modifier.width(12.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    if (item.subtitle.isNotBlank()) Text(item.subtitle, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (item.kind == BrowseKind.Dynamic) {
                DynamicContent(item, route == "dynamicDetail", navigate) {
                    vm.open(item.copy(arguments = item.arguments + ("viewComment" to "false")))
                }
            } else if (item.content.isNotBlank()) {
                SelectionContainer {
                    Text(item.content, maxLines = if (route == "replyDetail") Int.MAX_VALUE else 8,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (item.pictures.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(item.pictures) { url ->
                        AsyncImage(model = url, contentDescription = "内容图片", modifier = Modifier.width(180.dp).height(150.dp),
                            contentScale = ContentScale.Fit)
                    }
                }
            }
            CardActions(item, route, currentMid, vm, navigate, onRepost, prompt)
        }
    }
    if (item.kind == BrowseKind.Dynamic && vm.dynamicList) {
        Column(Modifier.fillMaxWidth().then(clickable)) {
            content()
            val fold = item.raw.at("modules", "module_fold") as? JsonObject
            if (fold != null) DynamicFold(fold, route == "dynamic") { vm.unfoldDynamic(item) }
            HorizontalDivider(thickness = 8.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .05f))
        }
    } else OutlinedCard(
        Modifier.fillMaxWidth().then(clickable),
        colors = if (highlight == null) CardDefaults.outlinedCardColors()
            else CardDefaults.outlinedCardColors(containerColor = highlight),
    ) { content() }
}

@Composable
private fun DynamicFold(fold: JsonObject, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    HorizontalDivider(color = colors.outlineVariant.copy(alpha = .1f))
    val action = if (enabled) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
    Row(Modifier.fillMaxWidth().then(action).padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        val users = fold.list("users")
        if (users.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                users.forEach { user ->
                    val avatar = if (users.size == 1) Modifier.size(20.4.dp) else
                        Modifier.size(22.dp).border(1.dp, colors.surface, CircleShape).padding(.8.dp)
                    BrowseAvatarImage(secureImage(user.str("face")), avatar)
                }
            }
            Spacer(Modifier.width(5.dp))
        }
        Text(fold.str("statement", "展开"), fontSize = 13.sp, lineHeight = 13.sp, color = colors.outline)
        Icon(Icons.Outlined.KeyboardArrowDown, null, Modifier.size(19.dp), tint = colors.outline)
    }
}

@Composable
private fun DynamicActions(
    entry: BrowseItem, vm: BrowseViewModel, onRepost: (BrowseItem) -> Unit, jumpToComment: (() -> Unit)? = null,
) {
    val stats = entry.raw.obj("modules").obj("module_stat")
    val liked = entry.dynamicLike.flag("status") == true
    Row(Modifier.fillMaxWidth()) {
        ArticleStatButton("转发", Icons.Outlined.IosShare, stats.articleStat("forward"), Modifier.weight(1f)) {
            onRepost(entry)
        }
        if (jumpToComment != null) {
            val context = LocalContext.current
            ArticleStatButton("分享", Icons.Outlined.Share, null, Modifier.weight(1f)) {
                context.shareDynamic(entry.id, vm::replyNotice)
            }
        }
        if (jumpToComment != null || entry.id.isNotBlank()) {
            ArticleStatButton("评论", Icons.Outlined.ChatBubbleOutline, stats.articleStat("comment"), Modifier.weight(1f)) {
                if (jumpToComment != null) jumpToComment()
                else vm.open(entry.copy(destination = "dynamicDetail", arguments = mapOf("id" to entry.id, "viewComment" to "true")))
            }
        }
        TextButton(onClick = { vm.perform("likeDynamic", entry) }, modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 4.dp), enabled = "likeDynamic" in vm.capabilities) {
            val color = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
            Icon(if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                if (liked) "已赞" else "点赞", Modifier.size(16.dp), tint = color)
            Spacer(Modifier.width(8.dp))
            Text(entry.dynamicLike.str("count").toLongOrNull()?.let(::shortCount) ?: "点赞", color = color, maxLines = 1)
        }
    }
}

@Composable
private fun CardActions(
    entry: BrowseItem,
    route: String,
    currentMid: Long?,
    vm: BrowseViewModel,
    navigate: (String, Map<String, String>) -> Unit,
    onRepost: (BrowseItem) -> Unit,
    prompt: (ActionPrompt) -> Unit,
) {
    if (entry.kind == BrowseKind.Dynamic) {
        val modules = entry.raw.obj("modules")
        val author = modules.obj("module_author")
        val dynamic = modules.obj("module_dynamic")
        if (route != "dynamicDetail") DynamicInteraction(modules, navigate)
        val voteId = dynamic.textAt("additional", "vote", "vote_id")
        if (voteId.isNotBlank()) {
            AssistChip(onClick = { navigate("vote", mapOf("id" to voteId, "dynamicId" to entry.id)) }, label = { Text("投票") })
        }
        if (author.str("type") != "AUTHOR_TYPE_NORMAL" && author.str("mid").isNotBlank()) {
            AssistChip(onClick = { navigate("member", mapOf("mid" to author.str("mid"))) }, label = { Text("UP 主") })
        }
        if (route != "dynamicDetail") DynamicActions(entry, vm, onRepost)
        return
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (entry.kind) {
            BrowseKind.Video -> {
                item {
                    AssistChip(onClick = { vm.perform("addLater", entry) }, enabled = "addLater" in vm.capabilities, label = { Text("稍后看") })
                }
            }
            BrowseKind.Member -> {
                if (route == "member" && entry.id == currentMid?.toString()) {
                    item {
                        FilledTonalButton(onClick = { navigate("editProfile", emptyMap()) }) { Text("编辑资料") }
                    }
                } else if (entry.id != currentMid?.toString()) {
                    item {
                        AssistChip(onClick = { vm.perform("follow", entry) }, enabled = "follow" in vm.capabilities, label = { Text("关注") })
                    }
                    item {
                        AssistChip(onClick = { prompt(ActionPrompt("unfollow", "取消关注此用户？", entry)) },
                            enabled = "unfollow" in vm.capabilities, label = { Text("取消关注") })
                    }
                    item {
                        AssistChip(onClick = { prompt(ActionPrompt(if (route == "blacklist") "unblock" else "block",
                            if (route == "blacklist") "解除屏蔽？" else "屏蔽此用户？", entry)) },
                            enabled = (if (route == "blacklist") "unblock" else "block") in vm.capabilities,
                            label = { Text(if (route == "blacklist") "解除屏蔽" else "屏蔽") })
                    }
                    item {
                        AssistChip(onClick = { navigate("whisperDetail", mapOf("talkerId" to entry.id, "name" to entry.title)) }, label = { Text("私信") })
                    }
                }
            }
            BrowseKind.Reply -> {
                item {
                    AssistChip(onClick = { vm.perform("likeReply", entry) }, enabled = "likeReply" in vm.capabilities, label = { Text("点赞") })
                }
                item {
                    AssistChip(onClick = { prompt(ActionPrompt("sendReply", "回复 " + entry.title, entry,
                        fields = listOf("message" to "内容"), values = mapOf("parent" to entry.id,
                            "root" to entry.arguments.getOrDefault("root", entry.id)))) },
                        enabled = "sendReply" in vm.capabilities, label = { Text("回复") })
                }
                val memberMid = entry.raw.textAt("member", "mid")
                if (memberMid.isNotBlank()) item {
                    AssistChip(onClick = { navigate("member", mapOf("mid" to memberMid)) }, label = { Text("用户主页") })
                }
                if (memberMid == currentMid?.toString()) item {
                    AssistChip(onClick = { prompt(ActionPrompt("deleteReply", "删除这条评论？", entry)) },
                        enabled = "deleteReply" in vm.capabilities, label = { Text("删除") })
                }
            }
            BrowseKind.Message -> {
                if (route == "whisper") item {
                    AssistChip(onClick = { prompt(ActionPrompt("deleteSession", "删除此会话？", entry)) },
                        enabled = "deleteSession" in vm.capabilities, label = { Text("删除会话") })
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun TextComposer(label: String, busy: Boolean, available: Boolean, onSend: (String) -> Unit) {
    var text by rememberSaveable(label) { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(text, { text = it }, Modifier.weight(1f), label = { Text(label) }, maxLines = 4)
        TextButton(onClick = { onSend(text.trim()) }, enabled = text.isNotBlank() && available && !busy) { Text("发送") }
    }
}

@Composable
private fun ActionDialog(
    prompt: ActionPrompt,
    capabilities: Set<String>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (Map<String, String>) -> Unit,
) {
    var values by rememberSaveable(prompt) { mutableStateOf(prompt.values) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(prompt.title) },
        text = if (prompt.message.isEmpty() && prompt.fields.isEmpty()) null else {
            {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (prompt.fields.isEmpty()) Text(prompt.message)
                    prompt.fields.forEach { (key, label) ->
                        OutlinedTextField(values[key].orEmpty(), { values = values + (key to it) },
                            label = { Text(label) }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(values) },
                enabled = prompt.action in capabilities && !busy &&
                    prompt.fields.all { values[it.first]?.isNotBlank() == true || it.first == "intro" },
            ) { Text(prompt.confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun DynamicOption(labels: List<String>, selected: Int, enabled: Boolean, select: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled) { Text(labels[selected]) }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            labels.forEachIndexed { index, label ->
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    expanded = false
                    select(index)
                })
            }
        }
    }
}

private const val DYNAMIC_TITLE_LIMIT = 20

private val dynamicBodySaver = listSaver<ReplyDraft, Any>(
    save = { listOf(it.value.text, it.value.selection.start, it.value.selection.end) + it.blocks },
    restore = {
        ReplyDraft(value = TextFieldValue(it[0] as String, TextRange(it[1] as Int, it[2] as Int)),
            blocks = it.drop(3).map { block -> block as ReplyBlock })
    },
)

@Composable
private fun DynamicEditor(
    args: Map<String, String>, state: BrowseState, vm: BrowseViewModel,
    navigate: (String, Map<String, String>) -> Unit,
    publications: DynamicPublications?,
    topicResult: Map<String, String>?, onTopicConsumed: () -> Unit, showTopBar: Boolean, modifier: Modifier,
) {
    val original = vm.originalBody
    val pictures = vm.originalPictures
    if (original == null || pictures == null) {
        Text("动态数据无效", modifier, color = MaterialTheme.colorScheme.error)
        return
    }
    var body by rememberSaveable(vm, stateSaver = dynamicBodySaver) { mutableStateOf(original) }
    var title by rememberSaveable(vm, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(args["title"].orEmpty()))
    }
    var focusPending by rememberSaveable(vm) { mutableStateOf(true) }
    var topicId by rememberSaveable(args["topicId"]) { mutableStateOf(args["topicId"].orEmpty()) }
    var topicName by rememberSaveable(args["topicName"]) { mutableStateOf(args["topicName"].orEmpty()) }
    val vote = body.vote
    var addingVote by rememberSaveable(vm) { mutableStateOf(false) }
    state.pendingVote?.let { (id, name) ->
        LaunchedEffect(vm, id) {
            body = body.insertVote(id, name)
            addingVote = false
            vm.voteInserted()
        }
    }
    var privatePost by rememberSaveable { mutableStateOf(args["private"] == "1") }
    var comments by rememberSaveable(vm) { mutableStateOf(if (args["closeComments"] == "1") 1 else 0) }
    var retained by rememberSaveable(vm) { mutableStateOf(pictures.indices.toList()) }
    val images = remember(retained, pictures) { retained.map { secureImage(pictures[it].str("img_src")) } }
    var preview by remember { mutableStateOf<Int?>(null) }
    preview?.let { BrowseImagePreview(images, it) { preview = null } }
    if (addingVote && vote == null) {
        val duration = rememberSaveable(vm) { defaultVoteDurationSeconds().toString() }
        ActionDialog(
            ActionPrompt("createVote", "创建投票", fields = listOf("title" to "投票标题", "options" to "选项（每行一个）"),
                values = mapOf("duration" to duration)),
            vm.capabilities, state.busy, onDismiss = { if (!state.busy) addingVote = false },
        ) { vm.perform("createVote", values = it) }
    }
    LaunchedEffect(topicResult) {
        if (topicResult != null) {
            topicId = topicResult.getValue("topicId")
            topicName = topicResult.getValue("topicName")
            onTopicConsumed()
        }
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showTopBar) item { Text(if (args["id"].isNullOrBlank()) "发布动态" else "编辑动态", style = MaterialTheme.typography.headlineSmall) }
        if (args["id"].isNullOrBlank() && !args["repostId"].isNullOrBlank()) item {
            Text("正在转发一条动态", style = MaterialTheme.typography.bodySmall)
        }
        item {
            val hasTopic = topicId.isNotBlank()
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { navigate("topicSearch", mapOf("returnTo" to "dynamicEditor")) },
                    modifier = Modifier.weight(1f, fill = false),
                    enabled = !state.busy,
                    border = if (hasTopic) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = .2f)),
                    contentPadding = PaddingValues(horizontal = if (hasTopic) 0.dp else 12.dp, vertical = 12.dp),
                ) {
                    Icon(Icons.Outlined.Tag, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(if (hasTopic) topicName else "选择话题")
                }
                if (hasTopic) IconButton(enabled = !state.busy, onClick = { topicId = ""; topicName = "" }) {
                    Icon(Icons.Outlined.Close, "移除话题", Modifier.size(16.dp))
                }
            }
        }
        item {
            val colors = MaterialTheme.colorScheme
            val style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold, color = colors.onSurface)
            BasicTextField(
                value = title,
                onValueChange = { next ->
                    val limited = next.text.limitInputCharacters(DYNAMIC_TITLE_LIMIT)
                    // At the limit, inserting before the last character must not discard the suffix.
                    when {
                        next.text == title.text || limited == next.text -> title = next
                        !title.selection.collapsed || title.text.limitInputCharacters(DYNAMIC_TITLE_LIMIT - 1) == title.text ->
                            title = next.copy(text = limited)
                    }
                },
                modifier = Modifier.fillMaxWidth(), enabled = !state.busy, singleLine = true,
                textStyle = style, cursorBrush = SolidColor(colors.primary),
                decorationBox = { input ->
                    Box {
                        if (title.text.isEmpty()) Text("标题，选填20字", style = style, color = colors.outline.copy(alpha = .7f))
                        input()
                    }
                },
            )
        }
        item {
            val focus = remember { FocusRequester() }
            if (focusPending) LaunchedEffect(focus) {
                kotlinx.coroutines.delay(300)
                focusPending = false
                focus.requestFocus()
            }
            ReplyInput(body, "说点什么吧", focus, !state.busy, Modifier, Int.MAX_VALUE) { body = it }
        }
        if (images.isNotEmpty()) item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(images) { index, url ->
                    val pictureIndex = retained[index]
                    val remove = { retained = retained - pictureIndex }
                    Box {
                        AsyncImage(url, "图片 ${index + 1}", Modifier.height(100.dp).widthIn(min = 48.dp)
                            .combinedClickable(onClick = { preview = index }, onLongClick = if (state.busy) null else remove))
                        IconButton(remove, Modifier.align(Alignment.TopEnd), enabled = !state.busy) {
                            Icon(Icons.Outlined.Close, "移除图片 ${index + 1}")
                        }
                    }
                }
            }
        }
        if (args["id"].isNullOrBlank()) item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (vote?.voteId == null) {
                    AssistChip(
                        onClick = { addingVote = true },
                        enabled = !state.busy && "createVote" in vm.capabilities,
                        label = { Text("添加投票") },
                    )
                } else {
                    AssistChip(onClick = { navigate("vote", mapOf("id" to vote.voteId)) }, label = { Text("已附加投票") })
                    TextButton(enabled = !state.busy, onClick = {
                        body = body.insert("", range = TextRange(vote.start, vote.end))
                    }) { Text("移除投票") }
                }
            }
        }
        item {
            Column {
                DynamicOption(listOf("允许评论", "关闭评论", "精选评论"), comments, !state.busy) { comments = it }
                DynamicOption(listOf("所有人可见", "仅自己可见"), if (privatePost) 1 else 0, !state.busy) {
                    privatePost = it == 1
                }
            }
        }
        item {
            Button(
                onClick = {
                    vm.publishDynamic(body, retained, mapOf(
                        "title" to title.text, "topicId" to topicId,
                        "topicName" to topicName,
                        "private" to if (privatePost) "1" else "0",
                        "closeComments" to if (comments == 1) "1" else "0",
                        "chooseComments" to if (comments == 2) "1" else "0",
                    ), publications)
                },
                enabled = body.message.isNotBlank() && "publishDynamic" in vm.capabilities && !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (state.busy) "正在发布" else "发布") }
        }
        if ("publishDynamic" !in vm.capabilities) item {
            Text("发布功能暂不可用", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
