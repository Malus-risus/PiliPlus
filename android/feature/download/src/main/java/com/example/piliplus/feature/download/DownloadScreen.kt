package com.example.piliplus.feature.download

import com.example.piliplus.core.designsystem.AlertDialog

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import coil3.compose.AsyncImage
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.player.OfflinePlayerScreen
import com.example.piliplus.feature.player.PlaybackProgressStore

private fun sizeText(bytes: Long): String = when {
    bytes < 0 -> "未知大小"
    bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "${bytes / 1024} KB"
}

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun DownloadScreen(
    repository: BiliRepository,
    onBack: () -> Unit = {},
    onPlay: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    progressStore: PlaybackProgressStore? = null,
) {
    val context = LocalContext.current
    val model: DownloadViewModel = viewModel(
        factory = remember(context, repository, progressStore) {
            DownloadViewModel.factory(context, repository, progressStore)
        },
    )
    val state by model.state.collectAsStateWithLifecycle()
    var play by rememberSaveable { mutableStateOf<String?>(null) }
    var searchVisible by rememberSaveable { mutableStateOf(state.query.isNotBlank()) }
    var menuVisible by remember { mutableStateOf(false) }

    BackHandler(play != null) { play = null }
    play?.let {
        OfflinePlayerScreen(it, onBack = { play = null }, modifier = modifier, progressStore = progressStore)
        return
    }
    BackHandler(!state.selectionMode && !searchVisible && (state.pageId != null || state.mediaId != null)) { model.back() }
    BackHandler(state.selectionMode) { model.cancelSelection() }
    BackHandler(!state.selectionMode && searchVisible) {
        searchVisible = false
        model.setQuery("")
    }
    LaunchedEffect(Unit) { model.refreshProgress() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.refreshProgress() }

    fun playGroup(group: DownloadGroup) {
        if (onPlay != null) onPlay(group.first.id) else play = group.first.id
    }

    @Composable
    fun groupCard(group: DownloadGroup) {
        DownloadCard(
            group = group, selected = group.id in state.selectedIds,
            selectionMode = state.selectionMode, busy = state.isBusy(group.id),
            deleting = group.id in state.deletingIds, positionMs = state.progress[group.id],
            showVideoTitle = state.pageId == null,
            onSelect = { model.toggleSelection(group.id) }, onLongPress = { model.startSelection(group.id) },
            onPlay = { playGroup(group) }, onPause = { model.pause(group.id) }, onResume = { model.resume(group.id) },
            onRemove = { model.requestRemoval(group.id) },
        )
    }
    @Composable
    fun summaryCard(title: String, cover: String, groups: List<DownloadGroup>, onOpen: () -> Unit) {
        val ids = groups.map(DownloadGroup::id).toSet()
        DownloadSummaryCard(title, cover, groups, state.selectionMode, ids.all { it in state.selectedIds },
            groups.any { state.isBusy(it.id) },
            onClick = { if (state.selectionMode) model.toggleGroups(ids) else onOpen() },
            onLongClick = { model.toggleGroups(ids, start = true) }, onRemove = { model.requestRemoval(ids) })
    }
    @Composable
    fun pageCard(page: DownloadPageGroup) {
        if (page.groups.size == 1) groupCard(page.groups.first())
        else summaryCard(page.title, page.cover, page.groups) { model.openPage(page.id) }
    }

    Scaffold(modifier = modifier, topBar = {
        TopAppBar(
            title = { Text(if (state.selectionMode) "已选择 ${state.selectedIds.size} 项" else state.currentTitle ?: "离线缓存") },
            navigationIcon = {
                IconButton(onClick = { if (state.selectionMode) model.cancelSelection() else if (state.pageId != null || state.mediaId != null) model.back() else onBack() }) {
                    Icon(
                        if (state.selectionMode) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = if (state.selectionMode) "取消选择" else "返回",
                    )
                }
            },
            actions = {
                if (state.selectionMode) {
                    TextButton(onClick = model::selectAll, enabled = state.selectableGroups.isNotEmpty() && !state.removing) {
                        Text(if (state.allVisibleSelected) "取消全选" else "全选")
                    }
                    TextButton(onClick = model::requestSelectedRemoval, enabled = state.selectedIds.isNotEmpty() && !state.removing) { Text("删除") }
                } else {
                    IconButton(onClick = {
                        searchVisible = !searchVisible
                        if (!searchVisible) model.setQuery("")
                    }) { Icon(Icons.Default.Search, contentDescription = "搜索下载") }
                    IconButton(onClick = { model.startSelection() }, enabled = state.selectableGroups.isNotEmpty()) {
                        Icon(Icons.Default.EditNote, contentDescription = "多选")
                    }
                    Box {
                        IconButton(onClick = { menuVisible = true }) { Icon(Icons.Default.MoreVert, contentDescription = "下载管理") }
                        DropdownMenu(expanded = menuVisible, onDismissRequest = { menuVisible = false }) {
                            DropdownMenuItem(text = { Text("暂停全部") }, enabled = !state.bulkBusy, onClick = { menuVisible = false; model.pauseAll() })
                            DropdownMenuItem(text = { Text("继续全部") }, enabled = !state.bulkBusy, onClick = { menuVisible = false; model.resumeAll() })
                        }
                    }
                }
            },
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (searchVisible) {
                OutlinedTextField(
                    value = state.query, onValueChange = model::setQuery,
                    label = { Text("搜索下载标题") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.query.isNotEmpty()) IconButton(onClick = { model.setQuery("") }) {
                            Icon(Icons.Default.Close, contentDescription = "清空搜索")
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DownloadFilter.entries.forEach { filter ->
                    FilterChip(selected = state.filter == filter, onClick = { model.setFilter(filter) }, label = { Text(filter.label) })
                }
            }
            state.error?.let { message ->
                Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                    IconButton(onClick = model::clearError) { Icon(Icons.Default.Close, contentDescription = "关闭提示") }
                }
            }
            LazyColumn(
                Modifier.weight(1f), contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.shownGroups.isEmpty()) item {
                    Text(if (state.query.isNotBlank()) "没有符合搜索条件的下载" else if (state.groups.isEmpty())
                        "暂无缓存" else "暂无${state.filter.label}下载")
                }
                when {
                    state.pageId != null -> items(state.shownGroups, key = DownloadGroup::id) { groupCard(it) }
                    state.mediaId != null -> items(state.shownMedia.flatMap(DownloadMediaGroup::pages), key = DownloadPageGroup::id) { pageCard(it) }
                    else -> items(state.shownMedia, key = DownloadMediaGroup::id) { media ->
                        if (media.pages.size == 1) pageCard(media.pages.first())
                        else summaryCard(media.title, media.cover, media.groups) { model.openMedia(media.id) }
                    }
                }
            }
        }
    }
    if (state.pendingRemoval.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = model::cancelRemoval, title = { Text(if (state.pendingRemoval.size == 1) "确定删除该视频？" else "确定删除选中视频？") },
            text = { Text(if (state.pendingRemoval.size == 1)
                "删除“${state.pendingRemoval.first().title}”及全部媒体分段的音视频文件？"
                else "删除选中的 ${state.pendingRemoval.size} 个视频及全部媒体分段的音视频文件？") },
            confirmButton = {
                TextButton(onClick = model::confirmRemoval, enabled = !state.removing) {
                    Text(if (state.removing) "正在删除" else "删除")
                }
            },
            dismissButton = { TextButton(onClick = model::cancelRemoval, enabled = !state.removing) { Text("取消") } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@UnstableApi
@Composable
private fun DownloadCard(
    group: DownloadGroup, selected: Boolean, selectionMode: Boolean,
    busy: Boolean, deleting: Boolean, positionMs: Long?, showVideoTitle: Boolean,
    onSelect: () -> Unit, onLongPress: () -> Unit, onPlay: () -> Unit,
    onPause: () -> Unit, onResume: () -> Unit, onRemove: () -> Unit,
) {
    val watchProgress = downloadWatchProgress(positionMs, group.durationMs)
    OutlinedCard(
        modifier = Modifier.fillMaxWidth().semantics { this.selected = selected }.combinedClickable(
            enabled = !busy, role = if (selectionMode) Role.Checkbox else Role.Button,
            onClick = {
                if (selectionMode) onSelect() else if (group.complete) onPlay()
                else if (group.paused || group.failed) onResume() else onPause()
            },
            onLongClickLabel = "选择下载", onLongClick = onLongPress,
        ),
        colors = CardDefaults.outlinedCardColors(containerColor = if (selected)
            MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (selectionMode) Checkbox(checked = selected, onCheckedChange = { onSelect() }, enabled = !busy)
                Box(
                    Modifier.width(if (selectionMode) 112.dp else 160.dp).height(if (selectionMode) 70.dp else 100.dp)
                        .clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    if (group.cover.isNotBlank()) AsyncImage(
                        model = if (group.cover.startsWith("//")) "https:${group.cover}" else group.cover,
                        contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                    ) else Icon(
                        Icons.Outlined.VideoLibrary, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center).size(32.dp),
                    )
                    downloadQualityLabel(group.first.videoQuality, group.first.qualityName).takeIf(String::isNotBlank)?.let { quality ->
                        Surface(color = Color.Black.copy(alpha = 0.65f), shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                            Text(quality, color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
                        }
                    }
                    watchProgress?.let { progress ->
                        Surface(
                            color = Color.Black.copy(alpha = 0.65f), shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 6.dp),
                        ) {
                            Text(progress.label, color = Color.White, style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
                        }
                        progress.fraction?.let { fraction ->
                            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().align(Alignment.BottomCenter))
                        }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (showVideoTitle) group.first.videoTitle else group.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (showVideoTitle && group.title != group.first.videoTitle) Text(group.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(downloadStatus(group.parts.map { it.state }, group.complete, group.parts.any { it.globallyPaused }, busy, deleting), style = MaterialTheme.typography.bodySmall)
                    if (group.first.ownerName.isNotBlank()) Text(group.first.ownerName, style = MaterialTheme.typography.bodySmall)
                    Text("${sizeText(group.bytes)} / ${sizeText(group.totalBytes)}", style = MaterialTheme.typography.bodySmall)
                    if (group.first.partCount > 1) Text(
                        "已完成 ${group.parts.count { it.complete }}/${group.first.partCount} 段",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (!group.complete) LinearProgressIndicator(
                progress = { (group.percent / 100).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(),
            )
            if (!selectionMode) Row {
                if (group.complete) TextButton(onClick = onPlay, enabled = !busy) { Text("播放") }
                else if (group.paused || group.failed) TextButton(onClick = onResume, enabled = !busy) {
                    Text(if (group.failed) "重试" else "继续")
                } else TextButton(onClick = onPause, enabled = !busy) { Text("暂停") }
                TextButton(onClick = onRemove, enabled = !busy) { Text("删除") }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun DownloadSummaryCard(title: String, cover: String, groups: List<DownloadGroup>, selectionMode: Boolean,
    selected: Boolean, busy: Boolean, onClick: () -> Unit, onLongClick: () -> Unit, onRemove: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth().semantics { this.selected = selected }.combinedClickable(
        enabled = !busy, role = if (selectionMode) Role.Checkbox else Role.Button,
        onClick = onClick, onLongClickLabel = "选择下载", onLongClick = onLongClick)) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (selectionMode) Checkbox(selected, { onClick() }, enabled = !busy)
            Box(Modifier.width(if (selectionMode) 112.dp else 160.dp).height(100.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                if (cover.isNotBlank()) AsyncImage(if (cover.startsWith("//")) "https:$cover" else cover, null,
                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Icon(Icons.Outlined.VideoLibrary, null, modifier = Modifier.align(Alignment.Center))
                Surface(color = Color.Black.copy(alpha = 0.65f), shape = RoundedCornerShape(4.dp), modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)) {
                    Text("${groups.size}个视频", color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(4.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(sizeText(groups.sumOf(DownloadGroup::bytes)) + "  " + groups.first().first.ownerName, style = MaterialTheme.typography.bodySmall)
                if (!selectionMode) TextButton(onClick = onRemove, enabled = !busy) { Text("删除") }
            }
        }
    }
}
