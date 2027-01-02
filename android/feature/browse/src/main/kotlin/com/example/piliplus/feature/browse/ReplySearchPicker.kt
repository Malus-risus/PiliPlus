package com.example.piliplus.feature.browse

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.example.piliplus.core.data.ReplyGrpc
import com.example.piliplus.core.data.ReplySearchItem
import com.example.piliplus.core.data.ReplySearchPage
import com.example.piliplus.core.data.ReplySearchType
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.network.BiliApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class ReplySearchTabState(
    val items: List<ReplySearchItem> = emptyList(),
    val nextPage: Int = 1,
    val hasNext: Boolean = true,
    val loading: Boolean = true,
    val error: String? = null,
)

internal fun appendReplySearchPage(previous: ReplySearchTabState, page: ReplySearchPage, replace: Boolean) =
    previous.copy(
        items = if (replace) page.items else previous.items + page.items,
        nextPage = if (replace) 2 else previous.nextPage + 1,
        hasNext = page.hasNext && page.items.isNotEmpty(),
        loading = false,
        error = null,
    )

internal fun replySearchGridColumns(width: Dp, maxCellWidth: Dp = 480.dp) =
    (width.value / maxCellWidth.value).let { kotlin.math.ceil(it).toInt().coerceAtLeast(1) }

internal class ReplySearchPickerViewModel(
    private val search: suspend (Int, ReplySearchType, Long, Int, String) -> ReplySearchPage,
    private val oid: Long,
    private val type: Int,
) : ViewModel() {
    private val mutable = MutableStateFlow(ReplySearchType.entries.associateWith { ReplySearchTabState() })
    val state = mutable.asStateFlow()
    private val requests = mutableMapOf<ReplySearchType, Job>()
    private var keyword = ""

    fun submit(value: String = keyword) {
        keyword = value
        ReplySearchType.entries.forEach { load(it, replace = true) }
    }

    fun loadMore(itemType: ReplySearchType, lastVisible: Int) {
        val current = state.value.getValue(itemType)
        if (!current.loading && current.hasNext && current.error == null && current.items.isNotEmpty() && lastVisible == current.items.lastIndex) {
            load(itemType, replace = false)
        }
    }

    fun retry(itemType: ReplySearchType) {
        val current = state.value.getValue(itemType)
        load(itemType, replace = current.items.isEmpty())
    }

    fun refresh(itemType: ReplySearchType) = load(itemType, replace = true, retainItems = true)

    private fun load(itemType: ReplySearchType, replace: Boolean, retainItems: Boolean = false) {
        requests[itemType]?.cancel()
        val page = if (replace) 1 else state.value.getValue(itemType).nextPage
        mutable.update { states ->
            states + (itemType to if (replace && !retainItems) ReplySearchTabState() else states.getValue(itemType).copy(loading = true, error = null))
        }
        requests[itemType] = viewModelScope.launch {
            try {
                val result = search(page, itemType, oid, type, keyword)
                mutable.update { states -> states + (itemType to appendReplySearchPage(states.getValue(itemType), result, replace)) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutable.update { states -> states + (itemType to states.getValue(itemType).copy(loading = false, error = failure.message ?: "加载失败")) }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun ReplySearchPicker(
    api: BiliApiClient, owner: ViewModelStoreOwner, settings: SettingsRepository, oid: Long, type: Int,
    onDismiss: () -> Unit, onChoose: (title: String, url: String) -> Unit,
) {
    val model: ReplySearchPickerViewModel = viewModel(viewModelStoreOwner = owner, key = "reply-search-$type-$oid") {
        ReplySearchPickerViewModel(ReplyGrpc(api, settings::deviceBuvid)::search, oid, type)
    }
    val states by model.state.collectAsStateWithLifecycle()
    val preferences by settings.preferences.collectAsStateWithLifecycle()
    val maxTileWidth = (preferences.double("smallCardWidth", 240.0).takeIf { it.isFinite() && it > 0 }?.times(2) ?: 480.0).dp
    var query by remember { mutableStateOf("") }
    var coverItem by remember { mutableStateOf<BrowseItem?>(null) }
    val types = ReplySearchType.entries
    val pager = rememberPagerState { types.size }
    val gridStates = types.map { rememberLazyGridState() }
    fun submit() {
        gridStates.forEach { it.requestScrollToItem(0) }
        model.submit(query)
    }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(model) {
            model.submit("")
            focus.requestFocus()
            keyboard?.show()
        }
        Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                TextField(
                    value = query, onValueChange = { query = it }, modifier = Modifier.weight(1f).focusRequester(focus),
                    placeholder = { Text("搜索") }, singleLine = true,
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                    ),
                    trailingIcon = {
                        IconButton(onClick = {
                            if (query.isEmpty()) onDismiss() else {
                                query = ""
                                focus.requestFocus()
                                keyboard?.show()
                            }
                        }) { Icon(Icons.Default.Close, "清空", Modifier.size(22.dp)) }
                    },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        imeAction = androidx.compose.ui.text.input.ImeAction.Search,
                    ),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = {
                        submit()
                    }),
                )
                IconButton(onClick = ::submit) {
                    Icon(Icons.Default.Search, "搜索", Modifier.size(22.dp))
                }
            }
            val selectedTab = pager.currentPage
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                listOf("视频", "专栏").forEachIndexed { index, label ->
                    Tab(selected = selectedTab == index, onClick = {
                        if (pager.currentPage == index && !pager.isScrollInProgress) scope.launch { gridStates[index].animateScrollToItem(0) }
                        else scope.launch { pager.animateScrollToPage(index, animationSpec = browseTabAnimation) }
                    }, text = { Text(label) })
                }
            }
            HorizontalPager(pager, Modifier.weight(1f), overscrollEffect = null) { page ->
                val searchType = types[page]
                val tabState = states.getValue(searchType)
                val gridState = gridStates[page]
                LaunchedEffect(gridState, searchType, pager, tabState.items.size, tabState.loading, tabState.error) {
                    if (tabState.loading || tabState.error != null || tabState.items.isEmpty() || !tabState.hasNext) return@LaunchedEffect
                    snapshotFlow {
                        if (pager.isScrollInProgress || pager.settledPage != page) null
                        else gridState.layoutInfo.takeIf { it.totalItemsCount == tabState.items.size }?.visibleItemsInfo?.lastOrNull()?.index
                    }.collect { index ->
                        if (index != null) model.loadMore(searchType, index)
                    }
                }
                PullToRefreshBox(
                    isRefreshing = tabState.loading && tabState.items.isNotEmpty(),
                    onRefresh = { model.refresh(searchType) }, modifier = Modifier.fillMaxSize(),
                ) {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        when {
                            tabState.items.isEmpty() && tabState.loading -> LazyVerticalGrid(
                                columns = GridCells.Fixed(replySearchGridColumns(maxWidth - 16.dp, maxTileWidth)),
                                state = gridState,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) { items(10) { BrowseFeedSkeleton(horizontal = true, modifier = Modifier.fillMaxWidth().height(110.dp)) } }
                            tabState.items.isEmpty() -> LazyVerticalGrid(
                                columns = GridCells.Fixed(replySearchGridColumns(maxWidth - 16.dp, maxTileWidth)), state = gridState,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp),
                            ) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    SearchPickerError(tabState.error ?: "没有数据", onClick = { model.retry(searchType) })
                                }
                            }
                            else -> LazyVerticalGrid(
                                columns = GridCells.Fixed(replySearchGridColumns(maxWidth - 16.dp, maxTileWidth)), state = gridState,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                itemsIndexed(tabState.items, key = { index, item -> "${searchType.name}:$index:${item.url}" }) { _, item ->
                                    ReplySearchCard(item, onClick = { onChoose(item.title, item.url) }, onLongClick = {
                                        coverItem = BrowseItem(item.url, item.title, cover = item.cover, kind = BrowseKind.Video)
                                    })
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
    coverItem?.let { item ->
        BrowseCoverDialog(item, firstFrame = false, api = api, addLater = {}, onDismiss = { coverItem = null })
    }
}

@Composable
private fun SearchPickerError(message: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message)
            TextButton(onClick = onClick) { Text("点击重试") }
        }
    }
}

@Composable
private fun ReplySearchCard(item: ReplySearchItem, onClick: () -> Unit, onLongClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(110.dp).combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.width(160.dp).height(100.dp)) {
            AsyncImage(item.cover, null, Modifier.fillMaxSize().clip(RoundedCornerShape(5.dp)), contentScale = ContentScale.Crop)
            item.category?.let {
                FeedBadge(it, Modifier.align(Alignment.TopEnd).padding(6.dp))
            }
            item.duration?.let {
                FeedBadge(browseDuration(it), Modifier.align(Alignment.BottomEnd).padding(6.dp), gray = true)
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 10.dp)) {
            Text(item.title, Modifier.weight(1f), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            item.uploader?.let { Text("UP: $it", color = MaterialTheme.colorScheme.outline, fontSize = 12.sp) }
        }
    }
}
