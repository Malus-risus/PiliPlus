package com.example.piliplus.feature.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
) {
    val vm: LibrarySearchViewModel = viewModel(key = "$route:$args:$mid") {
        LibrarySearchViewModel.create(api, route, args, mid)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val selection by vm.selection.collectAsStateWithLifecycle()
    val navigation by vm.navigation.collectAsStateWithLifecycle()
    val checked = selection.checked
    val selecting = checked.isNotEmpty()
    val list = rememberLazyGridState()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var query by rememberSaveable { mutableStateOf("") }
    var order by rememberSaveable { mutableStateOf("mtime") }
    var sorting by remember { mutableStateOf(false) }
    var cover by remember { mutableStateOf<BrowseItem?>(null) }
    val submit = {
        if (query.isNotEmpty()) {
            keyboard?.hide()
            list.requestScrollToItem(0)
            vm.filters(mapOf("keyword" to query, "order" to order))
        }
    }
    LaunchedEffect(Unit) { if (!selecting) focus.requestFocus() }
    LaunchedEffect(navigation) {
        navigation?.let { vm.clearNavigation(); navigate(it.first, it.second) }
    }
    LaunchedEffect(state.notice) { state.notice?.let { feedback.showNotice(it); vm.clearNotice() } }
    LaunchedEffect(selection.notice) {
        selection.notice?.let { feedback.showNotice(it); vm.clearEditNotice() }
    }
    if (selection.working) DisposableEffect(feedback) {
        feedback.showLoading(if (selection.edit == LibraryEdit.DELETE) "请求中" else "loading...")
        onDispose { feedback.setRemoteLoading(false) }
    }
    BackHandler(enabled = selecting) { vm.select(emptySet()) }
    Scaffold(topBar = {
        if (selecting) TopAppBar(
            navigationIcon = {
                IconButton(onClick = { vm.select(emptySet()) }) { Icon(Icons.Outlined.Close, "取消") }
            },
            title = { Text("已选: ${checked.size}") },
            actions = {
                TextButton(onClick = { vm.select(state.items.toSet()) }) { Text("全选") }
                LibraryEdit.entries.forEach { edit ->
                    if (route != "historySearch" || edit == LibraryEdit.DELETE) {
                        TextButton(onClick = { vm.prepare(edit) }) {
                            Text(edit.label, color = if (edit == LibraryEdit.DELETE) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
            },
        ) else TopAppBar(
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            },
            title = {
                MemberSearchInput(query, focus, { query = it }, submit) {
                    if (query.isEmpty()) onBack() else {
                        query = ""
                        vm.clearSearch()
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
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            val columns = kotlin.math.ceil(maxWidth.value / (2 * smallCardWidth.coerceAtLeast(1f))).toInt().coerceAtLeast(1)
            LazyVerticalGrid(GridCells.Fixed(columns), state = list, modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (state.items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    if (state.loading || state.filters["keyword"] == null) BrowseFeedError()
                    else BrowseFeedError(state.error, onRetry = submit)
                }
                itemsIndexed(state.items) { index, item ->
                    fun toggle() = vm.select(if (item in checked) checked - item else checked + item)
                    Box {
                        HorizontalFeedCard(item, { _, _ ->
                            vm.open(item.withLibraryPlayback(route, args, index, enablePlayAll))
                        },
                            Modifier.fillMaxWidth().height(110.dp), libraryRoute = route,
                            onSelect = if (selecting) ::toggle else null) {
                            if (!vm.canEdit) cover = item else if (!selecting) toggle()
                        }
                        if (!selecting && route == "historySearch") key(item.id) {
                            var expanded by remember { mutableStateOf(false) }
                            Box(Modifier.align(Alignment.TopEnd)) {
                                IconButton(onClick = { expanded = true }) {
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
                                        vm.historyAction(item, delete = false)
                                    })
                                    DropdownMenuItem(text = { Text("删除记录") }, onClick = {
                                        expanded = false
                                        vm.historyAction(item, delete = true)
                                    })
                                }
                            }
                        }
                        if (selecting) Checkbox(checked = item in checked, onCheckedChange = { toggle() },
                            modifier = Modifier.align(Alignment.TopEnd))
                    }
                }
                if (state.items.isNotEmpty() && state.error != null) item(span = { GridItemSpan(maxLineSpan) }) {
                    BrowseFeedError(state.error, onRetry = vm::retry)
                }
            }
        }
    }
    LaunchedEffect(vm, state.items.size, state.hasMore, state.error) {
        val count = state.items.size
        if (count > 0 && state.hasMore && state.error == null) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index == count - 1 }
                .collect { if (it) vm.loadMore() }
        }
    }
    cover?.let { item ->
        BrowseCoverDialog(item, false, api, addLater = { vm.perform("addLater", item) }, onDismiss = { cover = null })
    }
    selection.edit?.let { edit ->
        var target by rememberSaveable(edit) { mutableStateOf<Long?>(null) }
        val deleting = edit == LibraryEdit.DELETE
        AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text(if (deleting) "提示" else edit.label + "到") },
            text = {
                if (deleting) Text(when (route) {
                    "historySearch" -> "确认删除所选历史记录吗？"
                    "laterSearch" -> "确认删除所选稍后再看吗？"
                    else -> "确认删除所选收藏吗？"
                }) else Column(Modifier.verticalScroll(rememberScrollState())) {
                    selection.folders.forEach { folder ->
                        val id = folder.id.toLongOrNull() ?: return@forEach
                        Row(Modifier.fillMaxWidth().clickable { target = id }.heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = target == id, onClick = { target = id })
                            Text(folder.title)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.confirm(target) }) { Text("确认") } },
            dismissButton = { TextButton(onClick = vm::dismiss) { Text("取消") } },
        )
    }
}
