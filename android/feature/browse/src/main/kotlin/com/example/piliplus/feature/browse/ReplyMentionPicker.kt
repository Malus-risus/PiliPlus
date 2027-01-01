package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

internal data class ReplyMention(val name: String, val mid: Long, val face: String = "", val fans: Long? = null)
internal data class ReplyMentionGroup(val name: String, val users: List<ReplyMention>)
internal data class ReplyMentionState(
    val keyword: String = "",
    val showClear: Boolean = false,
    val refreshCount: Int = 0,
    val groups: List<ReplyMentionGroup> = emptyList(),
    val selected: List<ReplyMention> = emptyList(),
    val checkedRows: Set<Pair<Int, Int>> = emptySet(),
    val loading: Boolean = true,
    val error: String? = null,
)

internal fun parseReplyMentionGroups(data: JsonObject): List<ReplyMentionGroup> =
    data.list("groups").map { group ->
        val users = group.list("items").mapNotNull { item ->
            val mid = item.str("uid").toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            item.str("name").takeIf(String::isNotBlank)?.let {
                ReplyMention(it, mid, secureImage(item.str("face")), item.str("fans").toLongOrNull())
            }
        }
        ReplyMentionGroup(group.str("group_name"), users)
    }

internal fun ReplyMentionState.pinnedCandidate(top: ReplyMention?): ReplyMention? =
    top.takeIf { keyword.isEmpty() && !loading && error == null && groups.isNotEmpty() }

internal fun ReplyMentionState.checkRow(groupIndex: Int, userIndex: Int, checked: Boolean): ReplyMentionState {
    val row = groupIndex to userIndex
    val user = groups.getOrNull(groupIndex)?.users?.getOrNull(userIndex) ?: return this
    return copy(
        checkedRows = if (checked) checkedRows + row else checkedRows - row,
        selected = when {
            !checked -> selected.filterNot { it.mid == user.mid }
            selected.none { it.mid == user.mid } -> selected + user
            else -> selected
        },
    )
}

internal class ReplyMentionPickerViewModel(
    private val loadGroups: suspend (String) -> List<ReplyMentionGroup>,
) : ViewModel() {
    constructor(api: BiliApiClient) : this({ keyword ->
        parseReplyMentionGroups(api.get(BiliEndpoints.dynMention,
            mapOf("keyword" to keyword.takeIf(String::isNotEmpty), "web_location" to 333.1365)))
    })

    private val mutable = MutableStateFlow(ReplyMentionState())
    val state = mutable.asStateFlow()
    private var pendingSearch: Job? = null
    private var request: Job? = null

    fun open() {
        cancelPendingSearch()
        request?.cancel()
        mutable.value = ReplyMentionState()
        refresh(showLoading = true)
    }

    fun edit(keyword: String) {
        mutable.update { it.copy(keyword = keyword) }
        pendingSearch?.cancel()
        pendingSearch = viewModelScope.launch {
            delay(300)
            mutable.update { it.copy(showClear = keyword.isNotEmpty()) }
            refresh()
        }
    }

    fun clear() {
        cancelPendingSearch()
        mutable.update { it.copy(keyword = "", showClear = false) }
        refresh()
    }

    fun cancelPendingSearch() {
        pendingSearch?.cancel()
    }

    fun refresh(showLoading: Boolean = false) {
        request?.cancel()
        mutable.update { it.copy(selected = emptyList(), checkedRows = emptySet(), loading = showLoading || it.loading) }
        val keyword = mutable.value.keyword
        request = viewModelScope.launch {
            try {
                val groups = loadGroups(keyword)
                mutable.update { it.copy(groups = groups, checkedRows = emptySet(), loading = false, error = null) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutable.update { it.copy(loading = false, error = failure.message ?: "加载失败") }
            }
            mutable.update { it.copy(refreshCount = it.refreshCount + 1) }
        }
    }

    fun check(groupIndex: Int, userIndex: Int, checked: Boolean) =
        mutable.update { it.checkRow(groupIndex, userIndex, checked) }

    fun confirm(): List<ReplyMention> = mutable.value.selected

    companion object {
        fun factory(api: BiliApiClient) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ReplyMentionPickerViewModel(api) as T
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ReplyMentionPicker(
    api: BiliApiClient, owner: ViewModelStoreOwner, top: ReplyMention?, listState: LazyListState,
    onDismiss: () -> Unit, onChoose: (List<ReplyMention>) -> Unit,
) {
    val factory = remember(api) { ReplyMentionPickerViewModel.factory(api) }
    val model: ReplyMentionPickerViewModel = viewModel(viewModelStoreOwner = owner, factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    val choose: (List<ReplyMention>) -> Unit = { users ->
        onChoose(users)
    }
    LaunchedEffect(model) { model.open() }
    DisposableEffect(model) { onDispose { model.cancelPendingSearch() } }
    LaunchedEffect(state.refreshCount) { if (state.refreshCount > 1) listState.scrollToItem(0) }

    ModalBottomSheet(onDismissRequest = onDismiss, dragHandle = null,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val focus = LocalFocusManager.current
        val window = LocalWindowInfo.current
        val keyboard = LocalSoftwareKeyboardController.current
        // Android 8 can ignore a hide request from the editor after the sheet takes focus.
        LaunchedEffect(Unit) {
            snapshotFlow { window.isWindowFocused }.first { it }
            keyboard?.hide()
        }
        val expanded = listState.canScrollBackward
        LaunchedEffect(listState.isScrollInProgress) { if (listState.isScrollInProgress) focus.clearFocus() }
        Column(Modifier.fillMaxWidth().fillMaxHeight(if (expanded) 1f else .65f)) {
            Box(Modifier.fillMaxWidth().height(35.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(32.dp, 3.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(3.dp)))
            }
            TextField(
                value = state.keyword,
                onValueChange = model::edit,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 5.dp),
                placeholder = { Text("输入你想@的人", fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
                trailingIcon = if (state.showClear) ({
                    IconButton(onClick = model::clear) { Icon(Icons.Default.Close, contentDescription = "清除搜索") }
                }) else null,
                shape = RoundedCornerShape(25.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.inverseOnSurface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.inverseOnSurface,
                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
                singleLine = true,
            )
            Box(Modifier.weight(1f)) {
                when {
                    state.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    state.error != null -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(state.error ?: "加载失败")
                        FilledTonalButton(onClick = { model.refresh(showLoading = true) }) { Text("点击重试") }
                    }
                    state.groups.isEmpty() -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("没有数据")
                        FilledTonalButton(onClick = { model.refresh(showLoading = true) }) { Text("点击重试") }
                    }
                    else -> LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 100.dp)) {
                        state.pinnedCandidate(top)?.let { candidate ->
                            item { ReplyMentionRow(candidate, showCheckbox = false) { choose(listOf(candidate)) } }
                        }
                        state.groups.forEachIndexed { groupIndex, group ->
                            if (group.users.isEmpty()) return@forEachIndexed
                            stickyHeader {
                                Text(group.name, Modifier.fillMaxWidth().background(BottomSheetDefaults.ContainerColor)
                                    .padding(horizontal = 16.dp, vertical = 10.dp))
                            }
                            itemsIndexed(group.users, key = { userIndex, user -> "${groupIndex}:${userIndex}:${user.mid}" }) { userIndex, user ->
                                ReplyMentionRow(user, (groupIndex to userIndex) in state.checkedRows,
                                    onClick = { choose(listOf(user)) }, onToggle = { model.check(groupIndex, userIndex, it) })
                            }
                        }
                    }
                }
                if (state.selected.isNotEmpty()) FloatingActionButton(
                    onClick = { model.confirm().takeIf { it.isNotEmpty() }?.let(choose) },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                ) { Icon(Icons.Default.Check, contentDescription = "完成选择") }
            }
        }
    }
}

@Composable
private fun ReplyMentionRow(user: ReplyMention, selected: Boolean = false, showCheckbox: Boolean = true, onToggle: (Boolean) -> Unit = {}, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(user.face, contentDescription = null, Modifier.size(42.dp).clip(CircleShape), contentScale = ContentScale.Crop)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(user.name, fontSize = 14.sp)
            user.fans?.let { Text("${shortCount(it)}粉丝", color = MaterialTheme.colorScheme.outline, fontSize = 12.sp) }
        }
        if (showCheckbox) Checkbox(checked = selected, onCheckedChange = onToggle)
    }
}
