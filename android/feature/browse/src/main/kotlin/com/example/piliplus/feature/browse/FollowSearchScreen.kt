package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OfflineBolt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.network.BiliRepository

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowSearchScreen(
    repository: BiliRepository, args: Map<String, String>, currentMid: Long?,
    onBack: () -> Unit, onMember: (String) -> Unit,
) {
    val vm: BrowseViewModel = viewModel(key = "followSearch:$currentMid:$args") {
        BrowseViewModel(BiliBrowseDataSource(repository), "following", args - "keyword", currentMid, loadImmediately = false)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { focus.requestFocus() }
    val submit = {
        if (query.isNotBlank()) {
            keyboard?.hide()
            list.requestScrollToItem(0)
            vm.filters(mapOf("keyword" to query))
        }
    }
    Scaffold(topBar = {
        TopAppBar(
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
                Spacer(Modifier.width(10.dp))
            },
        )
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(), state = list) {
            if (state.items.isEmpty()) item {
                if (state.loading || state.filters["keyword"] == null) BrowseFeedError()
                else BrowseFeedError(state.error, onRetry = submit)
            }
            items(state.items) { member ->
                Row(Modifier.fillMaxWidth().clickable { onMember(member.id) }.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(45.dp)) {
                        BrowseAvatarImage(member.cover, Modifier.fillMaxSize())
                        val type = member.raw.obj("official_verify").number("type", -1)
                        if (type == 0L || type == 1L) {
                            Icon(Icons.Filled.OfflineBolt, if (type == 0L) "认证个人" else "认证机构",
                                Modifier.align(Alignment.BottomEnd).size(14.dp).background(MaterialTheme.colorScheme.surface, CircleShape),
                                tint = if (type == 0L) Color(0xffffcc00) else Color(0xff40c4ff))
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(member.title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (member.raw.str("sign").isNotEmpty()) Text(member.subtitle, fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (state.items.isNotEmpty() && state.error != null) item { BrowseFeedError(state.error, onRetry = vm::retry) }
        }
    }
    LaunchedEffect(vm, state.items.size, state.hasMore, state.error) {
        val count = state.items.size
        if (count > 0 && state.hasMore && state.error == null) {
            snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index == count - 1 }
                .collect { if (it) vm.loadMore() }
        }
    }
}
