package com.example.piliplus.feature.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.BiliRepository
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlacklistScreen(
    repository: BiliRepository, currentMid: Long?, roleKey: String, isCurrent: () -> Boolean,
    settings: SettingsRepository, history: LocalHistoryRepository, operations: CoroutineScope,
    feedback: RootFeedbackState, navigate: (String, Map<String, String>) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val preferences by settings.preferences.collectAsStateWithLifecycle()
    val owner = settings.blacklistGeneration.collectAsStateWithLifecycle().value
    val vm = viewModel<BlacklistViewModel>(key = "blacklist:$roleKey:$owner") {
        val source = BiliBrowseDataSource(repository, blacklistSettings = settings,
            isCurrentMain = { isCurrent() && settings.blacklistGeneration.value == owner })
        BlacklistViewModel(source, currentMid, settings,
            SearchHistoryRepository(context, history, settings), operations, owner, isCurrent, feedback::showNotice)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(vm, state.notice) {
        state.notice?.let {
            feedback.showNotice(it)
            vm.clearNotice()
        }
    }
    key(vm) {
        val pager = rememberPagerState { 2 }
        val scope = rememberCoroutineScope()
        Column(Modifier.fillMaxSize()) {
            PrimaryTabRow(selectedTabIndex = pager.currentPage) {
                listOf("本地", "在线").forEachIndexed { index, label ->
                    Tab(selected = pager.currentPage == index, text = { Text(label) }, onClick = {
                        scope.launch { pager.animateScrollToPage(index, animationSpec = browseTabAnimation) }
                    })
                }
            }
            HorizontalPager(pager, modifier = Modifier.weight(1f)) { page ->
                if (page == 0) LocalBlacklistTab(preferences.blackMids, navigate, vm::add, vm::remove, vm)
                else OnlineBlacklist(vm, state, navigate)
            }
        }
    }
}

private val blacklistDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OnlineBlacklist(
    vm: BlacklistViewModel, state: BrowseState, navigate: (String, Map<String, String>) -> Unit,
) {
    var pending by rememberSaveable { mutableStateOf<Long?>(null) }
    val colors = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    LoadMoreAtLastRow(state, vm, listState)
    PullToRefreshBox(isRefreshing = state.loading && state.items.isNotEmpty(), onRefresh = { vm.refresh() }) {
        when {
            state.items.isEmpty() && state.loading -> LazyColumn(Modifier.fillMaxSize()) {
                items(12) { BrowseFeedSkeleton(false, Modifier.fillMaxWidth().height(72.dp), type = "blacklist") }
            }
            else -> LazyColumn(Modifier.fillMaxSize(), state = listState) {
                if (state.items.isEmpty()) item { BrowseFeedError(state.error, onRetry = { vm.refresh() }) }
                items(state.items, key = { row -> checkNotNull(row.rowId) }) { row ->
                    Row(Modifier.fillMaxWidth().clickable { navigate("member", row.arguments) }
                        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        BrowseAvatarImage(row.cover, Modifier.size(45.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                            Text(row.title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val added = remember(row) {
                                val seconds = row.raw.number("mtime")
                                if (seconds == 0L || seconds !in -8_640_000_000_000L..8_640_000_000_000L) ""
                                else blacklistDate.format(Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()))
                            }
                            Text("添加时间: $added", color = colors.outline, maxLines = 1,
                                style = MaterialTheme.typography.bodySmall, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { pending = row.rowId }, enabled = !state.busy && !state.loading) {
                            Text("移除")
                        }
                    }
                }
            }
        }
    }
    val row = pending?.let { id -> state.items.find { it.rowId == id } } ?: return
    AlertDialog(onDismissRequest = { pending = null }, title = { Text("确定将 " + row.title + " 移出黑名单？") },
        dismissButton = { TextButton({ pending = null }) { Text("取消", color = colors.outline) } },
        confirmButton = { TextButton({ pending = null; vm.perform("unblock", row) }) { Text("确认") } })
}
