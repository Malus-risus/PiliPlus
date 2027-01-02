package com.example.piliplus.feature.browse

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.BiliApiClient
import kotlinx.coroutines.launch

internal fun initialFavoriteTab(args: Map<String, String>): Int =
    (args["tabIndex"] ?: args["type"])?.toIntOrNull()?.takeIf { it in FavoriteTab.entries.indices } ?: 0

private suspend fun LazyGridState.returnToTop() {
    val info = layoutInfo
    val first = info.visibleItemsInfo.firstOrNull() ?: return
    val distance = first.row.coerceAtLeast(0) * (first.size.height + info.mainAxisItemSpacing) + firstVisibleItemScrollOffset
    if (distance == 0) return
    if (!browseShouldJumpToTop(distance.toFloat(), info.viewportSize.height)) {
        scroll {
            var previous = 0f
            animate(0f, distance.toFloat(), animationSpec = browseScrollTopSpec) { value, _ ->
                scrollBy(previous - value)
                previous = value
            }
        }
    }
    scrollToItem(0)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FavoriteScreen(
    args: Map<String, String>, navigate: (String, Map<String, String>) -> Unit,
    api: BiliApiClient, mid: Long?, source: BrowseDataSource, modifier: Modifier,
    feedback: RootFeedbackState?, smallCardWidth: Float, refreshDisplacement: Float,
    image: @Composable (String, Modifier, Shape) -> Unit,
    folderResult: Map<String, String>?, onFolderResultConsumed: () -> Unit, sessionKey: String?,
) {
    val checksMain = sessionKey != null
    val vm: LibrarySearchViewModel = viewModel(key = "favorite:$mid:$sessionKey") {
        LibrarySearchViewModel.create(api, "favorite", emptyMap(), mid, source, checksMain = checksMain)
    }
    val content: FavoriteContentViewModel = viewModel(key = "favorite-content:$mid:$sessionKey") {
        FavoriteContentViewModel(FavoriteContent(api, mid, checksMain = checksMain))
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val selection by vm.selection.collectAsStateWithLifecycle()
    val navigation by vm.navigation.collectAsStateWithLifecycle()
    val pages by content.pages.collectAsStateWithLifecycle()
    val selected by content.selected.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    fun notice(text: String) {
        if (feedback != null) feedback.showNotice(text) else scope.launch { snackbar.showSnackbar(text) }
    }
    val coverImage: @Composable (String, Modifier) -> Unit = { url, bounds -> image(url, bounds, RoundedCornerShape(10.dp)) }
    val tabs = FavoriteTab.entries
    val pager = rememberPagerState(initialPage = initialFavoriteTab(args)) { tabs.size }
    val grids = tabs.map { rememberLazyGridState() }
    var cover by remember(vm) { mutableStateOf<BrowseItem?>(null) }
    LaunchedEffect(vm, folderResult, state.loading, state.loadingMore) {
        if (folderResult != null && vm.applyFavoriteFolderResult(folderResult)) onFolderResultConsumed()
    }
    LaunchedEffect(navigation) {
        navigation?.let { vm.clearNavigation(); navigate(it.first, it.second) }
    }
    LaunchedEffect(state.notice, selection.notice) {
        state.notice?.let { notice(it); vm.clearNotice() }
        selection.notice?.let { notice(it); vm.clearEditNotice() }
    }
    LaunchedEffect(pages) {
        pages.forEach { (section, page) -> page.notice?.let { notice(it); content.clearNotice(section) } }
    }
    if (selection.sorting) {
        FavoriteFolderSortScreen(state.items, selection.working, vm::cancelSort, vm::saveFolderOrder, ::notice, coverImage)
        return
    }
    Scaffold(
        modifier = modifier, snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("我的收藏") },
                navigationIcon = {
                    IconButton(onClick = { navigate("back", emptyMap()) }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                },
                actions = {
                    if (pager.currentPage == 0) {
                        IconButton(onClick = { navigate("createFav", emptyMap()) }) {
                            Icon(Icons.Filled.Add, "新建收藏夹")
                        }
                        IconButton(onClick = vm::startSort) { Icon(Icons.AutoMirrored.Filled.Sort, "收藏夹排序") }
                        IconButton(onClick = {
                            if (state.error == null) state.items.firstOrNull()?.let { folder ->
                                navigate("favSearch", mapOf(
                                    "mediaId" to folder.id, "title" to folder.title,
                                    "count" to folder.raw.str("media_count"), "type" to "1", "isOwner" to "true",
                                ))
                            }
                        }) { Icon(Icons.Outlined.Search, "搜索") }
                    }
                    Spacer(Modifier.width(6.dp))
                },
                expandedHeight = 56.dp,
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            PrimaryScrollableTabRow(selectedTabIndex = pager.currentPage, edgePadding = 0.dp, minTabWidth = 0.dp) {
                tabs.forEachIndexed { index, tab ->
                    Tab(selected = pager.currentPage == index, text = { Text(tab.title) }, onClick = {
                        scope.launch {
                            if (pager.currentPage != index) pager.animateScrollToPage(index)
                            else if (!pager.isScrollInProgress && !tab.pgc && tab != FavoriteTab.Note) {
                                grids[index].returnToTop()
                            }
                        }
                    })
                }
            }
            HorizontalPager(pager, Modifier.weight(1f)) { index ->
                val tab = tabs[index]
                if (tab == FavoriteTab.Video) {
                    FavoriteFoldersGrid(
                        state, smallCardWidth,
                        onOpen = { vm.open(it.copy(arguments = it.arguments + ("mediaId" to it.id))) },
                        onSaveCover = { cover = it }, onRefresh = { vm.refresh() }, onLoadMore = vm::loadMore,
                        coverImage = coverImage, gridState = grids[index], refreshDisplacement = refreshDisplacement,
                    )
                } else Column(Modifier.fillMaxSize()) {
                    val labels = when {
                        tab.pgc -> favoriteStatuses
                        tab == FavoriteTab.Note -> listOf("未发布笔记", "公开笔记")
                        else -> emptyList()
                    }
                    var child by rememberSaveable { mutableIntStateOf(if (tab.pgc) 1 else 0) }
                    val childGrids = labels.map { rememberLazyGridState() }
                    if (labels.isNotEmpty()) FavoriteSubTabs(labels, child) { target ->
                        if (target == child) scope.launch { childGrids[child].returnToTop() }
                        else child = target
                    }
                    val section = FavoriteSection(tab, if (tab.pgc) child + 1 else child)
                    LaunchedEffect(section) { content.show(section) }
                    key(section) {
                        FavoriteContentGrid(section, pages[section] ?: BrowseState(loading = true), selected[section],
                            content, childGrids.getOrNull(child) ?: grids[index], smallCardWidth, refreshDisplacement,
                            { url, bounds -> image(url, bounds, RoundedCornerShape(if (tab.pgc) 4.dp else 10.dp)) },
                            navigate, onSaveCover = { cover = it })
                    }
                }
            }
        }
    }
    cover?.let { BrowseCoverDialog(it, false, api, addLater = {}, onDismiss = { cover = null }) }
}

internal val favoriteStatuses = listOf("想看", "在看", "看过")

@Composable
private fun FavoriteSubTabs(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.padding(horizontal = 8.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            Box(Modifier.selectable(active, role = Role.Tab) { onSelect(index) }.padding(horizontal = 3.dp)
                .clip(RoundedCornerShape(20.dp)).background(if (active) colors.secondaryContainer else Color.Transparent)
                .height(32.dp).padding(horizontal = 13.dp), contentAlignment = Alignment.Center) {
                Text(label, fontSize = 14.sp, color = if (active) colors.onSecondaryContainer else colors.outline)
            }
        }
    }
}
