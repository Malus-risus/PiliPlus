package com.example.piliplus.feature.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.designsystem.Dialog as PiliDialog
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private const val BUBBLE_PAGE_SIZE = 20
private const val BUBBLE_WEB_LOCATION = 333.40165
private const val BUBBLE_DEVICE_REQ_JSON = """{"platform":"web","device":"pc","spmid":"333.40165"}"""
private const val BUBBLE_MAX_CARD_WIDTH = 480f

internal data class BubbleTribeInfo(
    val id: String? = null,
    val title: String? = null,
    val subTitle: String? = null,
    val faceUrl: String? = null,
    val jumpUri: String? = null,
    val summary: String? = null,
)

internal data class BubbleBaseInfo(
    val tribeInfo: BubbleTribeInfo? = null,
    val isJoined: Boolean? = null,
)

internal data class BubbleCategory(
    val id: String? = null,
    val name: String? = null,
    val type: Int? = null,
)

internal data class BubbleSortItem(
    val sortType: Int? = null,
    val text: String? = null,
)

internal data class BubbleSortInfo(
    val showSort: Boolean? = null,
    val sortItems: List<BubbleSortItem> = emptyList(),
    val curSortType: Int? = null,
)

internal data class BubbleMeta(
    val author: String? = null,
    val timeText: String? = null,
    val replyCount: String? = null,
    val viewStat: String? = null,
)

internal data class BubbleCard(
    val dynId: String? = null,
    val title: String? = null,
    val meta: BubbleMeta? = null,
)

internal data class BubbleHeader(
    val baseInfo: BubbleBaseInfo? = null,
    val categories: List<BubbleCategory> = emptyList(),
    val sortInfo: BubbleSortInfo? = null,
)

internal data class BubblePageData(
    val count: String? = null,
    val cards: List<BubbleCard> = emptyList(),
    val header: BubbleHeader = BubbleHeader(),
    val nextCursor: Map<String, String> = emptyMap(),
)

internal data class BubbleState(
    val cards: List<BubbleCard> = emptyList(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val hasMore: Boolean = true,
    val page: Int = 1,
    val cursor: Map<String, String> = emptyMap(),
    val tribeName: String? = null,
    val categories: List<BubbleCategory> = emptyList(),
    val sortInfo: BubbleSortInfo? = null,
    val sortType: Int? = null,
)

internal fun bubbleRequestParameters(
    tribeId: Long,
    categoryId: String?,
    sortType: Int?,
    page: Int,
    cursor: Map<String, String> = emptyMap(),
): Map<String, Any?> = buildMap {
    put("tribee_id", tribeId)
    categoryId?.let { put("category_id", it) }
    sortType?.let { put("sort_type", it) }
    put("page_size", BUBBLE_PAGE_SIZE)
    put("page_num", page)
    put("web_location", BUBBLE_WEB_LOCATION)
    put("x-bili-device-req-json", BUBBLE_DEVICE_REQ_JSON)
    // shortcut: baseline endpoint pages by page_num; forward server cursor only when present, upgrade if cursor-only pagination is required.
    cursor["offset"]?.takeIf(String::isNotBlank)?.let { put("offset", it) }
    cursor["cursor"]?.takeIf(String::isNotBlank)?.let { put("cursor", it) }
}

internal fun parseBubbleResponse(data: JsonObject): BubblePageData {
    val content = data.optionalObject("content")
    val baseInfo = data.optionalObject("base_info")?.let { base ->
        BubbleBaseInfo(
            tribeInfo = base.optionalObject("tribee_info")?.let { tribe ->
                BubbleTribeInfo(
                    id = tribe.optionalText("id"),
                    title = tribe.optionalText("title"),
                    subTitle = tribe.optionalText("sub_title"),
                    faceUrl = tribe.optionalText("face_url"),
                    jumpUri = tribe.optionalText("jump_uri"),
                    summary = tribe.optionalText("summary"),
                )
            },
            isJoined = base.flag("is_joined"),
        )
    }
    val categories = data.optionalObject("category")?.let { category ->
        BrowseParsers.objects(category, "category_list").map { item ->
            BubbleCategory(
                id = item.optionalText("id"),
                name = item.optionalText("name"),
                type = item.optionalText("type")?.toIntOrNull(),
            )
        }
    }.orEmpty()
    val sortInfo = data.optionalObject("sort_info")?.let { sort ->
        BubbleSortInfo(
            showSort = sort.flag("show_sort"),
            sortItems = BrowseParsers.objects(sort, "sort_items").map { item ->
                BubbleSortItem(
                    sortType = item.optionalText("sort_type")?.toIntOrNull(),
                    text = item.optionalText("text"),
                )
            },
            curSortType = sort.optionalText("cur_sort_type")?.toIntOrNull(),
        )
    }
    val cards = content?.let { BrowseParsers.objects(it, "dyn_list").map(::parseBubbleCard) }.orEmpty()
    return BubblePageData(
        count = content?.optionalText("count"),
        cards = cards,
        header = BubbleHeader(baseInfo = baseInfo, categories = categories, sortInfo = sortInfo),
        nextCursor = bubbleCursor(data, content),
    )
}

private fun parseBubbleCard(item: JsonObject): BubbleCard = BubbleCard(
    dynId = item.optionalText("dyn_id"),
    title = item.optionalText("title"),
    meta = item.optionalObject("meta")?.let { meta ->
        BubbleMeta(
            author = meta.optionalText("author"),
            timeText = meta.optionalText("time_text"),
            replyCount = meta.optionalText("reply_count"),
            viewStat = meta.optionalText("view_stat"),
        )
    },
)

private fun bubbleCursor(data: JsonObject, content: JsonObject?): Map<String, String> {
    val cursorObject = (content?.get("cursor") as? JsonObject) ?: (data["cursor"] as? JsonObject)
    val offset = content?.optionalText("offset")?.takeIf(String::isNotBlank)
        ?: data.optionalText("offset")?.takeIf(String::isNotBlank)
        ?: cursorObject?.optionalText("next_offset")?.takeIf(String::isNotBlank)
        ?: cursorObject?.optionalText("offset")?.takeIf(String::isNotBlank)
    val cursor = content?.optionalText("cursor")?.takeIf(String::isNotBlank)
        ?: data.optionalText("cursor")?.takeIf(String::isNotBlank)
        ?: cursorObject?.optionalText("next_cursor")?.takeIf(String::isNotBlank)
        ?: cursorObject?.optionalText("next")?.takeIf(String::isNotBlank)
    return buildMap {
        offset?.let { put("offset", it) }
        cursor?.let { put("cursor", it) }
    }
}

private fun JsonObject.optionalText(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.optionalObject(key: String): JsonObject? {
    val value = this[key] ?: return null
    if (value == JsonNull) return null
    return value as? JsonObject ?: throw ApiException(-32700, "小站响应 $key 格式错误", this)
}

internal class BubbleViewModel(
    private val repository: BiliRepository,
    private val tribeId: Long,
    private val categoryId: String? = null,
) : ViewModel() {
    private val mutableState = MutableStateFlow(BubbleState())
    val state = mutableState.asStateFlow()
    private var loadJob: Job? = null
    private var generation = 0
    private var nextPage = 1
    private var nextCursor: Map<String, String> = emptyMap()
    private var sortType: Int? = null

    init {
        reload()
    }

    fun refresh() = loadFirst(clear = false, pull = true)

    fun reload() = loadFirst(clear = true, pull = false)

    fun selectSort(value: Int?) {
        if (sortType == value) return
        sortType = value
        mutableState.update { it.copy(sortType = value) }
        reload()
    }

    fun loadMore() {
        val current = mutableState.value
        if (current.loading || current.refreshing || current.loadingMore || !current.hasMore) return
        val token = generation
        val page = nextPage
        val cursor = nextCursor.toMap()
        mutableState.update { it.copy(loadingMore = true) }
        loadJob = viewModelScope.launch {
            try {
                val data = repository.api.get(
                    BiliEndpoints.bubble,
                    bubbleRequestParameters(tribeId, categoryId, sortType, page, cursor),
                )
                val result = parseBubbleResponse(data)
                if (token != generation) return@launch
                if (result.cards.isEmpty()) {
                    nextCursor = emptyMap()
                    mutableState.update { it.copy(loadingMore = false, hasMore = false, cursor = emptyMap()) }
                } else {
                    nextPage = page + 1
                    nextCursor = result.nextCursor
                    mutableState.update { old ->
                        old.copy(
                            cards = old.cards + result.cards,
                            loadingMore = false,
                            hasMore = true,
                            page = nextPage,
                            cursor = nextCursor.toMap(),
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Flutter ignores append failures and keeps the current list.
                if (token == generation) mutableState.update { it.copy(loadingMore = false) }
            }
        }
    }

    private fun loadFirst(clear: Boolean, pull: Boolean) {
        loadJob?.cancel()
        generation += 1
        val token = generation
        nextPage = 1
        nextCursor = emptyMap()
        mutableState.update {
            it.copy(
                cards = if (clear) emptyList() else it.cards,
                loading = !pull,
                refreshing = pull,
                loadingMore = false,
                error = if (clear) null else it.error,
                hasMore = true,
                page = 1,
                cursor = emptyMap(),
            )
        }
        loadJob = viewModelScope.launch {
            try {
                val data = repository.api.get(
                    BiliEndpoints.bubble,
                    bubbleRequestParameters(tribeId, categoryId, sortType, 1),
                )
                val result = parseBubbleResponse(data)
                if (token != generation) return@launch
                if (result.cards.isEmpty()) {
                    nextPage = 1
                    nextCursor = emptyMap()
                } else {
                    nextPage = 2
                    nextCursor = result.nextCursor
                }
                mutableState.update { old ->
                    val header = result.header
                    old.copy(
                        cards = result.cards,
                        loading = false,
                        refreshing = false,
                        loadingMore = false,
                        error = null,
                        hasMore = result.cards.isNotEmpty(),
                        page = nextPage,
                        cursor = nextCursor.toMap(),
                        tribeName = if (categoryId == null) header.baseInfo?.tribeInfo?.title else old.tribeName,
                        categories = if (categoryId == null && old.categories.isEmpty()) header.categories else old.categories,
                        sortInfo = if (categoryId == null) header.sortInfo else old.sortInfo,
                        sortType = sortType,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (token != generation) return@launch
                mutableState.update {
                    it.copy(
                        loading = false,
                        refreshing = false,
                        loadingMore = false,
                        error = failure.message?.takeIf(String::isNotBlank) ?: "加载失败，请重试",
                    )
                }
            }
        }
    }

    companion object {
        fun factory(repository: BiliRepository, tribeId: Long, categoryId: String?): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    require(modelClass.isAssignableFrom(BubbleViewModel::class.java))
                    return BubbleViewModel(repository, tribeId, categoryId) as T
                }
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BubbleScreen(
    repository: BiliRepository,
    id: Long,
    onBack: () -> Unit,
    navigate: (String, Map<String, String>) -> Unit,
    onNotice: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val rootKey = "bubble:${id}:${System.identityHashCode(repository)}"
    val factory = remember(repository, id) { BubbleViewModel.factory(repository, id, null) }
    val model: BubbleViewModel = viewModel(key = rootKey, factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    val rootGrid = rememberLazyGridState()
    var sortDialog by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    val sortInfo = state.sortInfo
    val selectedSort = sortInfo?.takeIf { it.showSort == true }?.let { info ->
        info.sortItems.firstOrNull { it.sortType == info.curSortType }
    }
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    state.tribeName?.let { title -> Text("${title}小站", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
        floatingActionButton = {
            if (selectedSort != null) {
                ExtendedFloatingActionButton(
                    onClick = { sortDialog = true },
                    icon = { Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "排序", modifier = Modifier.size(20.dp)) },
                    text = { Text(selectedSort.text.orEmpty()) },
                )
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            val categories = state.categories
            if (categories.isEmpty()) {
                BubbleContent(model, rootGrid, navigate, Modifier.weight(1f))
            } else {
                val pager = rememberPagerState(initialPage = 0, pageCount = { categories.size })
                val gridStates = listOf(rootGrid) + categories.drop(1).mapIndexed { index, category ->
                    key(category.id ?: index) { rememberLazyGridState() }
                }
                val scope = rememberCoroutineScope()
                PrimaryScrollableTabRow(selectedTabIndex = pager.currentPage, edgePadding = 0.dp) {
                    categories.forEachIndexed { index, category ->
                        Tab(
                            selected = pager.currentPage == index,
                            onClick = {
                                if (pager.currentPage == index && !pager.isScrollInProgress) {
                                    scope.launch { gridStates[index].animateScrollToItem(0) }
                                } else {
                                    scope.launch { pager.animateScrollToPage(index) }
                                }
                            },
                            text = { Text(category.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
                HorizontalPager(state = pager, modifier = Modifier.weight(1f), key = { it }) { page ->
                    if (page == 0) {
                        BubbleContent(model, gridStates[0], navigate, Modifier.fillMaxSize())
                    } else {
                        BubbleCategoryContent(
                            repository = repository,
                            tribeId = id,
                            categoryId = categories.getOrNull(page)?.id,
                            gridState = gridStates[page],
                            navigate = navigate,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
    if (sortDialog && sortInfo != null) {
        PiliDialog(onDismissRequest = { sortDialog = false }) {
            Surface(
                modifier = Modifier.widthIn(min = 280.dp, max = 560.dp),
                shape = AlertDialogDefaults.shape,
                tonalElevation = AlertDialogDefaults.TonalElevation,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(Modifier.padding(vertical = 12.dp)) {
                    sortInfo.sortItems.forEach { item ->
                        val selected = item.sortType == sortInfo.curSortType
                        val contentColor = if (selected) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        else MaterialTheme.colorScheme.onSurface
                        ListItem(
                            modifier = Modifier.fillMaxWidth().height(48.dp).clickable(enabled = !selected) {
                                sortDialog = false
                                model.selectSort(item.sortType)
                            },
                            headlineContent = { Text(item.text.orEmpty(), fontSize = 14.sp, color = contentColor) },
                            trailingContent = if (selected) ({
                                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(22.dp), tint = contentColor)
                            }) else null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BubbleContent(
    model: BubbleViewModel,
    gridState: LazyGridState,
    navigate: (String, Map<String, String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by model.state.collectAsStateWithLifecycle()
    BubblePageContent(
        state = state,
        gridState = gridState,
        navigate = navigate,
        onRefresh = model::refresh,
        onReload = model::reload,
        onLoadMore = model::loadMore,
        modifier = modifier,
    )
}

@Composable
private fun BubbleCategoryContent(
    repository: BiliRepository,
    tribeId: Long,
    categoryId: String?,
    gridState: LazyGridState,
    navigate: (String, Map<String, String>) -> Unit,
    modifier: Modifier,
) {
    val categoryKey = categoryId ?: "all"
    val factory = remember(repository, tribeId, categoryId) {
        BubbleViewModel.factory(repository, tribeId, categoryId)
    }
    val model: BubbleViewModel = viewModel(
        key = "bubble:${tribeId}:${categoryKey}:${System.identityHashCode(repository)}",
        factory = factory,
    )
    BubbleContent(model, gridState, navigate, modifier)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BubblePageContent(
    state: BubbleState,
    gridState: LazyGridState,
    navigate: (String, Map<String, String>) -> Unit,
    onRefresh: () -> Unit,
    onReload: () -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val columns = ceil(maxWidth.value / BUBBLE_MAX_CARD_WIDTH).toInt().coerceAtLeast(1)
            when {
                state.loading && state.cards.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                state.error != null || state.cards.isEmpty() -> LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    modifier = Modifier.fillMaxSize().navigationBarsPadding(),
                    contentPadding = PaddingValues(bottom = 100.dp),
                ) {
                    item(key = "state", span = { GridItemSpan(maxLineSpan) }) {
                        BrowseFeedError(message = state.error, onRetry = onReload)
                    }
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    modifier = Modifier.fillMaxSize().navigationBarsPadding(),
                    contentPadding = PaddingValues(bottom = 100.dp),
                ) {
                    itemsIndexed(
                        items = state.cards,
                        key = { index, card -> (card.dynId ?: "") + ":" + index },
                    ) { index, card ->
                        BubbleCardRow(
                            card = card,
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            onClick = {
                                card.dynId?.takeIf(String::isNotBlank)?.let { dynId ->
                                    navigate("articlePage", mapOf("id" to dynId, "type" to "opus"))
                                }
                            },
                        )
                        if (index == state.cards.lastIndex && state.hasMore) {
                            LaunchedEffect(state.cards.size, state.hasMore) { onLoadMore() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BubbleCardRow(
    card: BubbleCard,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val timeText = card.meta?.timeText
    val clickable = if (!card.dynId.isNullOrBlank()) Modifier.clickable(onClick = onClick) else Modifier
    ListItem(
        modifier = modifier.then(clickable),
        headlineContent = { Text(card.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = if (timeText != null) ({ Text(timeText, fontSize = 13.sp) }) else null,
    )
}