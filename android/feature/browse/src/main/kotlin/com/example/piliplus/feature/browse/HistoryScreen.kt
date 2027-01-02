package com.example.piliplus.feature.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.BiliApiClient
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryScreen(
    api: BiliApiClient, mid: Long?, source: BrowseDataSource, sessionKey: String?,
    history: LocalHistoryRepository?, feedback: RootFeedbackState?, smallCardWidth: Float,
    modifier: Modifier, navigate: (String, Map<String, String>) -> Unit, onBack: (() -> Unit)?,
) {
    @Composable fun tab(type: String) = viewModel<LibrarySearchViewModel>(key = "history:$mid:$sessionKey:$type") {
        LibrarySearchViewModel.create(api, "history", mapOf("type" to type), mid, source, checksMain = sessionKey != null)
    }
    val all = tab("all")
    val root by all.state.collectAsStateWithLifecycle()
    val categories = root.historyTabs
    val tabs = listOf(all) + categories.map { tab(it.first) }
    val lists = tabs.map { rememberLazyGridState() }
    val states = listOf(root) + tabs.drop(1).map { it.state.collectAsStateWithLifecycle().value }
    val selections = tabs.map { it.selection.collectAsStateWithLifecycle().value }
    val pager = rememberPagerState { tabs.size }
    val page = pager.currentPage.coerceIn(tabs.indices)
    val scope = rememberCoroutineScope()
    val vm = tabs[page]
    val selection = selections[page]
    val selecting = selection.checked.isNotEmpty()
    var clear by remember { mutableStateOf(false) }
    LaunchedEffect(vm) {
        if (vm.visitTab() && history != null) vm.syncHistoryPause(history, api, all)
    }
    tabs.forEachIndexed { index, model ->
        LibraryEffects("history", model, states[index], selections[index], feedback.takeIf { index == page }) { route, args ->
            if (index == page) navigate(route, args)
        }
    }
    if (feedback != null && states.any { it.busy }) DisposableEffect(feedback) {
        onDispose(feedback.beginRemoteLoading("请求中"))
    }
    BackHandler(selecting) { vm.select(emptySet()) }
    Scaffold(modifier = modifier, topBar = {
        if (selecting) LibrarySelectionBar("history", vm, selection.checked.size) else HistoryTopBar(
            root, states[page].busy, onBack, onSearch = { navigate("historySearch", emptyMap()) },
            onPrompt = all::promptHistoryPause,
            onConfirm = { if (history != null) vm.syncHistoryPause(history, api, all, confirm = true) },
            onClear = { clear = true }, onDeleteViewed = { vm.perform("removeViewedHistory") },
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            if (categories.isNotEmpty()) PrimaryTabRow(selectedTabIndex = page) {
                tabs.indices.forEach { index ->
                    Tab(selected = index == page, text = { Text(if (index == 0) "全部" else categories[index - 1].second) },
                        onClick = {
                            if (index == page) scope.launch { lists[index].animateScrollToItem(0) }
                            else if (!selection.working) {
                                if (selecting) vm.select(emptySet())
                                scope.launch { pager.animateScrollToPage(index, animationSpec = browseTabAnimation) }
                            }
                        })
                }
            }
            HorizontalPager(pager, userScrollEnabled = !selecting, modifier = Modifier.weight(1f)) { index ->
                val model = tabs[index]
                val state = states[index]
                PullToRefreshBox(isRefreshing = state.loading && state.items.isNotEmpty(), onRefresh = {
                    if (!selections[index].working) { model.select(emptySet()); model.refresh() }
                }) {
                    LibraryGrid("history", emptyMap(), model, state, selections[index], lists[index], api,
                        navigate, smallCardWidth, false, Modifier.padding(top = 7.dp))
                }
            }
        }
    }
    LibraryEditDialog("history", selection, vm::dismiss, vm::confirm)
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("提示") },
        text = { Text("啊叻？你要清空历史记录功能吗？") },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
        confirmButton = { TextButton(onClick = { clear = false; vm.clearHistory(tabs) }) { Text("确认清空") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryTopBar(
    state: BrowseState,
    busy: Boolean,
    onBack: (() -> Unit)?,
    onSearch: () -> Unit,
    onPrompt: (Boolean?) -> Unit,
    onConfirm: () -> Unit,
    onClear: () -> Unit,
    onDeleteViewed: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val paused = state.historyPaused

    Column {
        TopAppBar(
            title = { Text("观看记录", Modifier.testTag("page-frame-title")) },
            navigationIcon = {
                if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            },
            actions = {
                IconButton(onClick = onSearch) { Icon(Icons.Outlined.Search, "搜索") }
                Box {
                    IconButton(onClick = { expanded = true }, enabled = !busy) {
                        Icon(Icons.Outlined.MoreVert, "更多")
                    }
                    DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(text = { Text(if (paused) "恢复观看记录" else "暂停观看记录") }, onClick = {
                            expanded = false
                            onPrompt(!paused)
                        })
                        DropdownMenuItem(text = { Text("清空观看记录") }, onClick = {
                            expanded = false
                            onClear()
                        })
                        DropdownMenuItem(text = { Text("删除已看记录") }, onClick = {
                            expanded = false
                            onDeleteViewed()
                        })
                    }
                }
                Spacer(Modifier.width(6.dp))
            },
        )
        if (paused && state.historyTabs.isNotEmpty()) {
            val colors = MaterialTheme.colorScheme
            Row(
                Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .height(38.dp).background(colors.secondaryContainer.copy(alpha = 0.8f))
                    .padding(start = 16.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Info, null, Modifier.size(18.dp), tint = colors.onSecondaryContainer)
                Text("历史记录功能已关闭", Modifier.weight(1f).padding(start = 4.dp), color = colors.onSecondaryContainer,
                    style = MaterialTheme.typography.bodyMedium, lineHeight = 1.em)
                Text("点击开启", Modifier.clickable(enabled = !busy) { onPrompt(false) }
                    .padding(horizontal = 10.dp, vertical = 6.dp), color = colors.primary,
                    style = MaterialTheme.typography.bodyMedium, lineHeight = 1.em)
            }
        }
    }

    state.historyPauseTarget?.let { pause ->
        AlertDialog(
            onDismissRequest = { if (!busy) onPrompt(null) },
            title = { Text("提示") },
            text = { Text(if (pause) "啊叻？你要暂停历史记录功能吗？" else "啊叻？要恢复历史记录功能吗？") },
            dismissButton = {
                TextButton(onClick = { onPrompt(null) }, enabled = !busy) {
                    Text("取消", color = MaterialTheme.colorScheme.outline)
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = onConfirm) {
                    Text(if (pause) "确认暂停" else "确认恢复")
                }
            },
        )
    }
}
