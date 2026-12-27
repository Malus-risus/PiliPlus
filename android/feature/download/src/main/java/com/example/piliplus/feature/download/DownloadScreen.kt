package com.example.piliplus.feature.download

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import coil3.compose.AsyncImage
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.long
import com.example.piliplus.feature.player.OfflineDownload
import com.example.piliplus.feature.player.OfflinePlayerScreen
import com.example.piliplus.feature.player.PlaybackProgressStore

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun DownloadScreen(
    repository: BiliRepository,
    onBack: () -> Unit = {},
    onPlay: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    progressStore: PlaybackProgressStore? = null,
    feedback: RootFeedbackState? = null,
    onOpenVideo: ((OfflineDownload) -> Unit)? = null,
    onOpenAudio: ((OfflineDownload) -> Unit)? = null,
    onOpenOwner: ((Long, String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val model: DownloadViewModel = viewModel(
        factory = remember(context, repository) { DownloadViewModel.factory(context, repository) },
    )
    val state by model.state.collectAsStateWithLifecycle()
    var play by rememberSaveable { mutableStateOf<String?>(null) }
    var actionGroups by remember { mutableStateOf<List<DownloadGroup>>(emptyList()) }
    var segmentGroup by remember { mutableStateOf<DownloadGroup?>(null) }
    var moreGroup by remember { mutableStateOf<DownloadGroup?>(null) }
    var searchVisible by rememberSaveable { mutableStateOf(state.query != null || state.searchText.isNotEmpty()) }

    fun notice(text: String) {
        if (feedback != null) feedback.showNotice(text) else Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(state.query) { if (state.query != null) searchVisible = true }
    LaunchedEffect(state.showLoading, state.updating) {
        if (state.showLoading && state.updating) feedback?.showLoading(onUserDismiss = model::cancelUpdate)
        else feedback?.setRemoteLoading(state.showLoading)
    }
    DisposableEffect(feedback) { onDispose { feedback?.setRemoteLoading(false) } }
    LaunchedEffect(state.error) { state.error?.let { notice(it); model.clearError() } }
    LaunchedEffect(Unit) { model.refreshProgress() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.refreshProgress() }

    BackHandler(play != null) { play = null }
    play?.let {
        OfflinePlayerScreen(it, onBack = { play = null }, modifier = modifier, progressStore = progressStore)
        return
    }
    BackHandler(state.selectionMode) { model.back() }
    BackHandler(state.query != null && !state.selectionMode) { model.closeSearch(); searchVisible = false }
    BackHandler(!state.selectionMode && state.pageId != null) { model.back() }
    BackHandler(!state.selectionMode && state.mediaId != null) { model.back() }

    fun playGroup(group: DownloadGroup) {
        if (onPlay != null) onPlay(group.first.id) else play = group.first.id
    }

    fun updateGroups(groups: List<DownloadGroup>, action: DownloadUpdate) {
        actionGroups = emptyList()
        model.update(groups, action)
    }

    @Composable
    fun actionMenu(groups: List<DownloadGroup>, onDismiss: () -> Unit) {
        val group = groups.first()
        val hasSegments = downloadSegmentRows(group.first.sidecar).isNotEmpty()
        val episode = group.first.episodeId != null
        val completed = group.complete
        Dialog(onDismissRequest = onDismiss) {
            Column(
                Modifier.background(PiliPlusTheme.surfaces.dialogBackgroundColor, RoundedCornerShape(28.dp))
                    .padding(vertical = 12.dp).widthIn(min = 280.dp),
            ) {
                DownloadDialogOption("删除") { onDismiss(); model.requestRemoval(groups) }
                DownloadDialogOption("更新弹幕") { onDismiss(); updateGroups(groups, DownloadUpdate.DANMAKU) }
                if (hasSegments) DownloadDialogOption("空降片段") { onDismiss(); segmentGroup = group }
                if (completed) {
                    if (episode) DownloadDialogOption("更新空降、音量均衡") { onDismiss(); updateGroups(groups, DownloadUpdate.VOLUME) }
                    else {
                        DownloadDialogOption("更新合集信息") { onDismiss(); updateGroups(groups, DownloadUpdate.SEASON) }
                        DownloadDialogOption("更新空降片段") { onDismiss(); updateGroups(groups, DownloadUpdate.SEGMENTS) }
                        DownloadDialogOption("更新音量均衡") { onDismiss(); updateGroups(groups, DownloadUpdate.VOLUME) }
                    }
                    DownloadDialogOption("更新字幕、分段信息") { onDismiss(); updateGroups(groups, DownloadUpdate.PLAY_INFO) }
                }
            }
        }
    }

    @Composable
    fun moreMenu(group: DownloadGroup, onDismiss: () -> Unit) {
        val entry = group.first
        Dialog(onDismissRequest = onDismiss) {
            Column(
                Modifier.background(PiliPlusTheme.surfaces.dialogBackgroundColor, RoundedCornerShape(28.dp))
                    .padding(vertical = 12.dp).widthIn(min = 280.dp),
            ) {
                DownloadDialogOption("听音频") { onDismiss(); if (onOpenAudio != null) onOpenAudio(entry) else notice("暂无音频入口") }
                DownloadDialogOption("查看详情页") { onDismiss(); if (onOpenVideo != null) onOpenVideo(entry) else notice("暂无详情入口") }
                DownloadDialogOption("复制缓存路径") {
                    onDismiss()
                    val path = entry.entryPath.orEmpty()
                    if (path.isNotEmpty()) runCatching {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("PiliPlus", path))
                    }.onSuccess { notice("已复制") }.onFailure { notice("复制失败") }
                }
                val ownerId = entry.sidecar.long("owner_id")
                if (ownerId > 0) DownloadDialogOption("访问${if (entry.ownerName.isNotBlank()) "：${entry.ownerName}" else "用户主页"}") {
                    onDismiss()
                    if (onOpenOwner != null) onOpenOwner(ownerId, entry.ownerName) else notice("暂无用户主页入口")
                }
            }
        }
    }
    @Composable
    fun groupCard(group: DownloadGroup, showVideoTitle: Boolean) {
        DownloadCard(
            group = group,
            selected = group.id in state.selectedIds,
            selectionMode = state.selectionMode,
            busy = group.id in state.busyIds || group.removing,
            deleting = group.id in state.deletingIds,
            positionMs = state.progress[group.id],
            showVideoTitle = showVideoTitle,
            onClick = {
                when {
                    state.selectionMode -> model.toggle(DownloadRow(listOf(group)))
                    group.complete -> playGroup(group)
                    group.downloading -> model.pause(group.id)
                    else -> model.resume(group.id)
                }
            },
            onLongPress = {
                if (state.selectionMode) model.toggle(DownloadRow(listOf(group))) else actionGroups = listOf(group)
            },
            onMore = { moreGroup = group },
        )
    }

    @Composable
    fun rowCard(row: DownloadRow, showVideoTitle: Boolean) {
        if (row.groups.size == 1) groupCard(row.groups.first(), showVideoTitle)
        else DownloadSummaryCard(
            row = row,
            selected = state.selectionMode && state.selectedIds.containsAll(row.ids),
            selectionMode = state.selectionMode,
            busy = row.ids.any { it in state.busyIds || it in state.deletingIds },
            onClick = {
                when {
                    state.selectionMode -> model.toggle(row)
                    row.collection -> model.open(row)
                    else -> playGroup(row.groups.first())
                }
            },
            onLongPress = {
                if (state.selectionMode) model.toggle(row) else actionGroups = row.groups
            },
        )
    }

    Scaffold(modifier = modifier, topBar = {
        if (searchVisible || state.query != null) {
            DownloadSearchBar(
                value = state.searchText,
                onValueChange = model::editSearch,
                onSubmit = model::submitSearch,
                onClear = {
                    val wasEmpty = state.searchText.isEmpty()
                    model.clearSearch()
                    if (wasEmpty) searchVisible = false
                },
                onBack = {
                    if (state.searchText.isNotEmpty()) {
                        model.editSearch("")
                        model.clearSearch()
                    } else {
                        model.closeSearch()
                        searchVisible = false
                    }
                },
                multiSelect = state.selectionMode,
                selectionCount = state.selectedRows.size,
                canSelect = state.selectable.isNotEmpty(),
                canUpdate = state.selectedGroups.isNotEmpty() && !state.updating && !state.removing,
                canRemove = state.selectedIds.isNotEmpty() && !state.removing && !state.updating,
                onCancelSelection = model::back,
                onSelectAll = model::selectAll,
                onStartSelection = model::startSelection,
                onUpdate = { model.update(state.selectedGroups, it) },
                onRemove = { model.requestRemoval(state.selectedGroups) },
            )
        } else {
            DownloadTopBar(
                title = if (state.selectionMode) "已选: ${state.selectedRows.size}" else state.title,
                selectionMode = state.selectionMode,
                canSelect = state.selectable.isNotEmpty(),
                canUpdate = state.selectedGroups.isNotEmpty() && !state.updating && !state.removing,
                canRemove = state.selectedIds.isNotEmpty() && !state.removing && !state.updating,
                showSearch = state.home,
                showMultiSelect = state.home || state.pageId != null || state.mediaId != null,
                onBack = { if (state.selectionMode || state.pageId != null || state.mediaId != null) model.back() else onBack() },
                onSelectAll = model::selectAll,
                onStartSelection = model::startSelection,
                onSearch = { model.openSearch(); searchVisible = true },
                onUpdate = { model.update(state.selectedGroups, it) },
                onRemove = { model.requestRemoval(state.selectedGroups) },
            )
        }
    }) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding).imePadding()) {
            val width = constraints.maxWidth / LocalDensity.current.density
            val columns = downloadGridColumnCount(width, state.smallCardWidth)
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (state.home && state.active != null) {
                    val active = state.active!!
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("正在缓存 (${state.waiting.size})", Modifier.padding(start = 12.dp, top = 12.dp, bottom = 7.dp))
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        DownloadQueueCard(
                            group = active,
                            busy = active.id in state.busyIds || active.removing,
                            onClick = { if (active.downloading) model.pause(active.id) else model.resume(active.id) },
                        )
                    }
                }
                if (state.home && state.completedRows.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text("已缓存视频", Modifier.padding(start = 12.dp,
                            top = if (state.waiting.isEmpty()) 0.dp else 7.dp, bottom = 7.dp))
                    }
                }
                val rows = state.rows
                if (rows.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { DownloadEmpty() }
                } else {
                    items(rows, key = { it.ids.sorted().joinToString() }) { row ->
                        rowCard(row, showVideoTitle = state.pageId == null)
                    }
                }
            }
        }
    }

    actionGroups.takeIf { it.isNotEmpty() }?.let { groups ->
        actionMenu(groups) { actionGroups = emptyList() }
    }
    segmentGroup?.let { group ->
        val rows = downloadSegmentRows(group.first.sidecar)
        Dialog(onDismissRequest = { segmentGroup = null }) {
            Column(
                Modifier.background(PiliPlusTheme.surfaces.dialogBackgroundColor, RoundedCornerShape(28.dp))
                    .padding(vertical = 10.dp).widthIn(min = 300.dp).heightIn(max = 520.dp),
            ) {
                rows.forEach { segment ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(segment.category, style = MaterialTheme.typography.bodyMedium)
                        Text(segment.range, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    moreGroup?.let { moreMenu(it) { moreGroup = null } }
    if (state.pendingRemoval.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = model::cancelRemoval,
            title = { Text(removalTitle(state.selectionMode, state.pendingRemoval.size)) },
            confirmButton = { TextButton(onClick = model::confirmRemoval, enabled = !state.removing) { Text("确认") } },
            dismissButton = { TextButton(onClick = model::cancelRemoval, enabled = !state.removing) {
                Text("取消", color = MaterialTheme.colorScheme.outline)
            } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadTopBar(
    title: String, selectionMode: Boolean, canSelect: Boolean, canUpdate: Boolean, canRemove: Boolean,
    showSearch: Boolean, showMultiSelect: Boolean, onBack: () -> Unit, onSelectAll: () -> Unit,
    onStartSelection: () -> Unit, onSearch: () -> Unit, onUpdate: (DownloadUpdate) -> Unit, onRemove: () -> Unit,
) {
    var updateMenu by remember { mutableStateOf(false) }
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                if (selectionMode) Icon(Icons.Outlined.Clear, "取消", Modifier.size(24.dp))
                else Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", Modifier.size(24.dp))
            }
        },
        actions = {
            if (selectionMode) {
                TextButton(onClick = onSelectAll) { Text("全选") }
                Box {
                    TextButton(onClick = { updateMenu = true }, enabled = canUpdate) { Text("更新", color = MaterialTheme.colorScheme.onSurface) }
                    DropdownMenu(expanded = updateMenu, onDismissRequest = { updateMenu = false }) {
                        DownloadUpdate.entries.forEach { action ->
                            DropdownMenuItem(text = { Text(action.label) }, onClick = { updateMenu = false; onUpdate(action) })
                        }
                    }
                }
                TextButton(onClick = onRemove, enabled = canRemove) { Text("移除", color = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.width(6.dp))
            } else {
                if (showSearch) IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, "搜索", Modifier.size(22.dp)) }
                if (showMultiSelect) IconButton(onClick = onStartSelection, enabled = canSelect) {
                    Icon(Icons.Default.EditNote, "多选", Modifier.size(24.dp))
                }
                Spacer(Modifier.width(6.dp))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadSearchBar(
    value: String, onValueChange: (String) -> Unit, onSubmit: () -> Unit, onClear: () -> Unit, onBack: () -> Unit,
    multiSelect: Boolean, selectionCount: Int, canSelect: Boolean, canUpdate: Boolean, canRemove: Boolean,
    onCancelSelection: () -> Unit, onSelectAll: () -> Unit, onStartSelection: () -> Unit,
    onUpdate: (DownloadUpdate) -> Unit, onRemove: () -> Unit,
) {
    if (multiSelect) {
        DownloadTopBar(
            title = "已选: $selectionCount", selectionMode = true, canSelect = canSelect, canUpdate = canUpdate,
            canRemove = canRemove, showSearch = false, showMultiSelect = false, onBack = onCancelSelection,
            onSelectAll = onSelectAll, onStartSelection = onStartSelection, onSearch = {}, onUpdate = onUpdate, onRemove = onRemove,
        )
        return
    }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val manager = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.requestFocus(); keyboard?.show() }
    TopAppBar(
        title = {
            BasicTextField(
                value = value, onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit(); manager.clearFocus() }),
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) Text("搜索", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        field()
                    }
                },
            )
        },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", Modifier.size(24.dp)) } },
        actions = {
            IconButton(onClick = onClear) { Icon(Icons.Outlined.Clear, "清空", Modifier.size(22.dp)) }
            IconButton(onClick = onSubmit) { Icon(Icons.Outlined.Search, "搜索", Modifier.size(22.dp)) }
            IconButton(onClick = onStartSelection, enabled = canSelect) { Icon(Icons.Default.EditNote, "多选", Modifier.size(24.dp)) }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@UnstableApi
@Composable
private fun DownloadCard(
    group: DownloadGroup, selected: Boolean, selectionMode: Boolean, busy: Boolean, deleting: Boolean,
    positionMs: Long?, showVideoTitle: Boolean, onClick: () -> Unit, onLongPress: () -> Unit, onMore: () -> Unit,
) {
    val progress = downloadWatchProgress(positionMs, group.durationMs)
    Row(
        Modifier.fillMaxWidth().semantics { this.selected = selected }
            .combinedClickable(enabled = !busy, role = if (selectionMode) Role.Checkbox else Role.Button,
                onClick = onClick, onLongClick = onLongPress)
            .padding(horizontal = 12.dp, vertical = 5.dp).height(100.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.width(160.dp).height(100.dp)) {
            DownloadCover(group.cover)
            downloadQualityLabel(group.first.videoQuality, group.first.qualityName).takeIf(String::isNotBlank)?.let {
                Badge(it, Modifier.align(Alignment.TopEnd).padding(6.dp), bold = true)
            }
            if (progress != null) {
                Column(Modifier.align(Alignment.BottomEnd).fillMaxWidth()) {
                    Badge(progress.label, Modifier.align(Alignment.End).padding(end = 6.dp, bottom = 3.dp), bold = false)
                    progress.fraction?.let { fraction ->
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(4.dp),
                            color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.secondaryContainer)
                    }
                }
            } else if (group.durationMs > 0) {
                Badge(downloadTimeText(group.durationMs), Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 7.dp), bold = true)
            }
            if (selected) DownloadSelectMask(Modifier.align(Alignment.Center))
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text(if (showVideoTitle) group.first.videoTitle.ifBlank { group.title } else group.title,
                maxLines = 2, overflow = TextOverflow.Ellipsis, letterSpacing = 0.3.sp)
            if (showVideoTitle && group.title != group.first.videoTitle && group.title.isNotBlank()) Text(
                group.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            if (group.complete) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(group.subtitle(), Modifier.weight(1f), fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.outline)
                    IconButton(onClick = onMore, modifier = Modifier.size(29.dp)) {
                        Icon(Icons.Outlined.MoreVert, "更多", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
                    }
                }
            } else DownloadProgress(group, busy, deleting)
        }
    }
}

@UnstableApi
private fun DownloadGroup.subtitle(): String =
    downloadSizeText(bytes) + if (first.ownerName.isEmpty()) "" else "  ${first.ownerName}"

@UnstableApi
@Composable
private fun DownloadQueueCard(group: DownloadGroup, busy: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(enabled = !busy, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp).height(110.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.width(160.dp).height(100.dp)) {
            DownloadCover(group.cover)
            downloadQualityLabel(group.first.videoQuality, group.first.qualityName).takeIf(String::isNotBlank)?.let {
                Badge(it, Modifier.align(Alignment.TopEnd).padding(6.dp), bold = true)
            }
            if (group.first.durationMs > 0) Badge(downloadTimeText(group.durationMs),
                Modifier.align(Alignment.BottomEnd).padding(6.dp), bold = false)
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text(group.first.videoTitle.ifBlank { group.title }, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (group.title != group.first.videoTitle && group.title.isNotBlank()) Text(group.title, maxLines = 1,
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { DownloadProgress(group, busy, false) }
            }
        }
    }
}

@UnstableApi
@Composable
private fun DownloadProgress(group: DownloadGroup, busy: Boolean, deleting: Boolean) {
    val status = downloadStatus(group.parts.map { it.state }, group.complete, group.parts.any { it.globallyPaused }, busy, deleting)
    val progress = (group.percent / 100f).coerceIn(0f, 1f)
    val total = group.totalBytes.takeIf { it > 0 }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(status, fontSize = 12.sp, lineHeight = 12.sp, color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.weight(1f))
            if (total != null) Text("${downloadSizeText(group.bytes)}/${downloadSizeText(total)}",
                fontSize = 12.sp, lineHeight = 12.sp, color = MaterialTheme.colorScheme.outline)
        }
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(3.dp),
            color = MaterialTheme.colorScheme.outline, trackColor = MaterialTheme.colorScheme.secondaryContainer)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@UnstableApi
@Composable
private fun DownloadSummaryCard(
    row: DownloadRow, selected: Boolean, selectionMode: Boolean, busy: Boolean, onClick: () -> Unit, onLongPress: () -> Unit,
) {
    val count = row.groups.size
    val season = row.collection
    Row(
        Modifier.fillMaxWidth().semantics { this.selected = selected }
            .combinedClickable(enabled = !busy, role = if (selectionMode) Role.Checkbox else Role.Button,
                onClick = onClick, onLongClick = onLongPress)
            .padding(horizontal = 12.dp, vertical = 5.dp).height(100.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.width(160.dp).height(100.dp)) {
            DownloadCover(row.cover)
            if (season) Badge("合集", Modifier.align(Alignment.TopEnd).padding(6.dp), bold = true)
            Badge("${count}个视频", Modifier.align(Alignment.BottomEnd).padding(6.dp), bold = false)
            if (selected) DownloadSelectMask(Modifier.align(Alignment.Center))
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text(row.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, letterSpacing = 0.3.sp)
            Text(row.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
        }
    }
}

@Composable
private fun DownloadCover(cover: String) {
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp))
        .background(MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.4f))) {
        if (cover.isNotBlank()) AsyncImage(
            model = if (cover.startsWith("//")) "https:$cover" else cover,
            contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
        ) else Image(painterResource(R.drawable.download_loading), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun DownloadSelectMask(modifier: Modifier = Modifier) {
    Box(modifier.size(34.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f), RoundedCornerShape(50)),
        contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Done, "取消选择", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun Badge(text: String, modifier: Modifier = Modifier, bold: Boolean) {
    Text(text, modifier.background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
            .padding(horizontal = 3.dp, vertical = 2.dp),
        color = Color.White, fontSize = 11.sp, lineHeight = 11.sp,
        fontWeight = if (bold) FontWeight.Bold else null, maxLines = 1)
}

@Composable
private fun DownloadEmpty() {
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.download_http_error), null, Modifier.height(200.dp))
        Spacer(Modifier.height(30.dp))
        Text("没有数据", Modifier.padding(horizontal = 16.dp, vertical = 5.dp),
            textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall)
    }
}












@Composable
private fun DownloadDialogOption(label: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(0.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    ) { Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Start) }
}
