package com.example.piliplus.feature.browse

import android.graphics.Movie
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage

private const val bannerRatio = 1125f / 528

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchTrending(vm: BrowseViewModel, navigate: SearchNavigate, back: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val colors = MaterialTheme.colorScheme
    val pins = state.cursor["topCount"]?.toIntOrNull() ?: 0
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val width = maxWidth.coerceAtMost(640.dp)
        val density = LocalDensity.current
        val status = WindowInsets.statusBars.getTop(density)
        val extent = (with(density) { (width / bannerRatio - 56.dp).toPx() } - status).coerceAtLeast(1f)
        val ratio by remember(list, extent) { derivedStateOf {
            if (list.firstVisibleItemIndex > 0) 1f
            else (list.firstVisibleItemScrollOffset / extent).coerceIn(0f, 1f)
        } }
        PullToRefreshBox(isRefreshing = state.loading && state.items.isNotEmpty(),
            onRefresh = { vm.refresh() }, modifier = Modifier.width(width).fillMaxHeight()) {
            LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), state = list, contentPadding = PaddingValues(bottom = 100.dp)) {
                item {
                    Image(painterResource(R.drawable.browse_trending_banner), "bilibili热搜",
                        Modifier.fillMaxWidth().aspectRatio(bannerRatio), contentScale = ContentScale.FillBounds)
                }
                when {
                    state.loading && state.items.isEmpty() -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    state.error != null || state.items.isEmpty() -> item {
                        BrowseFeedError(state.error) { vm.refresh(clear = true) }
                    }
                    else -> itemsIndexed(state.items) { index, word ->
                        if (index > 0) HorizontalDivider(Modifier.padding(start = 48.dp), color = colors.outline.copy(alpha = .1f))
                        Row(Modifier.fillMaxWidth().clickable { navigate("searchResult", word.arguments) }
                            .heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(32.dp)) {
                                val rank = index - pins
                                if (rank < 0) Icon(Icons.Outlined.VerticalAlignTop, "置顶", Modifier.size(17.dp),
                                    tint = Color(0xFFd1403e))
                                else Text((rank + 1).toString(), fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic,
                                    fontSize = 17.sp, color = when (rank) {
                                        0 -> Color(0xFFfdad13)
                                        1 -> Color(0xFF8aace1)
                                        2 -> Color(0xFFdfa777)
                                        else -> colors.outline
                                    })
                            }
                            SearchWord(word, true, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        val foreground = if (maxWidth > width || ratio >= .5f) colors.onSurface else Color.White
        Surface(color = colors.surface.copy(alpha = ratio), contentColor = foreground) {
            Column {
                Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                    Text("bilibili热搜", Modifier.padding(start = 20.dp).alpha(ratio), style = MaterialTheme.typography.titleLarge)
                }
                if (ratio == 1f) HorizontalDivider(color = colors.outline.copy(alpha = .1f))
            }
        }
    }
}

@Composable
internal fun SearchWord(word: BrowseItem, full: Boolean, modifier: Modifier) {
    val height = if (full) 16.dp else 15.dp
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(word.title, Modifier.weight(1f, fill = false), fontSize = if (full) 15.sp else 14.sp,
            lineHeight = if (full) 15.sp else 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        when {
            word.cover.isNotEmpty() -> AsyncImage(word.cover, null,
                Modifier.padding(start = 4.dp).height(height), contentScale = ContentScale.FillHeight)
            word.raw.flag("show_live_icon") == true -> LiveIndicator(
                Modifier.padding(start = 4.dp).size(if (full) 51.dp else 48.dp, height))
            !full && word.subtitle.isNotEmpty() -> Text(word.subtitle, fontSize = 14.sp,
                color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun LiveIndicator(modifier: Modifier) {
    val resources = LocalContext.current.resources
    val movie = remember(resources) {
        resources.openRawResource(R.drawable.browse_search_live).use { Movie.decodeStream(it) }
    } ?: return
    var time by remember { mutableIntStateOf(0) }
    LaunchedEffect(movie) {
        val duration = movie.duration().coerceAtLeast(1)
        while (true) withFrameMillis { time = (it % duration).toInt() }
    }
    Canvas(modifier) {
        movie.setTime(time)
        val canvas = drawContext.canvas.nativeCanvas
        canvas.save()
        canvas.scale(size.width / movie.width(), size.height / movie.height())
        movie.draw(canvas, 0f, 0f)
        canvas.restore()
    }
}
