package com.example.piliplus.feature.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.BiliApiClient

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibrarySearchScreen(
    api: BiliApiClient, route: String, args: Map<String, String>, mid: Long?,
    onBack: () -> Unit, navigate: (String, Map<String, String>) -> Unit,
    feedback: RootFeedbackState, smallCardWidth: Float, enablePlayAll: Boolean,
    sessionKey: String? = null,
) {
    val vm: LibrarySearchViewModel = viewModel(key = "$route:$args:$mid:$sessionKey") {
        LibrarySearchViewModel.create(api, route, args, mid, checksMain = sessionKey != null)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val selection by vm.selection.collectAsStateWithLifecycle()
    val checked = selection.checked
    val selecting = checked.isNotEmpty()
    val list = rememberLazyGridState()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var query by rememberSaveable { mutableStateOf("") }
    var order by rememberSaveable { mutableStateOf("mtime") }
    var sorting by remember { mutableStateOf(false) }
    val submit = {
        if (query.isNotEmpty()) {
            keyboard?.hide()
            list.requestScrollToItem(0)
            vm.submitSearch(mapOf("keyword" to query, "order" to order))
        }
    }
    LaunchedEffect(Unit) { if (!selecting) focus.requestFocus() }
    LibraryEffects(route, vm, state, selection, feedback, navigate)
    BackHandler(enabled = selecting) { vm.select(emptySet()) }
    Scaffold(topBar = {
        if (selecting) LibrarySelectionBar(route, vm, checked.size) else TopAppBar(
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            },
            title = {
                MemberSearchInput(query, focus, { query = it }, submit) {
                    if (query.isEmpty()) onBack() else {
                        query = ""
                        vm.resetSearch()
                        focus.requestFocus()
                        keyboard?.show()
                    }
                }
            },
            actions = {
                IconButton(onClick = submit) { Icon(Icons.Outlined.Search, "搜索", Modifier.size(22.dp)) }
                if (route == "favSearch") Box {
                    IconButton(onClick = { sorting = true }) { Icon(Icons.Outlined.Sort, "排序方式") }
                    DropdownMenu(expanded = sorting, onDismissRequest = { sorting = false }) {
                        mapOf("mtime" to "最近收藏", "view" to "最多播放", "pubtime" to "最近投稿").forEach { (code, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { sorting = false; order = code; submit() })
                        }
                    }
                }
                Spacer(Modifier.width(10.dp))
            },
        )
    }) { padding ->
        LibraryGrid(route, args, vm, state, selection, list, api, navigate, smallCardWidth, enablePlayAll,
            Modifier.padding(padding).consumeWindowInsets(padding).imePadding(), query, submit)
    }
    LibraryEditDialog(route, selection, onDismiss = vm::dismiss, onConfirm = vm::confirm)
}

@Composable
internal fun LibraryEffects(
    route: String, vm: LibrarySearchViewModel, state: BrowseState, selection: LibrarySelection,
    feedback: RootFeedbackState?, navigate: (String, Map<String, String>) -> Unit,
) {
    val navigation by vm.navigation.collectAsStateWithLifecycle()
    LaunchedEffect(vm, navigation) {
        navigation?.let { vm.clearNavigation(); navigate(it.first, it.second) }
    }
    LaunchedEffect(vm, state.notice) { state.notice?.let { feedback?.showNotice(it); vm.clearNotice() } }
    LaunchedEffect(vm, selection.notice) {
        selection.notice?.let { feedback?.showNotice(it); vm.clearEditNotice() }
    }
    if (feedback != null && selection.working && (route !in setOf("later", "laterSearch") || selection.edit != null)) DisposableEffect(vm, feedback) {
        val close = feedback.beginRemoteLoading(if (selection.edit == LibraryEdit.DELETE) "请求中" else "loading...")
        onDispose(close)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibrarySelectionBar(route: String, vm: LibrarySearchViewModel, count: Int) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = { vm.select(emptySet()) }) { Icon(Icons.Outlined.Close, "取消") }
        },
        title = { Text("已选: $count") },
        actions = {
            TextButton(onClick = vm::selectAll) { Text("全选") }
            LibraryEdit.entries.forEach { edit ->
                if (route != "historySearch" && route != "history" || edit == LibraryEdit.DELETE) {
                    TextButton(onClick = { vm.prepare(edit) }) {
                        Text(edit.label, color = if (edit == LibraryEdit.DELETE) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryGrid(
    route: String, args: Map<String, String>, vm: LibrarySearchViewModel, state: BrowseState,
    selection: LibrarySelection, list: LazyGridState, api: BiliApiClient,
    navigate: (String, Map<String, String>) -> Unit, smallCardWidth: Float, enablePlayAll: Boolean,
    modifier: Modifier = Modifier, query: String = "", submit: () -> Unit = vm::retry,
) {
    val checked = selection.checked
    val selecting = checked.isNotEmpty()
    val currentQuery by rememberUpdatedState(query)
    val later = route == "later" || route == "laterSearch"
    val history = route == "history" || route == "historySearch"
    var removal by remember(vm) { mutableStateOf<BrowseItem?>(null) }
    var cover by remember(vm) { mutableStateOf<BrowseItem?>(null) }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val columns = kotlin.math.ceil(maxWidth.value / (2 * smallCardWidth.coerceAtLeast(1f))).toInt().coerceAtLeast(1)
        LazyVerticalGrid(GridCells.Fixed(columns), state = list, modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if ((route == "later" || route == "history") && state.items.isEmpty() && state.error == null &&
                (state.loading || route == "later" && state.totalResults == null)) items(10) {
                BrowseFeedSkeleton(horizontal = true, modifier = Modifier.fillMaxWidth().height(110.dp))
            } else if (state.items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                if (route == "later" || route == "history") BrowseFeedError(state.error, onRetry = vm::retry)
                else if (state.loading || state.loadingMore || state.filters["keyword"] == null) BrowseFeedError()
                else if (route == "historySearch" && state.error != null) BrowseFeedError(state.error, onRetry = vm::retry)
                else BrowseFeedError(state.error, onRetry = submit)
            }
            itemsIndexed(state.items) { index, item ->
                if (route == "favSearch") {
                    FavoriteMediaRow(item, vm, selection, onOpen = {
                        vm.open(item.withLibraryPlayback(route, args, index, enablePlayAll))
                    }, onCover = { cover = item })
                    return@itemsIndexed
                }
                fun toggle() = vm.toggleSelection(item)
                Box {
                    HorizontalFeedCard(item, navigate,
                        Modifier.fillMaxWidth().height(110.dp), libraryRoute = route, checked = item in checked,
                        onClick = {
                            if (selecting) toggle()
                            else vm.open(item.withLibraryPlayback(route, args, index, enablePlayAll))
                        }) {
                        if (!vm.canEdit) cover = item else if (!selecting) toggle()
                    }
                    if (!selecting && history) key(item.rowId) {
                        HistoryItemMenu(item, navigate, onAddLater = { vm.historyAction(item, delete = false) },
                            onDelete = {
                                if (route == "history") vm.perform("removeHistory", item)
                                else vm.historyAction(item, delete = true)
                            },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp))
                    }
                    if (later) TooltipBox(
                        modifier = Modifier.align(Alignment.BottomEnd).offset(x = (-12).dp, y = 3.dp),
                        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                        tooltip = { PlainTooltip { Text("移除") } }, state = rememberTooltipState(),
                    ) {
                        IconButton(onClick = { removal = item }, enabled = !selection.working, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Outlined.Close, "移除", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
            if (route != "history" && state.items.isNotEmpty() && state.error != null) item(span = { GridItemSpan(maxLineSpan) }) {
                BrowseFeedError(state.error, onRetry = vm::retry)
            }
        }
    }
    val pageError = state.error.takeUnless { route == "history" }
    LaunchedEffect(vm, state.items.size, state.items.lastOrNull()?.rowId, state.hasMore, pageError) {
        val count = state.items.size
        if (count > 0 && state.hasMore && pageError == null) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index == count - 1 }
                .collect { visible ->
                    if (visible) {
                        if (route == "laterSearch") vm.loadMoreSearch(currentQuery) else vm.loadMore()
                    }
                }
        }
    }
    cover?.let { item ->
        BrowseCoverDialog(item, false, api, addLater = { vm.perform("addLater", item) }, onDismiss = { cover = null })
    }
    removal?.let { item ->
        AlertDialog(
            onDismissRequest = { removal = null },
            title = { Text("提示") }, text = { Text("即将移除该视频，确定是否移除") },
            dismissButton = { TextButton(onClick = { removal = null }) {
                Text("取消", color = MaterialTheme.colorScheme.outline)
            } },
            confirmButton = { TextButton(onClick = { removal = null; vm.removeLater(item) }) { Text("确认移除") } },
        )
    }
}

@Composable
internal fun HistoryItemMenu(
    item: BrowseItem,
    navigate: (String, Map<String, String>) -> Unit,
    onAddLater: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(29.dp)) {
            Icon(Icons.Outlined.MoreVert, "功能菜单", Modifier.size(18.dp))
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            val author = item.metadata.ownerMid
            if (author != null && item.metadata.ownerName.isNotEmpty()) {
                DropdownMenuItem(text = { Text("访问：${item.metadata.ownerName}") }, onClick = {
                    expanded = false
                    navigate("member", mapOf("mid" to author.toString()))
                })
            }
            if (item.canQueueHistory()) DropdownMenuItem(text = { Text("稍后再看") }, onClick = {
                expanded = false
                onAddLater()
            })
            DropdownMenuItem(text = { Text("删除记录") }, onClick = {
                expanded = false
                onDelete()
            })
        }
    }
}
