package com.example.piliplus.feature.browse

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.piliplus.core.designsystem.AlertDialog

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun SystemNoticeList(
    state: BrowseState,
    vm: BrowseViewModel,
    listState: LazyListState,
    navigate: (String, Map<String, String>) -> Unit,
    modifier: Modifier,
) {
    var selected by remember(vm) { mutableStateOf<BrowseItem?>(null) }
    val lastId = state.items.lastOrNull()?.rowId
    if (lastId != null && state.hasMore && !state.loading) {
        // A cached row can leave and re-enter the viewport without leaving composition.
        LaunchedEffect(vm, listState, lastId) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.key == lastId }
                .collect { visible -> if (visible) vm.loadMore() }
        }
    }
    PullToRefreshBox(
        isRefreshing = state.loading && state.items.isNotEmpty(),
        onRefresh = { vm.refresh() },
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            if (state.loading && state.items.isEmpty()) {
                items(12) { BrowseFeedSkeleton(false, Modifier, type = "sys") }
            } else {
                itemsIndexed(state.items, key = { _, row -> requireNotNull(row.rowId) }) { index, row ->
                    if (index > 0) HorizontalDivider(
                        Modifier.padding(start = 72.dp, end = 20.dp, top = 2.5.dp, bottom = 2.5.dp),
                        color = Color(0xff9e9e9e).copy(alpha = .1f),
                    )
                    SystemNoticeItem(row, navigate) { if (!state.busy && !state.loading) selected = row }
                }
                if (state.error != null || state.items.isEmpty() && !state.loadingMore) {
                    item { BrowseFeedError(state.error, onRetry = vm::retry) }
                }
            }
        }
    }
    selected?.takeIf { it in state.items }?.let { row ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("确定删除该通知?") },
            dismissButton = { TextButton(onClick = { selected = null }) {
                Text("取消", color = MaterialTheme.colorScheme.outline)
            } },
            confirmButton = { TextButton(onClick = {
                selected = null
                vm.perform("deleteSystemNotice", row)
            }) { Text("确认") } },
        )
    }
}
