package com.example.piliplus.feature.download

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.player.OfflineDownload
import com.example.piliplus.feature.player.OfflineDownloads
import com.example.piliplus.feature.player.OfflinePlayerScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun sizeText(bytes: Long): String = when {
    bytes < 0 -> "未知大小"
    bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "${bytes / 1024} KB"
}

@UnstableApi
private data class DownloadGroup(val parts: List<OfflineDownload>) {
    val first: OfflineDownload get() = parts.first()
    val id: String get() = first.groupId
    val title: String get() = first.groupTitle
    val complete: Boolean get() = parts.size == first.partCount && parts.all(OfflineDownload::complete)
    val failed: Boolean get() = parts.any(OfflineDownload::failed)
    val paused: Boolean get() = parts.all(OfflineDownload::paused)
    val bytes: Long get() = parts.sumOf(OfflineDownload::bytes)
    val totalBytes: Long get() = if (parts.size == first.partCount && parts.all { it.totalBytes > 0 }) parts.sumOf(OfflineDownload::totalBytes) else -1
    val percent: Float get() = if (totalBytes > 0) (bytes.toDouble() / totalBytes * 100).toFloat()
        else (parts.sumOf { it.percent.coerceAtLeast(0f).toDouble() } / first.partCount).toFloat()
}

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun DownloadScreen(repository: BiliRepository, onBack: () -> Unit = {}, onPlay: ((String) -> Unit)? = null, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val entries by OfflineDownloads.entries.collectAsState()
    val scope = rememberCoroutineScope()
    var remove by remember { mutableStateOf<DownloadGroup?>(null) }
    var play by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<Set<String>>(emptySet()) }
    fun resume(group: DownloadGroup) {
        scope.launch {
            busy = busy + group.id
            error = null
            try {
                group.parts.filterNot(OfflineDownload::complete).forEach { entry ->
                    if (entry.failed) OfflineDownloads.retry(context, repository, entry.id)
                    else OfflineDownloads.resume(context, entry.id)
                }
            } catch (exception: Exception) {
                if (exception is kotlinx.coroutines.CancellationException) throw exception
                error = exception.message ?: "无法继续下载"
            } finally { busy = busy - group.id }
        }
    }
    LaunchedEffect(Unit) {
        try {
            OfflineDownloads.manager(context)
            while (true) { withContext(Dispatchers.IO) { OfflineDownloads.refresh(context) }; delay(1000) }
        } catch (exception: Exception) { if (exception is kotlinx.coroutines.CancellationException) throw exception; error = exception.message }
    }
    BackHandler(play != null) { play = null }
    play?.let { OfflinePlayerScreen(it, onBack = { play = null }, modifier = modifier); return }
    Scaffold(modifier = modifier, topBar = {
        TopAppBar(title = { Text("离线下载") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
            actions = { TextButton(onClick = { OfflineDownloads.pauseAll(context) }) { Text("暂停全部") }; TextButton(onClick = { OfflineDownloads.resumeAll(context) }) { Text("继续全部") } })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("全部", "下载中", "已完成").forEachIndexed { i, text -> FilterChip(filter == i, { filter = i }, label = { Text(text) }) }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) }
            val shown = entries.groupBy(OfflineDownload::groupId).values.map { DownloadGroup(it.sortedBy(OfflineDownload::partIndex)) }
                .filter { filter == 0 || if (filter == 2) it.complete else !it.complete }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (shown.isEmpty()) item { Text("暂无下载。在视频播放器中选择清晰度，再点击下载。") }
                items(shown, key = DownloadGroup::id) { group ->
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(group.title, style = MaterialTheme.typography.titleMedium)
                            Text(when { group.id in busy -> "正在重新获取播放链接"; group.complete -> "已完成 · 可离线播放"; group.failed -> "下载失败，重试将重新获取播放链接"; group.paused -> "已暂停"; group.parts.all { it.state == 0 } -> "等待网络或下载任务"; group.parts.any { it.state == 5 } -> "正在删除"; else -> "下载中" })
                            if (!group.complete) LinearProgressIndicator(progress = { (group.percent / 100).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                            Text("${sizeText(group.bytes)} / ${sizeText(group.totalBytes)}", style = MaterialTheme.typography.bodySmall)
                            if (group.first.partCount > 1) Text("已完成 ${group.parts.count(OfflineDownload::complete)}/${group.first.partCount} 段", style = MaterialTheme.typography.bodySmall)
                            Row {
                                if (group.complete) TextButton(onClick = { if (onPlay != null) onPlay(group.first.id) else play = group.first.id }) { Text("播放") }
                                else if (group.paused || group.failed) TextButton(onClick = { resume(group) }, enabled = group.id !in busy) { Text(if (group.failed) "重试" else "继续") }
                                else TextButton(onClick = { group.parts.filterNot(OfflineDownload::complete).forEach { OfflineDownloads.pause(context, it.id) } }, enabled = group.id !in busy) { Text("暂停") }
                                TextButton(onClick = { remove = group }, enabled = group.id !in busy) { Text("删除") }
                            }
                        }
                    }
                }
            }
        }
    }
    remove?.let { group -> AlertDialog(onDismissRequest = { remove = null }, title = { Text("删除下载") }, text = { Text("删除“${group.title}”及全部分段的音视频文件？") },
        confirmButton = { TextButton(onClick = { group.parts.forEach { OfflineDownloads.remove(context, it.id) }; remove = null }) { Text("删除") } }, dismissButton = { TextButton(onClick = { remove = null }) { Text("取消") } }) }
}
