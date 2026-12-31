package com.example.piliplus.feature.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.BiliApiClient
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LaterScreen(
    api: BiliApiClient, mid: Long?, source: BrowseDataSource, sessionKey: String?,
    settings: SettingsRepository?, feedback: RootFeedbackState?, enablePlayAll: Boolean, smallCardWidth: Float,
    modifier: Modifier, navigate: (String, Map<String, String>) -> Unit, onBack: (() -> Unit)?,
) {
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    val lists = listOf(rememberLazyGridState(), rememberLazyGridState())
    val tabs = listOf(0, 2).map { viewed ->
        viewModel<LibrarySearchViewModel>(key = "later:$mid:$sessionKey:$viewed") {
            LibrarySearchViewModel.create(api, "later", mapOf("viewed" to viewed.toString()), mid, source,
                checksMain = sessionKey != null)
        }
    }
    val page = pager.currentPage
    val vm = tabs[page]
    val states = tabs.map { it.state.collectAsStateWithLifecycle().value }
    val selections = tabs.map { it.selection.collectAsStateWithLifecycle().value }
    val selection = selections[page]
    val selecting = selection.checked.isNotEmpty()
    val count = (states.first().totalResults ?: -1).toString()
    val owner = mid?.toString().orEmpty()
    fun playback(index: Int) = mapOf("mid" to owner, "count" to count, "asc" to states[index].filters["asc"].orEmpty())
    var clear by remember(vm) { mutableStateOf<Int?>(null) }
    LaunchedEffect(vm) { vm.visitLater() }
    tabs.forEachIndexed { index, tab ->
        LibraryEffects("later", tab, states[index], selections[index], feedback, navigate)
        LaunchedEffect(tab, states[index].loading) {
            if (states[index].loading && states[index].items.isEmpty()) lists[index].requestScrollToItem(0)
        }
    }
    BackHandler(selecting) { vm.select(emptySet()) }
    Scaffold(modifier = modifier, topBar = {
        if (selecting) LibrarySelectionBar("later", vm, selection.checked.size) else TopAppBar(
            title = { Text("稍后再看", Modifier.testTag("page-frame-title")) },
            navigationIcon = {
                if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            },
            actions = {
                IconButton(onClick = {
                    navigate("laterSearch", mapOf("type" to "0", "mid" to owner, "mediaId" to owner,
                        "title" to "稍后再看", "count" to count))
                }) { Icon(Icons.Outlined.Search, "搜索") }
                val order = listOf("最近添加", "最早添加")
                LaterMenu(order[if (states[page].filters["asc"] == "true") 1 else 0], order, "排序") {
                    lists[page].requestScrollToItem(0)
                    vm.filters(mapOf("asc" to (it == 1).toString()))
                }
                LaterMenu("清空", listOf("清空失效", "清空看完", "清空全部")) { clear = it }
                Spacer(Modifier.width(8.dp))
            },
        )
    }, floatingActionButton = {
        if (settings != null && mid != null && states[page].totalResults != null && states[page].error == null &&
            (!states[page].loading || states[page].items.isNotEmpty())) {
            LibraryPlayAllButton(vm, settings, enablePlayAll) {
                states[page].watchLaterStart(mid, states.first().totalResults)?.let(vm::open)
            }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            PrimaryTabRow(selectedTabIndex = page) {
                listOf("全部", "未看完").forEachIndexed { index, label ->
                    Tab(selected = index == page, text = {
                        Text(label + states[index].totalResults?.let { "($it)" }.orEmpty())
                    }, onClick = {
                        if (index == page) scope.launch { lists[index].animateScrollToItem(0) }
                        else if (!selection.working) {
                            if (selecting) vm.select(emptySet())
                            scope.launch { pager.animateScrollToPage(index, animationSpec = browseTabAnimation) }
                        }
                    })
                }
            }
            HorizontalPager(pager, userScrollEnabled = !selecting, modifier = Modifier.weight(1f)) { index ->
                val tab = tabs[index]
                val state = states[index]
                PullToRefreshBox(isRefreshing = state.loading && state.items.isNotEmpty(), onRefresh = {
                    if (!selections[index].working) { tab.select(emptySet()); tab.refresh() }
                }) {
                    LibraryGrid("later", playback(index), tab, state, selections[index], lists[index], api,
                        navigate, smallCardWidth, enablePlayAll, Modifier.padding(top = 7.dp))
                }
            }
        }
    }
    LibraryEditDialog("later", selection, vm::dismiss, vm::confirm)
    clear?.let { option ->
        AlertDialog(onDismissRequest = { clear = null }, title = { Text("确认") }, text = {
            Text(when (option) {
                0 -> "确定清空已失效视频吗？"
                1 -> "确定清空已看完视频吗？"
                else -> "确定清空稍后再看列表吗？"
            })
        }, dismissButton = { TextButton(onClick = { clear = null }) { Text("取消") } }, confirmButton = {
            TextButton(onClick = {
                clear = null
                vm.clearLater(if (option == 2) null else option + 1, tabs)
            }) { Text("确认") }
        })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LaterMenu(label: String, items: List<String>, tooltip: String = label, select: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TooltipBox(positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = { PlainTooltip { Text(tooltip) } }, state = rememberTooltipState()) {
            TextButton(onClick = { expanded = true }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text(label, color = MaterialTheme.colorScheme.secondary)
                Icon(Icons.Outlined.UnfoldMore, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.secondary)
            }
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            items.forEachIndexed { index, text ->
                DropdownMenuItem(text = { Text(text) }, onClick = { expanded = false; select(index) })
            }
        }
    }
}
