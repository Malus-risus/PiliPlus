package com.example.piliplus.feature.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlin.math.ceil
import kotlinx.serialization.json.JsonPrimitive

internal fun articleListTitleAlpha(scrollPx: Int, headerPx: Int, toolbarPx: Int): Float {
    val fadeStart = (headerPx - toolbarPx).coerceAtLeast(0)
    return ((scrollPx - fadeStart).toFloat() / toolbarPx.coerceAtLeast(1)).coerceIn(0f, 1f)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArticleListScreen(
    state: BrowseState, vm: BrowseViewModel, smallCardWidth: Float, modifier: Modifier,
    navigate: (String, Map<String, String>) -> Unit, onBack: () -> Unit,
) {
    val header = state.header
    val grid = rememberLazyGridState()
    val density = LocalDensity.current
    val headerHeight = 127.dp
    val rowSpacing = 2.dp
    val headerPx = with(density) { headerHeight.roundToPx() }
    val toolbarPx = with(density) { 56.dp.roundToPx() }
    val scrollPx by remember(grid, headerPx) {
        derivedStateOf {
            if (grid.firstVisibleItemIndex == 0) grid.firstVisibleItemScrollOffset else headerPx
        }
    }
    val titleAlpha = articleListTitleAlpha(scrollPx, headerPx, toolbarPx)
    var reverse by rememberSaveable(vm.arguments) { mutableStateOf(false) }
    Scaffold(modifier = modifier, topBar = {
        if (header != null) TopAppBar(
            expandedHeight = 56.dp,
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            title = {
                if (titleAlpha > 0f) Text(header.title, Modifier.graphicsLayer { alpha = titleAlpha },
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            actions = {
                NumericOrderMenu(reverse, "排序方式") { reverse = it }
                IconButton(onClick = {
                    navigate("webview", mapOf("url" to "https://www.bilibili.com/read/mobile-readlist/rl${header.id}",
                        "inApp" to "true"))
                }) { Icon(Icons.Outlined.OpenInBrowser, "浏览器打开", Modifier.size(19.dp)) }
                Spacer(Modifier.width(10.dp))
            },
        )
    }) { padding ->
        PullToRefreshBox(isRefreshing = state.loading && state.items.isNotEmpty(), onRefresh = { vm.refresh() },
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
                val columns = ceil(maxWidth.value / (2 * smallCardWidth.coerceAtLeast(1f))).toInt().coerceAtLeast(1)
                LazyVerticalGrid(GridCells.Fixed(columns), state = grid, modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = if (header == null && state.loading) 176.dp else 0.dp),
                    verticalArrangement = Arrangement.spacedBy(rowSpacing)) {
                    if (header != null) item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.height(headerHeight - rowSpacing).clipToBounds()) {
                            ArticleListHeader(header, navigate, Modifier.fillMaxWidth().graphicsLayer {
                                // The grid already scrolls the header. Keep Flutter's quarter-speed parallax.
                                translationY = scrollPx * .75f
                                alpha = 1f - titleAlpha
                            })
                        }
                    }
                    when {
                        state.items.isNotEmpty() -> items(state.items.size) { index ->
                            val row = state.items[if (reverse) state.items.lastIndex - index else index]
                            ArticleListRow(row) { navigate("article", row.arguments) }
                        }
                        state.loading -> {
                            items(10) { BrowseFeedSkeleton(true, Modifier.fillMaxWidth().height(110.dp)) }
                        }
                        else -> item(span = { GridItemSpan(maxLineSpan) }) {
                            BrowseFeedError(state.error, includeNavigationBar = false, onRetry = vm::retry)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArticleListHeader(
    header: BrowseItem, navigate: (String, Map<String, String>) -> Unit, modifier: Modifier = Modifier,
) {
    val info = header.raw
    val author = info.obj("author")
    val colors = MaterialTheme.colorScheme
    Row(modifier.padding(horizontal = 12.dp).height(120.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (header.cover.isNotEmpty()) AsyncImage(header.cover, null,
            Modifier.size(91.dp, 120.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text(header.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (author.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.clickable(enabled = author.number("mid") > 0) {
                    navigate("member", mapOf("mid" to author.str("mid")))
                }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    BrowseAvatarImage(secureImage(author.str("face")), Modifier.size(20.dp))
                    Text(author.str("name"), Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.weight(1f))
            val divider = SpanStyle(color = colors.outlineVariant)
            Text(buildAnnotatedString {
                append("${shortCount(info.number("articles_count"))}篇专栏")
                withStyle(divider) { append("  |  ") }
                append("${shortCount(info.number("words"))}个字")
                withStyle(divider) { append("  |  ") }
                append("${shortCount(info.number("read"))}次阅读")
            }, fontSize = 13.sp, lineHeight = 18.sp, color = colors.outline)
            val updated = try {
                browsePubdate(info.number("update_time"))
            } catch (_: java.time.DateTimeException) { "" }
            Text(buildAnnotatedString {
                append("${updated}更新")
                withStyle(divider) { append("  |  ") }
                append("文集号: ${info.str("id")}")
            }, fontSize = 13.sp, lineHeight = 18.sp, color = colors.outline)
        }
    }
}

@Composable
private fun ArticleListRow(item: BrowseItem, open: () -> Unit) {
    val color = MaterialTheme.colorScheme.outline
    val stats = item.raw.obj("stats")
    Row(Modifier.fillMaxWidth().height(110.dp).clickable(onClick = open).padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (item.cover.isNotEmpty()) AsyncImage(item.cover, null,
            Modifier.size(160.dp, 100.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text(item.raw.str("title", item.title), fontSize = 14.sp, lineHeight = 19.88.sp, letterSpacing = .3.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            (item.raw.at("summary") as? JsonPrimitive)?.let {
                Text(it.content, fontSize = 12.sp, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                FeedStat(Icons.Outlined.Visibility, "观看", stats.number("view"), color)
                FeedStat(Icons.Outlined.ThumbUp, "点赞", stats.number("like"), color)
                FeedStat(Icons.Outlined.ChatBubbleOutline, "评论", stats.number("reply"), color)
            }
        }
    }
}
