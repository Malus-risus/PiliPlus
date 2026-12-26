package com.example.piliplus.feature.browse

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.network.BiliApiClient
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

internal val browseHomeFeedRoutes = setOf("home", "hot", "zone", "pgc", "bangumi", "cinema", "liveHome")
internal val browseTabAnimation = tween<Float>(300, easing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f))

internal fun browseInitialHomeTab(tabs: List<BrowseHomeTab>, args: Map<String, String>): Int {
    val target = args["homeTab"] ?: args["tab"]
    val explicit = tabs.indexOfFirst {
        it.ordinal.toString() == target || it.name.equals(target, ignoreCase = true) ||
            target != null && it.route == BrowseRoutes.normalize(target)
    }
    return if (explicit >= 0) explicit else tabs.indexOf(BrowseHomeTab.RECOMMEND).coerceAtLeast(0)
}

internal fun browseInitialRankTab(args: Map<String, String>): Int {
    val rid = args["rid"]?.toIntOrNull()
    val season = args["season_type"]?.toIntOrNull()
    return BrowseRankTab.entries.indexOfFirst {
        if (rid != null) it.rid == rid else season != null && it.seasonType == season
    }.coerceAtLeast(0)
}

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun BrowseHomeScreen(
    args: Map<String, String>,
    navigate: (String, Map<String, String>) -> Unit,
    api: BiliApiClient,
    currentMid: Long?,
    source: BrowseDataSource,
    showTopBar: Boolean,
    modifier: Modifier,
    listState: LazyListState,
    scrollActions: Flow<BrowseScrollAction>,
) {
    val tabs = source.preferences.homeTabs
    if (tabs.isEmpty()) {
        Box(modifier.fillMaxSize())
        return
    }
    val pager = rememberPagerState(initialPage = browseInitialHomeTab(tabs, args), pageCount = { tabs.size })
    val states = tabs.map { tab ->
        key(tab) { if (tab == BrowseHomeTab.RECOMMEND) listState else rememberLazyListState() }
    }
    val reselect = remember {
        MutableSharedFlow<BrowseScrollAction>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }
    val actions = remember(scrollActions, reselect) { merge(scrollActions, reselect) }
    val scope = rememberCoroutineScope()
    val feedArgs = remember(args) { args - setOf("homeTab", "tab") }
    val childNavigate: (String, Map<String, String>) -> Unit = { target, values ->
        val rank = tabs.indexOf(BrowseHomeTab.RANK)
        if (BrowseRoutes.normalize(target) == "rank" && rank >= 0) {
            scope.launch { pager.animateScrollToPage(rank, animationSpec = browseTabAnimation) }
        } else navigate(target, values)
    }
    Column(modifier.fillMaxSize()) {
        if (showTopBar) Text("PiliPlus", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleMedium)
        if (tabs.size > 1) {
            LazyRow(
                Modifier.fillMaxWidth().padding(top = 4.dp).height(42.dp).selectableGroup(),
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                items(tabs, key = { it.ordinal }) { tab ->
                    val index = tabs.indexOf(tab)
                    val selected = pager.currentPage == index
                    Column(
                        Modifier.testTag("home-tab-" + tab.name.lowercase())
                            .selectable(selected, role = Role.Tab, onClick = {
                                if (pager.currentPage == index && !pager.isScrollInProgress) {
                                    reselect.tryEmit(BrowseScrollAction.SCROLL_TO_TOP)
                                } else scope.launch { pager.animateScrollToPage(index, animationSpec = browseTabAnimation) }
                            }).padding(horizontal = 12.dp).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(tab.label, Modifier.padding(top = 9.dp), fontSize = 14.sp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(Modifier.width(28.dp).height(3.dp).background(
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface))
                    }
                }
            }
        } else Box(Modifier.height(6.dp))
        HorizontalPager(pager, Modifier.weight(1f), key = { tabs[it].ordinal }) { page ->
            BrowseScreen(
                route = tabs[page].route, args = feedArgs, navigate = childNavigate, api = api,
                currentMid = currentMid, dataSource = source, showTopBar = false,
                showRouteLinks = false, showRefreshControl = false, showHomeTabs = false,
                listState = states[page], scrollActions = if (page == pager.currentPage) actions else emptyFlow(),
            )
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun BrowseRankScreen(
    args: Map<String, String>,
    navigate: (String, Map<String, String>) -> Unit,
    api: BiliApiClient,
    currentMid: Long?,
    source: BrowseDataSource,
    showTopBar: Boolean,
    modifier: Modifier,
    listState: LazyListState,
    scrollActions: Flow<BrowseScrollAction>,
) {
    val initial = remember(args) { browseInitialRankTab(args) }
    val tabs = BrowseRankTab.entries
    val pager = rememberPagerState(initialPage = initial, pageCount = { tabs.size })
    val states = tabs.map { tab ->
        key(tab) { if (tab.ordinal == initial) listState else rememberLazyListState() }
    }
    val reselect = remember {
        MutableSharedFlow<BrowseScrollAction>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }
    val actions = remember(scrollActions, reselect) { merge(scrollActions, reselect) }
    val scope = rememberCoroutineScope()
    Column(modifier.fillMaxSize()) {
        if (showTopBar) Text("排行榜", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.titleMedium)
        Row(Modifier.weight(1f)) {
            LazyColumn(Modifier.width(64.dp).fillMaxHeight().selectableGroup(),
                contentPadding = PaddingValues(bottom = 105.dp)) {
                items(tabs, key = { it.ordinal }) { tab ->
                    val selected = pager.currentPage == tab.ordinal
                    Box(Modifier.fillMaxWidth().testTag("rank-tab-" + tab.name.lowercase())
                        .selectable(selected, role = Role.Tab, onClick = {
                            if (selected && !pager.isScrollInProgress) reselect.tryEmit(BrowseScrollAction.SCROLL_TO_TOP)
                            else scope.launch { pager.animateScrollToPage(tab.ordinal, animationSpec = browseTabAnimation) }
                        }), contentAlignment = Alignment.Center) {
                        Text(tab.label, Modifier.padding(horizontal = 5.dp, vertical = 7.dp), fontSize = 15.sp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        if (selected) Box(Modifier.matchParentSize()) {
                            Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                        }
                    }
                }
            }
            HorizontalPager(pager, Modifier.weight(1f), userScrollEnabled = false, key = { tabs[it].ordinal }) { page ->
                val tab = tabs[page]
                BrowseScreen(
                    route = "zone", args = (args - setOf("rid", "season_type")) + tab.arguments,
                    navigate = navigate, api = api, currentMid = currentMid, dataSource = source,
                    showTopBar = false, showRouteLinks = false, showRefreshControl = false, showHomeTabs = false,
                    listState = states[page], scrollActions = if (page == pager.currentPage) actions else emptyFlow(),
                )
            }
        }
    }
}
