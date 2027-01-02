package com.example.piliplus.feature.browse

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image as ComposeImage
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.Card
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.piliplus.core.network.BiliApiClient
import kotlin.math.ceil
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
internal fun LoadMoreAtLastRow(
    state: BrowseState, vm: BrowseViewModel, listState: LazyListState,
    grid: LazyStaggeredGridState? = null,
    loadMore: () -> Unit = vm::loadMore,
) {
    val lastKey = state.items.lastOrNull()?.rowId ?: return
    if (!state.hasMore || state.loading) return
    // Flutter builds hidden rows at zero height. A grid may omit them from its visible item list.
    val visibleKey = state.items.lastOrNull { !it.hiddenDynamic }?.rowId
    val onLastRow by rememberUpdatedState(loadMore)
    // A cached row can leave and re-enter the viewport without leaving composition.
    LaunchedEffect(vm, listState, grid, lastKey, visibleKey) {
        snapshotFlow {
            visibleKey == null || (grid?.layoutInfo?.visibleItemsInfo?.any { it.key == visibleKey }
                ?: listState.layoutInfo.visibleItemsInfo.any { it.key == visibleKey })
        }.collect { visible -> if (visible) onLastRow() }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun BrowseFeedList(
    route: String,
    state: BrowseState,
    vm: BrowseViewModel,
    navigate: (String, Map<String, String>) -> Unit,
    listState: LazyListState,
    modifier: Modifier,
    onGeometry: (BrowseScrollGeometry) -> Unit,
    onTopAndRefresh: () -> Unit,
    api: BiliApiClient,
) {
    val preferences = vm.preferences
    val horizontal = route == "hot" || route == "zone"
    val pgc = route in setOf("pgc", "bangumi", "cinema")
    val live = route == "liveHome"
    var firstFrame by rememberSaveable { mutableStateOf(false) }
    var cover by remember { mutableStateOf<BrowseItem?>(null) }
    val cardWidth = when {
        horizontal -> preferences.smallCardWidth * 2
        pgc -> preferences.smallCardWidth * .6f
        live -> preferences.smallCardWidth
        else -> preferences.recommendCardWidth
    }
    val spacing = if (horizontal) 2.dp else 8.dp
    val crossSpacing = if (horizontal) 0.dp else 8.dp
    val top = state.sections.firstOrNull { it.id == "liveTop" }?.takeIf { it.refreshVersion > 0 }
    val follow = top
        ?: state.sections.firstOrNull { it.id == "liveFollow" }
    val areas = top
        ?: state.sections.firstOrNull { it.id == "liveAreas" }
    val tags = state.sections.firstOrNull { it.id == "liveTags" }
    val pgcFollow = state.sections.firstOrNull { it.id == "pgcFollow" }
    val timeline = state.sections.firstOrNull { it.id == "pgcTimeline" }
    val cards = remember(state.items, state.lastRecommendAt) {
        buildList<BrowseItem?> {
            addAll(state.items)
            state.lastRecommendAt?.takeIf { it in 0..size }?.let { add(it, null) }
        }
    }
    BoxWithConstraints(modifier.padding(horizontal = if (!horizontal && !pgc) 12.dp else 0.dp)
        .clip(RoundedCornerShape(if (!horizontal && !pgc) 10.dp else 0.dp))) {
        val horizontalPadding = if (pgc) 12.dp else 0.dp
        val availableWidth = (maxWidth - horizontalPadding * 2).coerceAtLeast(1.dp)
        val columns = ceil(availableWidth.value / (cardWidth + crossSpacing.value)).toInt().coerceAtLeast(1)
        val cellWidth = (availableWidth - crossSpacing * (columns - 1)) / columns
        val density = LocalDensity.current
        val fontScale = density.fontScale
        val cellHeight = when {
            horizontal -> 110.dp
            pgc -> cellWidth / .75f + (50 * fontScale).dp
            else -> cellWidth / 1.6f + (90 * fontScale).dp
        }
        val rows = remember(cards, columns) { cards.chunked(columns) }
        val followWidth = (preferences.smallCardWidth / 2).dp
        val followHeight = followWidth / .75f + (50 * fontScale).dp
        val followTitleHeight = maxOf(48.dp, (24 * fontScale).dp)
        val timelineHeight = followWidth / .75f + (96 * fontScale).dp
        val liveAreaHeight = maxOf(26.dp, (10 + 14 * fontScale).dp) + 16.dp
        val liveFollowHeight = if (follow?.items.isNullOrEmpty()) maxOf(22.dp, (20 * fontScale).dp) + 8.dp
            else maxOf(22.dp, (20 * fontScale).dp) + 16.dp + (60 + 12 * fontScale).dp
        val gridTop = when { horizontal -> 7.dp; !pgc && !live -> 8.dp
            live && state.loading && state.items.isEmpty() -> 8.dp; else -> 0.dp }
        var measuredHeaders by remember(maxWidth, fontScale) { mutableStateOf(emptyMap<String, Int>()) }
        fun headerModifier(id: String) = Modifier.onSizeChanged {
            if (measuredHeaders[id] != it.height) measuredHeaders = measuredHeaders + (id to it.height)
        }
        val headers = buildList<Pair<String, Dp?>> {
            if (route == "hot" && preferences.showHotRcmd) add("hotEntrances" to (51 + 17 * fontScale).dp)
            if (live && follow?.count != null) add("liveFollow" to liveFollowHeight)
            if (live && areas != null) add("liveAreas" to liveAreaHeight)
            if (live && !tags?.filters.isNullOrEmpty()) add("liveTags" to (18 + 13 * fontScale).dp)
            if (pgcFollow != null) add("pgcFollow" to followTitleHeight + followHeight)
            if (timeline != null) add("pgcTimeline" to timelineHeight)
            if (pgc) add("pgcRecommendTitle" to maxOf(26.dp, (24 * fontScale).dp) + 20.dp)
            if (gridTop > 0.dp) add("gridTop" to gridTop)
            if (state.error != null) add("error" to null)
        }
        val skeletonRows = (10 + columns - 1) / columns
        val geometry = BrowseScrollGeometry(
            prefix = headers.map { (id, height) -> height?.let { with(density) { it.roundToPx() } } ?: measuredHeaders[id] },
            rowHeight = with(density) { cellHeight.roundToPx() }, rowSpacing = with(density) { spacing.roundToPx() },
            rows = if (state.items.isEmpty() && state.loading && !pgc) skeletonRows else rows.size,
        )
        SideEffect { onGeometry(geometry) }
        LaunchedEffect(state.liveSelectionVersion) {
            if (live && state.liveSelectionVersion > 0) {
                val areaIndex = headers.indexOfFirst { it.first == "liveAreas" }.coerceAtLeast(0)
                val offset = with(density) { (liveAreaHeight - (26 + 14 * fontScale).dp).roundToPx() }.coerceAtLeast(0)
                if (listState.firstVisibleItemIndex > areaIndex ||
                    listState.firstVisibleItemIndex == areaIndex && listState.firstVisibleItemScrollOffset > offset) {
                    listState.scrollToItem(areaIndex, offset)
                }
            }
        }
        val headerCount = headers.size
        val lastRow = headerCount + rows.size - 1
        LaunchedEffect(listState, vm, state.items.size, lastRow) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= lastRow } == true }
                .distinctUntilChanged().collect { nearEnd ->
                    if (nearEnd && vm.state.value.items.isNotEmpty()) vm.loadMore()
                }
        }
        PullToRefreshBox(isRefreshing = state.loading && state.items.isNotEmpty(), onRefresh = { vm.refresh() },
            modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.fillMaxSize(), state = listState,
                contentPadding = PaddingValues(bottom = 100.dp),
            ) {
                if (route == "hot" && preferences.showHotRcmd) item("hotEntrances") {
                    Box(headerModifier("hotEntrances")) { HotEntrances(navigate) }
                }
                if (live && follow?.count != null) item("liveFollow") {
                    Box(headerModifier("liveFollow").height(liveFollowHeight)) { LiveFollowStrip(follow, navigate) }
                }
                if (live && areas != null) stickyHeader(key = "liveAreas") {
                    Box(headerModifier("liveAreas").height(liveAreaHeight)) {
                        LiveAreaControls(areas, state.filters, firstFrame, { firstFrame = !firstFrame }, vm, navigate)
                    }
                }
                if (live && !tags?.filters.isNullOrEmpty()) stickyHeader(key = "liveTags") {
                    BrowseFeedFilters(tags.filters, state.filters["sort_type"].orEmpty(),
                        headerModifier("liveTags").height((18 + 13 * fontScale).dp).padding(bottom = 8.dp)
                            .background(MaterialTheme.colorScheme.surface), liveTags = true, onSelect = vm::filters)
                }
                pgcFollow?.let { section -> item("pgcFollow") {
                    Box(headerModifier("pgcFollow").height(followTitleHeight + followHeight)) {
                        PgcFollowStrip(section, route == "cinema", vm, navigate) { cover = it }
                    }
                } }
                if (timeline != null) item("pgcTimeline") {
                    Box(headerModifier("pgcTimeline").height(timelineHeight)) {
                        PgcTimelineStrip(timeline, followWidth, vm) { cover = it }
                    }
                }
                if (pgc) item("pgcRecommendTitle") {
                    Row(headerModifier("pgcRecommendTitle").fillMaxWidth()
                        .height(maxOf(26.dp, (24 * fontScale).dp) + 20.dp)
                        .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("推荐", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        BrowseMoreButton(onClick = { navigate("pgcIndex", if (route == "cinema") mapOf("index_type" to "102") else emptyMap()) })
                    }
                }
                if (gridTop > 0.dp) item("gridTop") {
                    Spacer(headerModifier("gridTop").height(gridTop))
                }
                state.error?.let { error -> item("error") {
                    BrowseFeedError(error, headerModifier("error"), onRetry = vm::retry)
                } }
                if (state.items.isEmpty() && state.error == null) {
                    if (state.loading && !pgc) {
                        items(skeletonRows) { index ->
                            Row(Modifier.padding(horizontal = horizontalPadding)
                                .padding(bottom = if (index < skeletonRows - 1) spacing else 0.dp),
                                horizontalArrangement = Arrangement.spacedBy(crossSpacing)) {
                                val count = minOf(columns, 10 - index * columns)
                                repeat(count) {
                                    BrowseFeedSkeleton(horizontal, Modifier.weight(1f).height(cellHeight))
                                }
                                repeat(columns - count) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    } else if (!state.loading) item("empty") {
                        BrowseFeedError(onRetry = { vm.refresh(clear = true) })
                    }
                }
                itemsIndexed(rows, key = { index, _ -> "feed-row-$index" }) { index, row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = horizontalPadding)
                        .padding(bottom = if (index < rows.lastIndex) spacing else 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(crossSpacing)) {
                        row.forEach { item ->
                            if (item == null) {
                                Card(Modifier.weight(1f).height(cellHeight).clickable(onClick = onTopAndRefresh)) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text("上次看到这里\n点击刷新", Modifier.padding(horizontal = 10.dp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            } else if (horizontal) {
                                HorizontalFeedCard(item, { _, _ -> vm.open(item) }, Modifier.weight(1f).height(cellHeight)) { cover = item }
                            } else {
                                VerticalFeedCard(item, { _, _ -> vm.open(item) }, Modifier.weight(1f).height(cellHeight), firstFrame) { cover = item }
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                if (state.loadingMore) item("loadingMore") {
                    Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                    }
                }
            }
        }
    }
    cover?.let { item ->
        BrowseCoverDialog(item, firstFrame, api, addLater = { vm.perform("addLater", item) }, onDismiss = { cover = null })
    }
}

/** HttpError keeps the baseline illustration, selectable message and tonal retry button. */
@Composable
internal fun BrowseFeedError(
    message: String? = null, modifier: Modifier = Modifier, includeNavigationBar: Boolean = true,
    onRetry: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val safeBottom = if (includeNavigationBar) with(density) { WindowInsets.navigationBars.getBottom(density).toDp() } else 0.dp
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(40.dp))
        ComposeImage(painterResource(R.drawable.browse_http_error), null,
            Modifier.height(200.dp).aspectRatio(716.4612f / 606.00222f))
        Spacer(Modifier.height(30.dp))
        SelectionContainer(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
            Text(message ?: "没有数据", style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        }
        if (onRetry != null) FilledTonalButton(onClick = onRetry, colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 20f / 255),
            contentColor = MaterialTheme.colorScheme.primary,
        )) { Text("点击重试") }
        Spacer(Modifier.height(40.dp + safeBottom))
    }
}

/** The baseline shimmer moves from -0.5 to 1.5 over 1000 ms over the cover and text bars. */
@Composable
internal fun BrowseFeedSkeleton(horizontal: Boolean, modifier: Modifier, type: String = "") {
    val shimmer = rememberInfiniteTransition(label = "browse-skeleton")
    val phase by shimmer.animateFloat(-.5f, 1.5f,
        infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "browse-skeleton-phase")
    val color = MaterialTheme.colorScheme.inverseOnSurface
    val highlight = MaterialTheme.colorScheme.surface.copy(alpha = 10f / 255)
    val skeleton = modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(Brush.linearGradient(
            .1f to Color.Transparent, .3f to highlight, .5f to highlight, .7f to Color.Transparent,
            start = Offset(size.width * phase, size.height * .35f),
            end = Offset(size.width * (phase + 1), size.height * .95f),
        ), blendMode = BlendMode.SrcAtop)
    }
    if (type == "dynamic") {
        Column(skeleton) {
            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(color))
                    Column(Modifier.padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.width(100.dp).height(13.dp).background(color))
                        Box(Modifier.width(50.dp).height(11.dp).background(color))
                    }
                }
                Spacer(Modifier.height(10.dp))
                for (width in listOf(Modifier.fillMaxWidth(), Modifier.fillMaxWidth(), Modifier.width(300.dp),
                    Modifier.width(250.dp), Modifier.width(100.dp))) {
                    Box(width.padding(bottom = 7.dp).height(13.dp).background(color))
                }
                val tint = MaterialTheme.colorScheme.outline.copy(alpha = .2f)
                Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.SpaceAround,
                    verticalAlignment = Alignment.CenterVertically) {
                    for (label in listOf("转发", "评论", "点赞")) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(20.dp).border(2.dp, tint, CircleShape))
                            Text(label, color = tint, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            Spacer(Modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = .05f)))
        }
    } else if (type == "blacklist") {
        Row(skeleton.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(45.dp).clip(CircleShape).background(color))
            Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.width(100.dp).height(11.dp).background(color))
                Box(Modifier.width(125.dp).height(11.dp).background(color))
            }
        }
    } else if (type == "sys") {
        Column(skeleton.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.width(125.dp).padding(bottom = 2.dp).height(16.dp).background(color))
            repeat(2) { Box(Modifier.fillMaxWidth().height(12.dp).background(color)) }
            Box(Modifier.width(100.dp).height(12.dp).background(color))
            Box(Modifier.align(Alignment.End).width(100.dp).height(10.dp).background(color))
        }
    } else if (type == "bili_user") {
        Row(skeleton.padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).clip(CircleShape).background(color))
            Column(Modifier.padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.width(100.dp).height(13.dp).background(color))
                Box(Modifier.width(150.dp).height(11.dp).background(color))
            }
        }
    } else if (horizontal) {
        Row(skeleton.padding(horizontal = 12.dp, vertical = 5.dp)) {
            val pgc = type == "media_bangumi" || type == "media_ft"
            Box(Modifier.width(if (pgc) 111.dp else 160.dp).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(color))
            Column(Modifier.weight(1f).fillMaxHeight().padding(start = 10.dp, top = 4.dp, end = 6.dp, bottom = 4.dp)) {
                Box(Modifier.width(200.dp).height(13.dp).background(color))
                Spacer(Modifier.height(5.dp))
                Box(Modifier.width(150.dp).height(13.dp).background(color))
                Spacer(Modifier.weight(1f))
                Box(Modifier.width(100.dp).height(13.dp).background(color))
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(2) { Box(Modifier.width(40.dp).height(13.dp).background(color)) }
                }
            }
        }
    } else {
        Column(skeleton) {
            Box(Modifier.fillMaxWidth().aspectRatio(1.6f)
                .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp)).background(color))
            Column(Modifier.weight(1f).fillMaxWidth().padding(start = 4.dp, top = 5.dp, end = 6.dp, bottom = 6.dp)) {
                Box(Modifier.width(200.dp).height(13.dp).background(color))
                Spacer(Modifier.height(5.dp))
                Box(Modifier.width(140.dp).height(13.dp).background(color))
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(2) { Box(Modifier.width(40.dp).height(11.dp).background(color)) }
                }
                Spacer(Modifier.height(5.dp))
                Box(Modifier.width(75.dp).height(11.dp).background(color))
            }
        }
    }
}

@Composable
private fun HotEntrances(navigate: (String, Map<String, String>) -> Unit) {
    Row(Modifier.fillMaxWidth().height((51 + 17 * LocalDensity.current.fontScale).dp)
        .padding(start = 12.dp, top = 12.dp, end = 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        listOf(
            Triple("rank", "排行榜", "a3f11218aaf4521b4967db2ae164ecd3052586b9.png"),
            Triple("popularWeekly", "每周必看", "552ebe8c4794aeef30ebd1568b59ad35f15e21ad.png"),
            Triple("popularPrecious", "入站必刷", "3693ec9335b78ca57353ac0734f36a46f3d179a9.png"),
        ).forEach { (route, title, image) ->
            Column(Modifier.clickable(role = Role.Button) { navigate(route, emptyMap()) },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AsyncImage("https://i0.hdslb.com/bfs/archive/$image", title, Modifier.size(35.dp))
                Text(title, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
    }
}

@Composable
private fun LiveAreaControls(
    section: BrowseSection, filters: Map<String, String>, firstFrame: Boolean, toggle: () -> Unit,
    vm: BrowseViewModel, navigate: (String, Map<String, String>) -> Unit,
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    val selected = if (filters["area_id"].isNullOrEmpty() && filters["parent_area_id"].isNullOrEmpty()) ""
        else filters["area_id"].orEmpty() + ":" + filters["parent_area_id"].orEmpty()
    Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BrowseFeedFilters(listOf(BrowseFilter("", "推荐",
            mapOf("area_id" to "", "parent_area_id" to "", "sort_type" to ""))) + section.filters,
            selected, Modifier.weight(1f), onSelect = vm::filters)
        IconButton(onClick = toggle, Modifier.size(26.dp)) {
            Icon(if (firstFrame) Icons.Default.PlayArrow else Icons.Default.Image,
                if (firstFrame) "切换封面" else "切换首帧", Modifier.size(18.dp))
        }
        Spacer(Modifier.width(8.dp))
        IconButton(onClick = { navigate("webview", mapOf("uaType" to "mob",
            "url" to ("https://www.bilibili.com/h5/match/data/home?navhide=1&native.theme=" +
                (if (dark) "2&night=1" else "1&night=0")))) }, Modifier.size(26.dp)) {
            Icon(Icons.Default.Gamepad, "游戏赛事", Modifier.size(16.dp))
        }
        Spacer(Modifier.width(8.dp))
        IconButton(onClick = { navigate("liveArea", emptyMap()) }, Modifier.size(26.dp)) {
            Icon(Icons.Default.Widgets, "全部标签", Modifier.size(16.dp))
        }
    }
}

@Composable
private fun BrowseFeedFilters(
    filters: List<BrowseFilter>, selected: String, modifier: Modifier = Modifier,
    liveTags: Boolean = false, onSelect: (Map<String, String>) -> Unit,
) {
    val liveArea = filters.firstOrNull()?.values?.containsKey("area_id") == true
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(end = if (liveArea) 8.dp else 0.dp)) {
        itemsIndexed(filters, key = { index, item -> index.toString() + ":" + item.id }) { index, item ->
            val active = if (liveTags && selected.isEmpty()) index == 0 else item.id == selected
            Text(item.label, Modifier.clip(RoundedCornerShape(if (liveArea || liveTags) 6.dp else 8.dp))
                .background(if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .clickable(role = Role.Tab) { if (!active || liveTags) onSelect(item.values) }
                .padding(horizontal = 8.dp, vertical = 5.dp), fontSize = if (liveTags) 13.sp else 14.sp,
                lineHeight = if (liveTags) 13.sp else 14.sp,
                color = when {
                    active -> MaterialTheme.colorScheme.onSecondaryContainer
                    liveArea || liveTags -> MaterialTheme.colorScheme.onSurfaceVariant
                    else -> MaterialTheme.colorScheme.onSurface
                })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LiveFollowStrip(section: BrowseSection, navigate: (String, Map<String, String>) -> Unit) {
    val listState = rememberLazyListState()
    val fontScale = LocalDensity.current.fontScale
    val titleHeight = maxOf(22.dp, (20 * fontScale).dp) + if (section.items.isEmpty()) 8.dp else 16.dp
    LaunchedEffect(section.refreshVersion) { listState.scrollToItem(0) }
    Column {
        Row(Modifier.fillMaxWidth().height(titleHeight)
            .padding(top = 8.dp, bottom = if (section.items.isEmpty()) 0.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("我的关注  ", style = MaterialTheme.typography.bodyMedium)
            Text((section.count ?: 0).toString(), color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            Text("人正在直播", Modifier.weight(1f), color = MaterialTheme.colorScheme.outline, fontSize = 13.sp)
            BrowseMoreButton(onClick = { navigate("liveFollow", emptyMap()) })
        }
        if (section.items.isNotEmpty()) LazyRow(Modifier.height((60 + 12 * fontScale).dp), state = listState,
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            itemsIndexed(section.items, key = { index, item -> index.toString() + ":" + item.id }) { _, item ->
                Column(Modifier.width(65.dp).combinedClickable(
                    onClick = { item.destination?.let { navigate(it, item.arguments) } },
                    onLongClick = { item.metadata.ownerMid?.let { navigate("member", mapOf("mid" to it.toString())) } }),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(49.dp).border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape).padding(2.dp)) {
                        AsyncImage(secureImage(item.raw.str("face")), item.subtitle, Modifier.fillMaxSize().clip(CircleShape),
                            contentScale = ContentScale.Crop)
                    }
                    Text(item.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, lineHeight = 12.sp)
                }
            }
            if ((section.count ?: 0) > section.items.size) item {
                TextButton(onClick = { navigate("liveFollow", emptyMap()) }) { Text("更多") }
            }
        }
    }
}

@Composable
private fun PgcFollowStrip(
    section: BrowseSection, cinema: Boolean, vm: BrowseViewModel,
    navigate: (String, Map<String, String>) -> Unit, onCover: (BrowseItem) -> Unit,
) {
    val state = rememberLazyListState()
    LaunchedEffect(section.refreshVersion) { state.scrollToItem(0) }
    LaunchedEffect(state, vm, section.items.size) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index == section.items.lastIndex }
            .distinctUntilChanged().collect { if (it && section.items.isNotEmpty()) vm.loadMoreSection("pgcFollow") }
    }
    val width = (vm.preferences.smallCardWidth / 2).dp
    val height = width / .75f + (50 * LocalDensity.current.fontScale).dp
    Column {
        Row(Modifier.fillMaxWidth().height(maxOf(48.dp, (24 * LocalDensity.current.fontScale).dp))
            .padding(start = 16.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(firstText(section.title, if (cinema) "最近追剧" else "最近追番") +
                section.count?.let { " $it" }.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { vm.refreshSection("pgcFollow") }) { Icon(Icons.Default.Refresh, "刷新", Modifier.size(20.dp)) }
            BrowseMoreButton("查看全部", onClick = { navigate("favorite", mapOf("type" to if (cinema) "2" else "1")) })
        }
        when {
            section.items.isNotEmpty() -> LazyRow(state = state, contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(section.items, key = { index, item -> index.toString() + ":" + item.id }) { _, item ->
                    VerticalFeedCard(item, { _, _ -> vm.open(item) }, Modifier.width(width).height(height)) { onCover(item) }
                }
                section.error?.let { message -> item {
                    Text(message, Modifier.width(width).height(height).clickable { vm.loadMoreSection("pgcFollow") })
                } }
            }
            section.loading -> Box(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp))
            }
            section.error != null -> Text(section.error, Modifier.fillMaxWidth().height(height)
                .clickable { vm.refreshSection("pgcFollow") }, color = MaterialTheme.colorScheme.error)
            else -> Box(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
                Text(if (cinema) "还没有追剧" else "还没有追番")
            }
        }
    }
}

@Composable
private fun PgcTimelineStrip(
    section: BrowseSection, width: Dp, vm: BrowseViewModel, onCover: (BrowseItem) -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    val height = width / .75f + (50 * fontScale).dp
    val totalHeight = width / .75f + (96 * fontScale).dp
    var selected by rememberSaveable(section.timeline.map { it.timestamp }) {
        mutableIntStateOf(section.timeline.indexOfFirst { it.today }.coerceAtLeast(0))
    }
    if (section.timeline.isEmpty()) {
        Box(Modifier.fillMaxWidth().height(totalHeight), contentAlignment = Alignment.Center) {
            if (section.loading) CircularProgressIndicator(Modifier.size(24.dp))
        }
        return
    }
    val listState = rememberLazyListState()
    LaunchedEffect(selected) { listState.scrollToItem(0) }
    Column(Modifier.fillMaxWidth().height(totalHeight)) {
        Row(Modifier.fillMaxWidth().height((46 * fontScale).dp), verticalAlignment = Alignment.CenterVertically) {
            Text("追番时间表", Modifier.padding(start = 16.dp, end = 16.dp), style = MaterialTheme.typography.titleMedium)
            BrowseFeedFilters(section.timeline.mapIndexed { index, day ->
                BrowseFilter(index.toString(), day.label, mapOf("day" to index.toString()))
            }, selected.toString(), Modifier.weight(1f)) { selected = it.getValue("day").toInt() }
        }
        LazyRow(state = listState, contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(section.timeline.getOrNull(selected)?.episodes.orEmpty()) { item ->
                VerticalFeedCard(item, { _, _ -> vm.open(item) }, Modifier.width(width).height(height)) { onCover(item) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VerticalFeedCard(
    item: BrowseItem, navigate: (String, Map<String, String>) -> Unit,
    modifier: Modifier = Modifier, firstFrame: Boolean = false, onCover: () -> Unit,
) {
    val season = item.kind == BrowseKind.Season
    val live = item.kind == BrowseKind.Live
    val metadata = item.metadata
    Card(modifier.combinedClickable(onClick = { item.destination?.let { navigate(it, item.arguments) } }, onLongClick = onCover),
        shape = RoundedCornerShape(if (season) 10.dp else 12.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(if (season) .75f else 1.6f)) {
            AsyncImage(if (firstFrame && live) metadata.alternateCover else item.cover, item.title,
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (season && metadata.badge.isNotEmpty()) FeedBadge(metadata.badge, Modifier.align(Alignment.TopEnd).padding(6.dp))
            if (season && metadata.bottomBadge.isNotEmpty()) FeedBadge(metadata.bottomBadge,
                Modifier.align(Alignment.BottomStart).padding(6.dp), gray = true)
            if (!season && metadata.durationSeconds > 0) FeedBadge(browseDuration(metadata.durationSeconds),
                Modifier.align(Alignment.BottomEnd).padding(6.dp), gray = true)
            if (live) Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x88000000))))
                .padding(top = 26.dp, bottom = 4.dp, start = 10.dp, end = 10.dp)) {
                Text(metadata.areaName, Modifier.weight(1f), color = Color.White, fontSize = 11.sp, maxLines = 1)
                Text(metadata.watchedText, color = Color.White, fontSize = 11.sp, maxLines = 1)
            }
        }
        Column(Modifier.fillMaxSize().padding(
            start = if (season) 4.dp else if (live) 5.dp else 6.dp,
            top = if (live) 8.dp else 5.dp, end = if (season) 0.dp else if (live) 5.dp else 6.dp,
            bottom = if (season) 3.dp else if (live) 4.dp else 5.dp),
            verticalArrangement = if (season) Arrangement.Top else Arrangement.SpaceBetween) {
            Text(item.title, if (season) Modifier else Modifier.weight(1f),
                maxLines = if (season) 1 else 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 19.sp,
                letterSpacing = if (season || live) .3.sp else 0.sp)
            if (!season && !live) FeedStats(metadata, showDate = true, showDanmaku = item.raw.str("card_goto") != "picture")
            if (season) {
                Spacer(Modifier.height(1.dp))
                if (item.subtitle.isNotEmpty()) Text(item.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.outline, fontSize = 12.sp)
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                if (metadata.badge.isNotEmpty()) FeedBadge(metadata.badge, Modifier.padding(end = 2.dp), outlined = true)
                if (metadata.recommendationReason.isNotEmpty()) FeedBadge(metadata.recommendationReason, Modifier.padding(end = 2.dp), secondary = true)
                if (metadata.followed) FeedBadge("已关注", Modifier.padding(end = 2.dp), secondary = true)
                Text(metadata.ownerName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.outline, fontSize = 12.sp)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HorizontalFeedCard(
    item: BrowseItem, navigate: (String, Map<String, String>) -> Unit, modifier: Modifier,
    search: Boolean = false, libraryRoute: String? = null, checked: Boolean = false,
    onClick: (() -> Unit)? = null, onCover: () -> Unit,
) {
    val season = item.kind == BrowseKind.Season
    val later = libraryRoute == "later" || libraryRoute == "laterSearch"
    val metadata = item.metadata
    Row(modifier.combinedClickable(onClick = {
        if (onClick != null) onClick() else item.destination?.let { navigate(it, item.arguments) }
    }, onClickLabel = if (checked) "取消选择" else null, onLongClick = onCover)
        .then(if (checked) Modifier.semantics { selected = true } else Modifier)
        .padding(horizontal = 12.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (libraryRoute == "history" || libraryRoute == "historySearch") {
            HistoryCard(item, checked)
            return@Row
        }
        Box(Modifier.width(if (season) 75.dp else 160.dp).height(100.dp).clip(RoundedCornerShape(if (later) 10.dp else 6.dp))) {
            AsyncImage(item.cover, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (metadata.badge.isNotEmpty()) FeedBadge(metadata.badge, Modifier.align(Alignment.TopEnd).padding(6.dp),
                error = later && metadata.badge == "充电专属")
            if (metadata.durationSeconds > 0 && (metadata.progressSeconds == null || metadata.progressSeconds == 0.0))
                FeedBadge(browseDuration(metadata.durationSeconds),
                Modifier.align(Alignment.BottomEnd).padding(6.dp), gray = true)
            metadata.progressSeconds?.takeIf { it != 0.0 }?.let { progress ->
                FeedBadge(if (progress == -1.0) "已看完" else
                    browseDuration(progress.toLong()) + "/" + browseDuration(metadata.durationSeconds),
                    Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 8.dp), gray = true)
                LinearProgressIndicator(progress = {
                    if (progress == -1.0) 1f else (progress / metadata.durationSeconds.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
                }, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp),
                    color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.secondaryContainer)
            }
            if (later) LibrarySelectionMask(checked)
        }
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (later && item.raw.flag("is_pgc") == true && item.raw.obj("bangumi").isNotEmpty()) {
                Text(item.raw.textAt("bangumi", "season", "title"), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = .3.sp)
                Text(item.subtitle, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.outline, fontSize = 13.sp, lineHeight = 18.sp)
                Spacer(Modifier.weight(1f))
                FeedStats(metadata, showDanmaku = false)
                return@Column
            }
            Text(if (search) searchTitle(item.raw.str("title")) else androidx.compose.ui.text.AnnotatedString(item.title),
                Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = .3.sp)
            val subtitle = when {
                season -> item.subtitle
                later -> metadata.ownerName
                else -> listOf(browsePubdate(metadata.pubdate), metadata.ownerName)
                    .filter(String::isNotEmpty).joinToString(if (libraryRoute == "favSearch") " " else "  ")
            }
            Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.outline, fontSize = 12.sp, lineHeight = 12.sp)
            if (!search || item.destination != "liveRoom") FeedStats(metadata, follows = season)
        }
    }
}

@Composable
private fun FeedStats(
    metadata: BrowseCardMetadata, follows: Boolean = false, showDate: Boolean = false, showDanmaku: Boolean = true,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FeedStat(Icons.Outlined.PlayCircleOutline, "播放", metadata.views)
        if (showDanmaku) {
            Spacer(Modifier.width(if (showDate) 4.dp else 8.dp))
            FeedStat(if (follows) Icons.Outlined.FavoriteBorder else Icons.Outlined.Subtitles,
                if (follows) "关注" else "弹幕", if (follows) metadata.follows else metadata.danmaku)
        }
        if (showDate) {
            Spacer(Modifier.weight(1f))
            Text(browsePubdate(metadata.pubdate, compact = true), maxLines = 1,
                color = MaterialTheme.colorScheme.outline.copy(alpha = .8f), fontSize = 11.sp)
            Spacer(Modifier.width(2.dp))
        }
    }
}

@Composable
internal fun FeedStat(
    icon: ImageVector, label: String, value: Long?, color: Color = MaterialTheme.colorScheme.outline.copy(alpha = .8f),
) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, label, Modifier.size(13.dp), tint = color)
        Text(shortCount(value ?: 0), color = color, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun BrowseMoreButton(text: String = "查看更多", onClick: () -> Unit) {
    Row(Modifier.clickable(role = Role.Button, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = MaterialTheme.colorScheme.secondary, fontSize = 14.sp, lineHeight = 14.sp)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
internal fun FeedBadge(
    text: String, modifier: Modifier = Modifier, gray: Boolean = false,
    secondary: Boolean = false, outlined: Boolean = false, error: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val (background, color) = when {
        gray -> Color(0x73000000) to Color.White
        outlined -> Color.Transparent to colors.primary
        secondary -> colors.secondaryContainer.copy(alpha = .5f) to colors.onSecondaryContainer
        error && colors.surface.luminance() < .5f -> colors.errorContainer to colors.onErrorContainer
        error -> colors.error to colors.onError
        else -> colors.primary to colors.onPrimary
    }
    Text(text, modifier.clip(RoundedCornerShape(3.dp))
        .background(background)
        .border(1.dp, if (outlined) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(3.dp))
        .padding(horizontal = 3.dp, vertical = 2.dp), fontSize = if (outlined) 9.sp else 11.sp,
        lineHeight = if (outlined) 9.sp else 11.sp, maxLines = 1, fontWeight = FontWeight.Bold,
        color = color)
}
