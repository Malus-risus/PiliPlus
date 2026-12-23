package com.example.piliplus.feature.tools

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.example.piliplus.core.designsystem.Dialog

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun MusicVideos(detail: MusicDetail, model: MusicViewModel, state: MusicUiState, back: () -> Unit) {
    var selected by remember { mutableStateOf<MusicVideo?>(null) }
    LaunchedEffect(model) { if (state.videos == null) model.loadVideos() }
    Scaffold(topBar = {
        ToolBar(back, title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MusicImage(detail.cover, Modifier.size(40.dp), avatar = true)
                Column {
                    Text(detail.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp, lineHeight = 20.sp)
                    state.videos?.let { Text("共${it.size}条视频", fontSize = 12.sp, lineHeight = 16.sp) }
                }
            }
        })
    }) { insets ->
        PullToRefreshBox(isRefreshing = state.videoLoading && state.videos != null, onRefresh = model::loadVideos,
            modifier = Modifier.fillMaxSize().padding(insets).padding(top = 7.dp)) {
            if (state.videoError != null || state.videos?.isEmpty() == true) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    ToolError(state.videoError ?: "没有数据", retry = model::loadVideos)
                }
            } else LazyVerticalGrid(GridCells.Adaptive(480.dp), Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (state.videos == null) items(10) { MusicSkeleton() }
                else items(state.videos.orEmpty()) { video ->
                    Row(Modifier.fillMaxWidth().combinedClickable(onClick = { model.play(video) },
                        onLongClick = { selected = video }).padding(horizontal = 12.dp, vertical = 5.dp).height(100.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box {
                            MusicImage(video.cover, Modifier.size(160.dp, 100.dp))
                            Text(DlnaClient.formatTime(video.duration.coerceAtLeast(0) * 1000L).removePrefix("00:"),
                                Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color.Black.copy(alpha = .55f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 4.dp, vertical = 2.dp), color = Color.White, fontSize = 11.sp, lineHeight = 12.sp)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(video.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                letterSpacing = .3.sp, style = MaterialTheme.typography.bodyMedium)
                            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.outline.copy(alpha = .8f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Outlined.PlayCircleOutline, "播放", Modifier.size(13.dp))
                                    Spacer(Modifier.width(2.dp))
                                    Text(musicCount(video.plays), fontSize = 12.sp)
                                    Spacer(Modifier.width(8.dp))
                                    Icon(Icons.Outlined.Subtitles, "弹幕", Modifier.size(13.dp))
                                    Spacer(Modifier.width(2.dp))
                                    Text(musicCount(video.danmaku), fontSize = 12.sp)
                                }
                                Spacer(Modifier.height(3.dp))
                                Row(Modifier.basicMarquee(iterations = Int.MAX_VALUE, velocity = 25.dp, spacing = MarqueeSpacing(30.dp)),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    video.labels.forEach { MusicBadge(it) }
                                    Text(video.author, fontSize = 12.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    selected?.let { video ->
        Dialog(onDismissRequest = { selected = null }) {
            Surface(shape = RoundedCornerShape(16.dp)) {
                Column {
                    MusicImage(video.cover, Modifier.fillMaxWidth().aspectRatio(16f / 9))
                    SelectionContainer { Text(video.title, Modifier.padding(12.dp)) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        IconButton(onClick = { model.later(video); selected = null }) {
                            Icon(Icons.Outlined.WatchLater, "稍后再看", Modifier.size(20.dp))
                        }
                        if (video.cover.isNotBlank()) CoverActions(video.cover) { selected = null }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MusicSkeleton(reply: Boolean = false) {
    val color = MaterialTheme.colorScheme.onInverseSurface
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (reply) Box(Modifier.size(34.dp).background(color, CircleShape))
        else Box(Modifier.size(160.dp, 100.dp).background(color, RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            val widths = if (reply) listOf(.8f, .5f, .7f) else listOf(.5f, 1f, .8f)
            for (width in widths) Box(Modifier.fillMaxWidth(width).height(if (reply) 13.dp else 14.dp).background(color, RoundedCornerShape(3.dp)))
        }
    }
}

@Composable
private fun CoverActions(url: String, done: () -> Unit) {
    val repository = remember { CoverRepository() }
    val action = imageAction("cover", "PiliPlus_cover_${System.currentTimeMillis()}.png", done) { repository.image(url) }
    IconButton(onClick = { action(true) }) { Icon(Icons.Filled.Share, "分享", Modifier.size(20.dp)) }
    IconButton(onClick = { action(false) }) { Icon(Icons.Filled.Download, "保存封面图", Modifier.size(20.dp)) }
}

@Composable
internal fun MusicPreview(url: String, dismiss: () -> Unit) {
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var zoom by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val transform = rememberTransformableState { scale, delta, _ ->
            zoom = (zoom * scale).coerceIn(1f, 8f)
            offset = if (zoom == 1f) Offset.Zero else offset + delta
        }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AsyncImage(model = url, contentDescription = "图片", contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                    detectTapGestures(onTap = { dismiss() }, onDoubleTap = {
                        zoom = if (zoom > 1f) 1f else 2f
                        offset = Offset.Zero
                    })
                }.transformable(transform).graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = offset.x
                    translationY = offset.y
                })
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                Row(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(12.dp)) {
                    CoverActions(url) {}
                }
            }
        }
    }
}
