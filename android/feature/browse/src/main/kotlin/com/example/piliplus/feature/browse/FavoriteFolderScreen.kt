package com.example.piliplus.feature.browse

import android.content.Intent
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.BiliApiClient
import kotlin.math.ceil

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FavoriteFolderScreen(
    args: Map<String, String>, navigate: (String, Map<String, String>) -> Unit,
    api: BiliApiClient, mid: Long?, source: BrowseDataSource, modifier: Modifier,
    settings: SettingsRepository?, feedback: RootFeedbackState?, enablePlayAll: Boolean, smallCardWidth: Float,
    folderResult: Map<String, String>?, onResultConsumed: () -> Unit, publications: DynamicPublications?,
    sessionKey: String?,
) {
    val vm: LibrarySearchViewModel = viewModel(key = "favoriteFolder:$args:$mid:$sessionKey") {
        LibrarySearchViewModel.create(api, "favoriteFolder", args, mid, source, checksMain = sessionKey != null)
    }
    val state = vm.state.collectAsStateWithLifecycle().value
    val selection = vm.selection.collectAsStateWithLifecycle().value
    val navigation by vm.navigation.collectAsStateWithLifecycle()
    val folder = state.header
    val list = rememberLazyGridState()
    val snackbar = remember { SnackbarHostState() }
    var cover by remember(vm) { mutableStateOf<BrowseItem?>(null) }
    var delete by remember(vm) { mutableStateOf<BrowseItem?>(null) }
    LaunchedEffect(vm, folderResult, state.loading, state.loadingMore, folder != null) {
        if (folderResult != null && vm.applyFavoriteFolderResult(folderResult)) onResultConsumed()
    }
    LaunchedEffect(vm, state.loading) {
        if (state.loading && state.items.isEmpty() && folder != null) list.requestScrollToItem(0)
    }
    LaunchedEffect(vm, navigation) {
        navigation?.let { vm.clearNavigation(); navigate(it.first, it.second) }
    }
    LaunchedEffect(vm, state.notice, selection.notice) {
        state.notice?.let {
            if (feedback != null) feedback.showNotice(it) else snackbar.showSnackbar(it)
            vm.clearNotice()
        }
        selection.notice?.let {
            if (feedback != null) feedback.showNotice(it) else snackbar.showSnackbar(it)
            vm.clearEditNotice()
        }
    }
    if (selection.sorting && folder != null) {
        FavoriteSortScreen(folder.title, state.items, state.hasMore, selection.working,
            onLoadMore = vm::loadMore, onBack = vm::cancelSort, onSave = vm::saveSort)
        return
    }
    if (selection.working && feedback != null &&
        (selection.share != null || selection.edit == LibraryEdit.MOVE || selection.edit == LibraryEdit.COPY)) {
        DisposableEffect(feedback) {
            feedback.showLoading()
            onDispose { feedback.setRemoteLoading(false) }
        }
    }
    val selecting = selection.checked.isNotEmpty()
    BackHandler(selecting) { vm.select(emptySet()) }
    fun open(item: BrowseItem, index: Int) {
        val context = mapOf(
            "mediaId" to (folder?.id ?: args["mediaId"].orEmpty()),
            "pageDesc" to state.filters["pageDesc"].orEmpty(),
            "title" to folder?.title.orEmpty(),
            "count" to state.totalResults?.toString().orEmpty(),
            "isOwner" to vm.canEdit.toString(),
        )
        vm.open(item.withLibraryPlayback("favoriteFolder", context, index, enablePlayAll))
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            if (selecting) FavoriteSelectionBar(state.items, selection.checked.size, vm)
            else FavoriteFolderBar(state, vm, mid, list, navigate) { delete = it }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (settings != null && (state.totalResults ?: 0) > 0) {
                LibraryPlayAllButton(vm, settings, enablePlayAll) {
                    state.firstPlayableLibraryItem()?.let { open(it, 0) }
                }
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.loading && state.items.isNotEmpty(),
            onRefresh = { if (!selection.working) { vm.select(emptySet()); vm.refresh() } },
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val columns = ceil(maxWidth.value / (2 * smallCardWidth.coerceAtLeast(1f))).toInt().coerceAtLeast(1)
                LazyVerticalGrid(GridCells.Fixed(columns), state = list, modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().height(125.dp).padding(horizontal = 12.dp).padding(top = 10.dp)) {
                            if (folder != null) FavoriteFolderHeader(
                                folder, vm.canEdit, !state.loading && state.error == null, state.busy,
                                onFavorite = { vm.perform("toggleFolderFavorite", folder) },
                                onMember = { navigate("member", mapOf("mid" to it.toString())) },
                            )
                        }
                    }
                    when {
                        state.items.isEmpty() && state.loading -> items(10) {
                            BrowseFeedSkeleton(horizontal = true, modifier = Modifier.fillMaxWidth().height(110.dp))
                        }
                        state.items.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                            BrowseFeedError(state.error, onRetry = { list.requestScrollToItem(0); vm.retry() })
                        }
                        else -> {
                            itemsIndexed(state.items) { index, item ->
                                FavoriteMediaRow(item, vm, selection, onOpen = { open(item, index) }, onCover = { cover = item })
                            }
                            if (state.error != null) item(span = { GridItemSpan(maxLineSpan) }) {
                                BrowseFeedError(state.error, onRetry = vm::retry)
                            } else item(key = "footer") {
                                if (state.hasMore && !state.loading) LaunchedEffect(vm, state.page, state.cursor) { vm.loadMore() }
                                Box(Modifier.fillMaxWidth().height(110.dp), contentAlignment = Alignment.Center) {
                                    Text(if (state.hasMore) "加载中..." else "没有更多了", fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    cover?.let { item ->
        BrowseCoverDialog(item, false, api, addLater = { vm.perform("addLater", item) }, onDismiss = { cover = null })
    }
    delete?.let { target ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text("确定删除该收藏夹?") },
            confirmButton = { TextButton(onClick = { delete = null; vm.perform("deleteFolder", target) }) { Text("确认") } },
            dismissButton = { TextButton(onClick = { delete = null }) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
        )
    }
    LibraryEditDialog("favoriteFolder", selection, vm::dismiss, vm::confirm)
    if (folder != null && selection.share != null) {
        val view = LocalView.current
        val haptic = settings?.preferences?.collectAsStateWithLifecycle()?.value?.feedBackEnable == true
        FavoriteShareSheet(folder, selection.share, api, navigate, selection.working, vm::shareDraft) {
            if (haptic) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            vm.publishShare(publications)
        }
    }
}

@Composable
internal fun FavoriteMediaRow(
    item: BrowseItem, vm: LibrarySearchViewModel, selection: LibrarySelection,
    onOpen: () -> Unit, onCover: () -> Unit,
) {
    val checked = selection.checked
    var removing by remember(item) { mutableStateOf(false) }
    FavoriteMediaCard(
        item, Modifier.fillMaxWidth().height(110.dp), selected = item in checked,
        onClick = {
            if (checked.isEmpty()) onOpen() else vm.select(if (item in checked) checked - item else checked + item)
        },
        onLongClick = if (checked.isNotEmpty()) null else if (vm.canEdit) ({ vm.select(setOf(item)) }) else onCover,
        onRemove = if (vm.canEdit) ({ removing = true }) else null,
    )
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("提示") },
        text = { Text("要取消收藏吗?") },
        confirmButton = { TextButton(onClick = {
            removing = false
            if (vm.canEdit) vm.perform("removeFavorite", item)
        }) { Text("确定取消") } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FavoriteSelectionBar(items: List<BrowseItem>, count: Int, vm: LibrarySearchViewModel) {
    TopAppBar(
        expandedHeight = 56.dp,
        navigationIcon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.select(emptySet()) }) { Icon(Icons.Outlined.Close, "取消") }
                Text("已选: $count", fontSize = 15.sp)
            }
        },
        title = {},
        actions = {
            TextButton(onClick = { vm.select(items.toSet()) }, modifier = Modifier.width(52.dp),
                contentPadding = PaddingValues(4.dp)) { Text("全选") }
            LibraryEdit.entries.forEach { edit ->
                TextButton(onClick = { vm.prepare(edit) }, modifier = Modifier.width(52.dp), contentPadding = PaddingValues(4.dp)) {
                    if (edit == LibraryEdit.DELETE) Text("删除", color = MaterialTheme.colorScheme.error)
                    else Text(edit.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.width(10.dp))
        },
    )
}

@Composable
internal fun NumericOrderMenu(reverse: Boolean, label: String, onSelect: (Boolean) -> Unit) {
    FolderOrderMenu(reverse.toString(), listOf("false" to "正序", "true" to "倒序"),
        icon = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.ArrowDownward, label, Modifier.size(18.dp))
                Text(if (reverse) "9\n1" else "1\n9", fontSize = 10.sp, lineHeight = 10.sp)
            }
        },
    ) { onSelect(it.toBoolean()) }
}

@Composable
private fun FolderOrderMenu(
    selected: String, options: List<Pair<String, String>>, icon: @Composable () -> Unit, onSelect: (String) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, content = icon)
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for ((value, label) in options) {
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    expanded = false
                    onSelect(value)
                }, modifier = if (selected == value) Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest) else Modifier)
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun FavoriteFolderBar(
    state: BrowseState, vm: LibrarySearchViewModel, currentMid: Long?, list: LazyGridState,
    navigate: (String, Map<String, String>) -> Unit, onDelete: (BrowseItem) -> Unit,
) {
    val collapsed by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    fun onOrder(key: String, value: String) {
        list.requestScrollToItem(0)
        vm.filters(mapOf(key to value))
    }
    TopAppBar(
        expandedHeight = 56.dp,
        navigationIcon = {
            IconButton(onClick = { navigate("back", emptyMap()) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
        },
        title = {
            if (collapsed) state.header?.let { folder ->
                Column {
                    Text(folder.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    Text("共${folder.raw.number("media_count")}条视频", style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        actions = {
            state.header?.let { folder ->
                IconButton(onClick = {
                    navigate("favSearch", mapOf("mediaId" to folder.id, "title" to folder.title, "type" to "0",
                        "count" to folder.raw.str("media_count"),
                        "isOwner" to vm.canEdit.toString()))
                }) { Icon(Icons.Outlined.Search, "搜索") }
                val context = LocalContext.current
                if (isPublicFavoriteFolder(folder.raw.number("attr", -1).toInt())) {
                    IconButton(onClick = {
                        val link = "https://www.bilibili.com/medialist/detail/ml${folder.id}"
                        try {
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
                                .setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), null))
                        } catch (error: RuntimeException) {
                            vm.shareFailed(error.message ?: "分享失败")
                        }
                    }) { Icon(Icons.Filled.Share, "分享", Modifier.size(22.dp)) }
                }
                val reverse = state.filters["pageDesc"] == "true"
                NumericOrderMenu(reverse, "页码顺序") { value ->
                    if ((state.totalResults ?: 0) > 0) onOrder("pageDesc", value.toString())
                }
                FolderOrderMenu(state.filters["order"] ?: "mtime",
                    listOf("mtime" to "最近收藏", "view" to "最多播放", "pubtime" to "最近投稿"),
                    icon = { Icon(Icons.AutoMirrored.Filled.Sort, "排序方式") },
                ) { value -> onOrder("order", value) }
                if (currentMid != null && currentMid > 0) {
                    var menuExpanded by rememberSaveable(folder.id) { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuExpanded = true }, enabled = !state.busy && !state.loading) {
                            Icon(Icons.Outlined.MoreVert, "更多", Modifier.size(22.dp))
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            if (vm.canEdit) {
                                DropdownMenuItem(text = { Text("排序") }, onClick = {
                                    menuExpanded = false
                                    vm.startSort()
                                })
                                DropdownMenuItem(text = { Text("编辑信息") }, onClick = {
                                    menuExpanded = false
                                    navigate("createFav", mapOf("mediaId" to folder.id))
                                })
                            } else DropdownMenuItem(text = {
                                Text(if (folder.raw.number("fav_state") == 1L) "取消收藏" else "收藏")
                            }, enabled = !state.busy, onClick = {
                                menuExpanded = false
                                vm.perform("toggleFolderFavorite", folder)
                            })
                            if (isPublicFavoriteFolder(folder.raw.number("attr", -1).toInt())) {
                                DropdownMenuItem(text = { Text("分享至动态") }, onClick = {
                                    menuExpanded = false
                                    vm.shareDraft(ReplyDraft())
                                })
                            }
                            if (vm.canEdit) {
                                DropdownMenuItem(text = { Text("清除失效内容") }, enabled = !state.busy, onClick = {
                                    menuExpanded = false
                                    vm.perform("cleanFolder", folder)
                                })
                                val attr = folder.raw.number("attr")
                                if (attr > 0 && attr and 2L != 0L) {
                                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                                    DropdownMenuItem(text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                                        enabled = !state.busy, onClick = {
                                            menuExpanded = false
                                            onDelete(folder)
                                        })
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}
