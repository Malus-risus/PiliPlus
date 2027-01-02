package com.example.piliplus.feature.browse

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DynamicTabBar(tabs: DynamicDetailTabs, comments: Int?, selected: Int, select: (Int) -> Unit) {
    val reposts = tabs.reposts.state.collectAsStateWithLifecycle().value.data.total
    val likes = tabs.likes.state.collectAsStateWithLifecycle().value.data.total
    val counts = listOf(reposts, comments?.toLong() ?: tabs.comments, likes)
    PrimaryScrollableTabRow(selectedTabIndex = selected, modifier = Modifier.height(40.dp),
        edgePadding = 0.dp, minTabWidth = 0.dp,
        divider = { HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .1f)) }) {
        listOf("转发", "评论", "赞").forEachIndexed { index, label ->
            val count = counts[index]
            Tab(selected = index == selected, onClick = { select(index) }, modifier = Modifier.height(40.dp)) {
                Text(if (count < 0) label else "$label ${shortCount(count)}",
                    modifier = Modifier.padding(horizontal = 12.dp), maxLines = 1)
            }
        }
    }
}

@Composable
internal fun DynamicList(
    controller: DynamicListController,
    state: DynamicListState,
    scroll: LazyListState,
    navigate: (String, Map<String, String>) -> Unit,
) {
    val data = state.data
    val rows = data.rows
    LazyColumn(Modifier.fillMaxSize(), state = scroll) {
        if (rows.isEmpty()) item {
            if (state.error != null || !data.hasMore) {
                BrowseFeedError(state.error) { controller.load(refresh = true) }
            } else {
                LaunchedEffect(controller, state.refreshVersion, state.nextPage) { controller.load() }
                Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        } else items(rows.size) { index ->
            if (index == rows.lastIndex && data.hasMore) {
                LaunchedEffect(controller, state.refreshVersion, state.nextPage) { controller.load() }
            }
            DynamicListItem(rows[index], navigate) { vote ->
                navigate("vote", mapOf("id" to vote.toString()))
            }
        }
    }
}
