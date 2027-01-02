package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OfflineBolt
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.piliplus.core.network.BiliApiClient
import kotlin.math.ceil

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchResultGrid(
    type: String, state: BrowseState, vm: BrowseViewModel, navigate: SearchNavigate,
    list: LazyGridState, api: BiliApiClient, header: @Composable () -> Unit,
) {
    val live = type == "live_room"
    var cover by remember { mutableStateOf<BrowseItem?>(null) }
    val showCover: (BrowseItem) -> Unit = { cover = it }
    val open: (BrowseItem) -> Unit = vm::open
    val horizontal = if (live) 12.dp else 0.dp
    val gap = if (live) 8.dp else 0.dp
    val rowGap = if (type == "all" || type == "article") 2.dp else gap
    val maxCell = vm.preferences.smallCardWidth * (if (live) 1 else 2)
    var headerHeight by remember { mutableIntStateOf(0) }
    var offset by remember(list) { mutableFloatStateOf(0f) }
    val scroll = remember(list) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                offset = (offset + consumed.y).coerceIn(-headerHeight.toFloat(), 0f)
                return Offset.Zero
            }
        }
    }
    val density = LocalDensity.current
    val bottom = with(density) { WindowInsets.navigationBars.getBottom(this).toDp().coerceAtLeast(100.dp) }
    val top = with(density) { headerHeight.toDp() }
    PullToRefreshBox(isRefreshing = state.loading && state.items.isNotEmpty(),
        onRefresh = { vm.refresh() }, modifier = Modifier.fillMaxSize().clipToBounds().nestedScroll(scroll)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val width = (maxWidth - horizontal * 2).coerceAtLeast(1.dp)
            val columns = ceil(width.value / (maxCell + gap.value)).toInt().coerceAtLeast(1)
            val height = when (type) {
                "live_room" -> (width - gap * (columns - 1)) / columns / 1.6f + (80 * LocalDensity.current.fontScale).dp
                "media_bangumi", "media_ft" -> 158.dp
                "bili_user" -> 66.dp
                else -> 110.dp
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns), state = list, modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = horizontal, top = top, end = horizontal, bottom = bottom),
                horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(rowGap),
            ) {
                if (state.items.isEmpty()) {
                    if (state.loading) items(10) { BrowseFeedSkeleton(!live, Modifier.height(height), type) }
                    else item(span = { GridItemSpan(maxLineSpan) }) {
                        BrowseFeedError(state.error, onRetry = vm::retry)
                    }
                } else {
                    state.sections.forEach { section ->
                        if (section.id == "media") {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Column {
                                    if (section.items.size == 1) {
                                        SearchMediaCard(section.items.single(), Modifier.fillMaxWidth().height(158.dp), open, showCover)
                                    } else LazyRow(Modifier.fillMaxWidth().height(158.dp)) {
                                        items(section.items) { media ->
                                            SearchMediaCard(media, Modifier.width(340.dp).fillMaxHeight(), open, showCover)
                                        }
                                    }
                                    SearchDivider()
                                }
                            }
                        } else items(section.items, span = { GridItemSpan(maxLineSpan) }) { entry ->
                            Column {
                                when (section.id) {
                                    "esports" -> {
                                        val contest = remember(entry) { parseSearchContest(entry.raw) }
                                        Box(Modifier.fillMaxWidth().padding(vertical = 5.dp).clickable { open(entry) }) {
                                            MatchInfoCard(contest, onLive = {
                                                matchLiveDestination(contest)?.let { navigate(it.first, it.second) }
                                            }, onReplay = {
                                                matchReplayDestination(contest.playback)?.let { navigate(it.first, it.second) }
                                            })
                                        }
                                    }
                                    "activity" -> SearchActivityCard(entry, open, showCover)
                                    "bili_user" -> SearchUserCard(entry, true, navigate, open, showCover)
                                }
                                SearchDivider()
                            }
                        }
                    }
                    items(state.items) { entry ->
                        val cell = Modifier.fillMaxWidth().height(height)
                        when (type) {
                            "bili_user" -> SearchUserCard(entry, false, navigate, open, showCover)
                            "media_bangumi", "media_ft" -> SearchMediaCard(entry, cell, open, showCover)
                            "article" -> SearchArticleCard(entry, cell, open, showCover)
                            "live_room" -> SearchLiveCard(entry, cell, open, showCover)
                            else -> HorizontalFeedCard(entry, { _, _ -> open(entry) }, cell, search = true) { cover = entry }
                        }
                    }
                    if (state.error != null) item(span = { GridItemSpan(maxLineSpan) }) {
                        BrowseFeedError(state.error, onRetry = vm::retry)
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().onSizeChanged { headerHeight = it.height }
            .offset {
                val limit = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset else headerHeight
                IntOffset(0, offset.toInt().coerceIn(-minOf(limit, headerHeight), 0))
            }.background(MaterialTheme.colorScheme.surface)) { header() }
    }
    LaunchedEffect(list) {
        snapshotFlow { list.canScrollBackward }.collect { if (!it) offset = 0f }
    }
    val total = state.items.size + state.sections.sumOf { if (it.id == "media") 1 else it.items.size }
    LaunchedEffect(list, total, state.error, state.hasMore, state.loading, vm) {
        if (state.items.isNotEmpty() && state.error == null && state.hasMore && !state.loading) {
            snapshotFlow {
                val layout = list.layoutInfo
                layout.totalItemsCount == total && layout.visibleItemsInfo.lastOrNull()?.index == total - 1
            }.collect { if (it) vm.loadMore() }
        }
    }
    cover?.let { item ->
        BrowseCoverDialog(item, false, api, addLater = { vm.perform("addLater", item) }, onDismiss = { cover = null })
    }
}

@Composable
private fun SearchDivider() {
    Box(Modifier.fillMaxWidth().height(14.dp), contentAlignment = Alignment.Center) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .1f))
    }
}

@Composable
private fun SearchMediaCard(item: BrowseItem, modifier: Modifier, open: (BrowseItem) -> Unit, cover: (BrowseItem) -> Unit) {
    val raw = item.raw
    Row(modifier.combinedClickable(onClick = { open(item) }, onLongClick = { cover(item) })
        .padding(horizontal = 12.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(111.dp, 148.dp)) {
            AsyncImage(item.cover, item.title, Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
            raw.str("season_type_name").takeIf { it.isNotEmpty() }?.let {
                FeedBadge(it, Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(searchTitle(raw.str("title")), fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            Text("评分:${raw.textAt("media_score", "score").ifEmpty { "null" }}", fontSize = 13.sp)
            Text(raw.str("areas").let { if (it.isEmpty()) "" else "$it  ·  " } +
                browsePubdate(raw.number("pubtime")), fontSize = 13.sp)
            Text(raw.str("styles").let { if (it.isEmpty()) "" else "$it  ·  " } + raw.str("index_show"), fontSize = 13.sp)
        }
    }
}

@Composable
private fun SearchArticleCard(item: BrowseItem, modifier: Modifier, open: (BrowseItem) -> Unit, cover: (BrowseItem) -> Unit) {
    val raw = item.raw
    val detail = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.outline)
    Row(modifier.combinedClickable(onClick = { open(item) }, onLongClick = { cover(item) })
        .padding(horizontal = 12.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (item.cover.isNotEmpty()) AsyncImage(item.cover, item.title,
            Modifier.size(160.dp, 100.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text(searchTitle(raw.str("title")), fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            Text(browsePubdate(raw.number("pub_time")), style = detail)
            Text("${raw.str("view")}浏览 • ${raw.str("reply")}评论", style = detail)
        }
    }
}

@Composable
private fun SearchActivityCard(item: BrowseItem, open: (BrowseItem) -> Unit, cover: (BrowseItem) -> Unit) {
    Row(Modifier.fillMaxWidth().combinedClickable(onClick = { open(item) }, onLongClick = { cover(item) })
        .padding(horizontal = 12.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(160.dp, 100.dp)) {
            AsyncImage(item.cover, item.title, Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
            if (item.raw.number("status") == 1L) FeedBadge("直播", Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.title, fontSize = 14.sp)
            if (item.subtitle.isNotEmpty()) Text(item.subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun SearchLiveCard(item: BrowseItem, modifier: Modifier, open: (BrowseItem) -> Unit, cover: (BrowseItem) -> Unit) {
    Card(modifier.combinedClickable(onClick = { open(item) }, onLongClick = { cover(item) }),
        shape = RoundedCornerShape(12.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.6f)) {
            AsyncImage(item.cover, item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(45.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x8a000000))))
                .padding(top = 22.dp, start = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(item.metadata.areaName, Modifier.weight(1f), color = Color.White, fontSize = 11.sp, maxLines = 1)
                Text("${shortCount(item.metadata.views ?: 0)}围观", color = Color.White, fontSize = 11.sp)
            }
        }
        Column(Modifier.fillMaxSize().padding(start = 9.dp, end = 9.dp, top = 8.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.SpaceBetween) {
            Text(searchTitle(item.raw.str("title")), fontSize = 14.sp, lineHeight = 19.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            Text(item.subtitle, maxLines = 1, color = MaterialTheme.colorScheme.outline,
                fontSize = MaterialTheme.typography.labelMedium.fontSize)
        }
    }
}

@Composable
private fun SearchUserCard(item: BrowseItem, grouped: Boolean, navigate: SearchNavigate,
    open: (BrowseItem) -> Unit, cover: (BrowseItem) -> Unit) {
    val raw = item.raw
    val colors = MaterialTheme.colorScheme
    val size = if (grouped) 50.dp else 42.dp
    val detail = if (grouped) 12.5.sp else MaterialTheme.typography.labelSmall.fontSize
    val verify = raw.obj("official_verify")
    val room = raw.number("room_id")
    val fans = shortCount(raw.number("fans"))
    val videos = shortCount(raw.number("videos"))
    val desc = verify.str("desc")
    val bounds = if (grouped) Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
        else Modifier.height(66.dp).padding(start = 15.dp)
    Row(Modifier.fillMaxWidth().clickable { open(item) }.then(bounds),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(size)) {
            BrowseAvatarImage(item.cover, Modifier.fillMaxSize())
            val official = verify.number("type", -1)
            if (raw.number("is_live") == 1L && room > 0) {
                Row(Modifier.align(Alignment.BottomCenter).offset(y = if (grouped) 3.dp else 5.dp)
                    .wrapContentWidth(unbounded = true).clip(RoundedCornerShape(6.dp))
                    .background(colors.secondaryContainer).clickable { navigate("liveRoom", mapOf("roomId" to room.toString())) }
                    .padding(horizontal = 5.dp, vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Equalizer, null, Modifier.size(14.dp), tint = colors.onSecondaryContainer)
                    Text("直播中", fontSize = 11.sp, lineHeight = 11.sp, color = colors.onSecondaryContainer)
                }
            } else if (official == 0L || official == 1L) {
                Icon(Icons.Filled.OfflineBolt, if (official == 0L) "认证个人" else "认证机构",
                    Modifier.align(Alignment.BottomEnd).size(size / 3).background(colors.surface, CircleShape),
                    tint = if (official == 0L) Color(0xffffcc00) else Color(0xff40c4ff))
            }
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.title, Modifier.weight(1f, fill = false), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                UserLevelBadge(raw.number("level").toInt(), raw.number("is_senior_member") == 1L, 11.dp)
            }
            if (grouped) Spacer(Modifier.height(2.dp))
            val stats = if (grouped) "${fans}粉丝 · ${videos}个视频" + if (desc.isEmpty()) "" else "    $desc"
                else "粉丝：$fans  视频：$videos"
            Text(stats, fontSize = detail, lineHeight = detail * 1.4f, color = colors.outline, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            val extra = if (grouped) raw.str("usign") else desc
            if (extra.isNotEmpty()) Text(extra, fontSize = detail, lineHeight = detail * 1.4f, color = colors.outline,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (grouped) {
        val clips = remember(raw) { raw.list("res").map { searchItem(it, "video") } }
        if (clips.isNotEmpty()) LazyRow(
            Modifier.fillMaxWidth().padding(top = 5.dp).height((78.75f + 60 * LocalDensity.current.fontScale).dp),
            contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(clips) { clip ->
                Column(Modifier.width(140.dp).fillMaxHeight().combinedClickable(
                    onClick = { open(clip) }, onLongClick = { cover(clip) })) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(6.dp))) {
                        AsyncImage(clip.cover, clip.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x8a000000))))
                            .padding(start = 8.dp, top = 6.dp, end = 8.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.PlayCircleOutline, "播放", Modifier.size(13.dp), tint = Color.White)
                            Text(shortCount(clip.metadata.views ?: 0), Modifier.weight(1f), color = Color.White, fontSize = 12.sp)
                            Text(browseDuration(clip.metadata.durationSeconds), color = Color.White, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(clip.title, Modifier.weight(1f), fontSize = 12.5.sp, lineHeight = 17.5.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    Text(browsePubdate(clip.metadata.pubdate), color = colors.outline, fontSize = 12.sp, lineHeight = 16.sp)
                }
            }
        }
    }
}
