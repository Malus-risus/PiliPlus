package com.example.piliplus.feature.player

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.piliplus.core.designsystem.AlertDialog

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MediaQueueSheet(
    queue: MediaQueue, current: String, model: MediaQueueViewModel,
    onNotice: (String) -> Unit,
    mediaCover: @Composable (kotlinx.serialization.json.JsonObject, () -> Unit, () -> Unit) -> Unit,
    onDismiss: () -> Unit, onSelect: (VideoPlaylistItem) -> Unit,
) {
    var cover by remember { mutableStateOf<MediaEntry?>(null) }
    var remove by remember { mutableStateOf<MediaEntry?>(null) }
    val list = rememberLazyListState(queue.entries.indexOfFirst { it.video?.bvid == current }.coerceAtLeast(0))
    ModalBottomSheet(onDismissRequest = onDismiss, dragHandle = null) {
        Row(Modifier.height(45.dp).padding(start = 16.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(queue.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp)
            IconButton(enabled = !queue.loading, onClick = { onDismiss(); model.load(reverse = true) }) {
                Icon(Icons.Outlined.Sort, if (queue.descending) "顺序播放" else "倒序播放", Modifier.size(20.dp))
            }
            IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, "关闭", Modifier.size(20.dp)) }
        }
        HorizontalDivider()
        PullToRefreshBox(isRefreshing = queue.loading && !queue.start, onRefresh = { model.load(previous = true) }) {
            LazyColumn(state = list, modifier = Modifier.fillMaxWidth().fillMaxHeight(.7f),
                contentPadding = PaddingValues(vertical = 7.dp)) {
                itemsIndexed(queue.entries, key = { _, entry -> "${entry.type}:${entry.id}" }) { index, entry ->
                    if (index == queue.entries.lastIndex) LaunchedEffect(entry.id) { model.load() }
                    val selected = entry.raw.text("bv_id") == current
                    Box(Modifier.fillMaxWidth().height(112.dp).combinedClickable(
                        onClick = { entry.video?.let(onSelect) ?: onNotice("不支持播放该类型视频") },
                        onLongClick = { cover = entry },
                    ).padding(horizontal = 12.dp, vertical = 5.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val data = entry.raw
                            Box(Modifier.size(160.dp, 100.dp)) {
                                AsyncImage(https(data.text("cover")), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                val badge = data.obj("badge").text("text")
                                if (badge.isNotEmpty()) Surface(Modifier.align(Alignment.TopEnd).padding(6.dp),
                                    color = if (badge == "充电专属") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) {
                                    Text(badge, Modifier.padding(horizontal = 4.dp), fontSize = 12.sp)
                                }
                                Surface(Modifier.align(Alignment.BottomEnd).padding(6.dp), color = androidx.compose.ui.graphics.Color.Black.copy(alpha = .6f)) {
                                    Text(formatPlaybackTime(data.number("duration") * 1000), Modifier.padding(horizontal = 4.dp),
                                        color = androidx.compose.ui.graphics.Color.White, fontSize = 12.sp)
                                }
                            }
                            Column(Modifier.weight(1f).height(100.dp)) {
                                Text(data.text("title"), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (selected) FontWeight.Bold else null,
                                    color = if (selected) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                                if (entry.type == 24L) Text(data.text("intro"), fontSize = 13.sp, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.outline)
                                Spacer(Modifier.weight(1f))
                                Text(data.obj("upper").text("name"), fontSize = 12.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.outline)
                                if (entry.type == 2L) {
                                    val stats = data.obj("cnt_info")
                                    Text("${mediaCount(stats.number("play"))}播放  ${mediaCount(stats.number("danmaku"))}弹幕",
                                        fontSize = 12.sp, maxLines = 1, color = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                        if (!selected && queue.allowRemoval && queue.entries.size > 1) {
                            Icon(Icons.Outlined.Close, "移除", Modifier.align(Alignment.BottomEnd)
                                .combinedClickable(enabled = !queue.loading, onClick = { remove = entry },
                                    onLongClick = { model.remove(entry) }).padding(9.dp).size(18.dp))
                        }
                    }
                }
            }
        }
    }
    cover?.let { entry -> mediaCover(entry.raw, { model.addLater(entry) }, { cover = null }) }
    remove?.takeIf { it.raw.text("bv_id") != current }?.let { entry ->
        AlertDialog(onDismissRequest = { remove = null }, title = { Text("确定移除该视频？") },
            confirmButton = { TextButton(onClick = { remove = null; model.remove(entry) }) { Text("确认") } },
            dismissButton = { TextButton(onClick = { remove = null }) { Text("取消") } })
    }
}
