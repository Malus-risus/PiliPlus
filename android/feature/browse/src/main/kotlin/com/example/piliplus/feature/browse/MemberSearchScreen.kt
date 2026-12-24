package com.example.piliplus.feature.browse

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.ceil

internal const val MEMBER_SEARCH_VIDEO_PAGE_SIZE = 30
internal const val MEMBER_SEARCH_DYNAMIC_PAGE_SIZE = 20
private const val MEMBER_SEARCH_VIDEO_MAX_WIDTH = 480f
private const val MEMBER_SEARCH_HISTORY_LIMIT = 20

internal data class MemberSearchPage(
    val items: List<BrowseItem> = emptyList(),
    val total: Int? = null,
    val hasMore: Boolean = false,
    val nextOffset: String = "",
)

internal data class MemberSearchTabState(
    val items: List<BrowseItem> = emptyList(),
    val total: Int? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val page: Int = 1,
    val offset: String = "",
    val error: String? = null,
)

internal data class MemberSearchUiState(
    val query: String = "",
    val hasData: Boolean = false,
    val selectedTab: Int = 0,
    val videos: MemberSearchTabState = MemberSearchTabState(),
    val dynamics: MemberSearchTabState = MemberSearchTabState(),
    val history: List<String> = emptyList(),
)

internal fun memberSearchKeyword(raw: String): String {
    val keyword = raw.trim()
    require(keyword.isNotEmpty()) { "搜索关键词不能为空" }
    return keyword
}

internal fun memberSearchTabLabel(title: String, total: Int?): String = "$title ${total ?: ""}"

internal fun memberSearchDuration(text: String): Long {
    val value = text.trim()
    if (value.isEmpty()) return 0L
    val parts = value.split(':')
    if (parts.size !in 2..3) return value.toLongOrNull() ?: 0L
    var seconds = 0L
    for (part in parts) seconds = seconds * 60 + (part.toLongOrNull() ?: return 0L)
    return seconds
}

internal fun memberSearchTotal(data: JsonObject): Int? {
    val raw = firstText(
        data.str("total"),
        data.str("count"),
        data.str("numResults"),
        data.obj("page").str("count"),
        data.obj("page").str("total"),
    )
    return raw.toLongOrNull()?.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
}

internal fun memberSearchDynamicParams(
    mid: Long,
    page: Int,
    keyword: String,
    offset: String = "",
): Map<String, Any?> = mapOf(
    "host_mid" to mid,
    "page" to page,
    "offset" to offset,
    "keyword" to memberSearchKeyword(keyword),
    "features" to BiliRepository.DYNAMIC_FEATURES,
    "web_location" to 333.1387,
)

internal fun mergeMemberSearchHistory(history: List<String>, keyword: String): List<String> {
    val word = keyword.trim()
    if (word.isEmpty()) return history.take(MEMBER_SEARCH_HISTORY_LIMIT)
    return (listOf(word) + history).distinct().take(MEMBER_SEARCH_HISTORY_LIMIT)
}

internal interface MemberSearchHistoryStore {
    fun read(): List<String>
    fun write(words: List<String>)
}

internal class SharedMemberSearchHistoryStore(context: Context, mid: Long) : MemberSearchHistoryStore {
    private val preferences = context.applicationContext.getSharedPreferences("member-search-history", Context.MODE_PRIVATE)
    private val key = "mid-$mid"

    override fun read(): List<String> = runCatching {
        val array = Json.parseToJsonElement(preferences.getString(key, "[]").orEmpty()) as JsonArray
        array.mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content }
    }.getOrDefault(emptyList())
        .map(String::trim).filter(String::isNotEmpty).distinct().take(MEMBER_SEARCH_HISTORY_LIMIT)

    override fun write(words: List<String>) {
        val array = JsonArray(words.map { JsonPrimitive(it) })
        preferences.edit().putString(key, array.toString()).apply()
    }
}

internal fun parseMemberSearchVideos(data: JsonObject, page: Int): MemberSearchPage {
    val list = data.obj("list").takeIf { it.isNotEmpty() } ?: data
    val raw = BrowseParsers.objects(list, "vlist").ifEmpty { BrowseParsers.objects(data, "archives") }
    val items = raw.map(::memberSearchVideo)
    val total = memberSearchTotal(data)
    val hasMore = items.isNotEmpty() && (total?.let { page * MEMBER_SEARCH_VIDEO_PAGE_SIZE < it }
        ?: (items.size >= MEMBER_SEARCH_VIDEO_PAGE_SIZE))
    return MemberSearchPage(items, total, hasMore)
}

internal fun parseMemberSearchDynamics(
    data: JsonObject,
    page: Int,
    previousOffset: String = "",
): MemberSearchPage {
    val items = BrowseParsers.objects(data, "items").map(BrowseParsers::dynamic)
    val nextOffset = data.str("offset")
    val total = data.str("total").toLongOrNull()?.takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
    val more = data.flag("has_more") ?: data.flag("hasMore")
    val hasMore = items.isNotEmpty() && when {
        more == false -> false
        more == true -> nextOffset.isNotBlank() && nextOffset != previousOffset
        total != null -> page * MEMBER_SEARCH_DYNAMIC_PAGE_SIZE < total
        nextOffset.isNotBlank() -> nextOffset != previousOffset
        else -> false
    }
    return MemberSearchPage(items, total, hasMore, nextOffset)
}

internal suspend fun loadMemberSearchVideos(
    repository: BiliRepository,
    mid: Long,
    page: Int,
    keyword: String,
): MemberSearchPage {
    val word = memberSearchKeyword(keyword)
    require(mid > 0) { "用户标识无效" }
    require(page > 0) { "页码无效" }
    return parseMemberSearchVideos(repository.memberVideos(mid, page, word, "pubdate"), page)
}

internal suspend fun loadMemberSearchDynamics(
    repository: BiliRepository,
    mid: Long,
    page: Int,
    keyword: String,
    offset: String = "",
): MemberSearchPage {
    val word = memberSearchKeyword(keyword)
    require(mid > 0) { "用户标识无效" }
    require(page > 0) { "页码无效" }
    val data = repository.api.get(BiliEndpoints.dynSearch, memberSearchDynamicParams(mid, page, word, offset))
    return parseMemberSearchDynamics(data, page, offset)
}

private fun memberSearchVideo(entry: JsonObject): BrowseItem {
    val parsed = BrowseParsers.video(entry)
    val item = entry.obj("archive").takeIf { it.isNotEmpty() } ?: entry
    val duration = memberSearchDuration(item.str("length")).takeIf { it > 0 }
        ?: item.number("duration").takeIf { it > 0 }
        ?: parsed.metadata.durationSeconds
    val position = item.str("playback_position").toDoubleOrNull()
    val lesson = entry.flag("is_pugv") == true || item.flag("is_pugv") == true ||
        item.number("is_lesson_video") == 1L
    val badge = when {
        lesson -> "课堂"
        entry.flag("is_charging_arc") == true || item.flag("is_charging_arc") == true -> "充电专属"
        entry.number("is_union_video") == 1L || item.number("is_union_video") == 1L -> "合作"
        else -> parsed.metadata.badge
    }
    val author = item.obj("author").ifEmpty { item.obj("owner").ifEmpty { item.obj("upper") } }
    val ownerName = firstText(author.str("name"), parsed.metadata.ownerName)
    val cid = firstText(item.str("cid"), item.str("first_cid"), parsed.arguments["cid"].orEmpty())
    val baseArgs = if (lesson) {
        parsed.arguments + mapOf("videoType" to "pugv") +
            firstText(entry.str("season_id"), item.str("season_id"))
                .takeIf(String::isNotBlank)?.let { mapOf("seasonId" to it) }.orEmpty()
    } else parsed.arguments + if (parsed.arguments["bvid"].isNullOrBlank()) {
        val aid = firstText(item.str("aid"), parsed.arguments["aid"].orEmpty()).toLongOrNull()
        if (aid != null && aid > 0) mapOf("bvid" to browseAvToBv(aid)) else emptyMap()
    } else emptyMap()
    val args = if (cid.isNotBlank()) baseArgs + mapOf("cid" to cid) else baseArgs
    val redirect = if (lesson) null else browseUrlDestination(
        firstText(item.str("jump_url"), item.str("redirect_url"), entry.str("redirect_url")),
    )?.takeIf { it.first == "video" }
    val views = firstText(
        item.str("play"), item.obj("stat").str("view"), entry.obj("stat").str("view"),
        parsed.metadata.views?.toString().orEmpty(),
    ).toLongOrNull()
    val danmaku = firstText(
        item.str("video_review"), item.obj("stat").str("danmaku"), entry.obj("stat").str("danmaku"),
        parsed.metadata.danmaku?.toString().orEmpty(),
    ).toLongOrNull()
    val pubdate = firstText(
        item.str("created"), item.str("pubdate"), entry.str("pubdate"),
        parsed.metadata.pubdate?.toString().orEmpty(),
    ).toLongOrNull()
    val ownerMid = firstText(
        item.str("mid"), item.obj("author").str("mid"), entry.obj("author").str("mid"),
        parsed.metadata.ownerMid?.toString().orEmpty(),
    ).toLongOrNull()
    return parsed.copy(
        raw = item,
        destination = redirect?.first ?: parsed.destination ?: if (args["bvid"].isNullOrBlank() && args["aid"].isNullOrBlank()) null else "video",
        arguments = args + redirect?.second.orEmpty(),
        metadata = parsed.metadata.copy(
            durationSeconds = duration,
            ownerName = ownerName,
            ownerMid = ownerMid,
            views = views,
            danmaku = danmaku,
            pubdate = pubdate,
            badge = badge,
            progressSeconds = when {
                position == null -> parsed.metadata.progressSeconds
                position == 100.0 -> -1.0
                else -> kotlin.math.round(position / 100 * duration).toDouble()
            },
        ),
    )
}

internal class MemberSearchViewModel(
    private val repository: BiliRepository,
    private val mid: Long,
    private val historyStore: MemberSearchHistoryStore? = null,
) : ViewModel() {
    private val mutableState = MutableStateFlow(
        MemberSearchUiState(history = historyStore?.read().orEmpty()),
    )
    val state: StateFlow<MemberSearchUiState> = mutableState.asStateFlow()
    private var videoJob: Job? = null
    private var dynamicJob: Job? = null
    private var videoGeneration = 0
    private var dynamicGeneration = 0

    fun updateQuery(value: String) {
        val current = mutableState.value
        if (current.query == value) return
        if (value.isEmpty()) {
            cancelLoads()
            mutableState.value = MemberSearchUiState(selectedTab = current.selectedTab, history = current.history)
        } else {
            mutableState.update { it.copy(query = value) }
        }
    }

    fun clear() {
        val selected = mutableState.value.selectedTab
        cancelLoads()
        mutableState.value = MemberSearchUiState(selectedTab = selected, history = mutableState.value.history)
    }

    fun selectTab(index: Int) {
        if (index !in 0..1) return
        mutableState.update { if (it.selectedTab == index) it else it.copy(selectedTab = index) }
    }

    fun search(word: String) {
        val keyword = word.trim()
        if (keyword.isEmpty()) return
        mutableState.update { it.copy(query = keyword) }
        submit()
    }

    fun clearHistory() {
        historyStore?.write(emptyList())
        mutableState.update { it.copy(history = emptyList()) }
    }

    fun submit() {
        val current = mutableState.value
        val keyword = current.query.trim()
        if (keyword.isEmpty()) {
            mutableState.update { it.copy(hasData = false) }
            return
        }
        val history = mergeMemberSearchHistory(current.history, keyword)
        historyStore?.write(history)
        cancelLoads()
        mutableState.update {
            it.copy(
                history = history,
                hasData = true,
                videos = MemberSearchTabState(loading = true, hasMore = true),
                dynamics = MemberSearchTabState(loading = true, hasMore = true),
            )
        }
        val videoRequest = videoGeneration
        val dynamicRequest = dynamicGeneration
        videoJob = viewModelScope.launch { loadVideos(keyword, 1, videoRequest, append = false) }
        dynamicJob = viewModelScope.launch { loadDynamics(keyword, 1, "", dynamicRequest, append = false) }
    }

    fun loadMore(tab: Int) {
        val current = mutableState.value
        if (!current.hasData) return
        val keyword = current.query.trim()
        if (keyword.isEmpty()) return
        when (tab) {
            0 -> {
                val tabState = current.videos
                if (tabState.loading || tabState.loadingMore || !tabState.hasMore) return
                mutableState.update { it.copy(videos = it.videos.copy(loadingMore = true, error = null)) }
                val request = videoGeneration
                videoJob = viewModelScope.launch { loadVideos(keyword, tabState.page, request, append = true) }
            }
            1 -> {
                val tabState = current.dynamics
                if (tabState.loading || tabState.loadingMore || !tabState.hasMore) return
                mutableState.update { it.copy(dynamics = it.dynamics.copy(loadingMore = true, error = null)) }
                val request = dynamicGeneration
                dynamicJob = viewModelScope.launch { loadDynamics(keyword, tabState.page, tabState.offset, request, append = true) }
            }
        }
    }

    fun retry(tab: Int) {
        val current = mutableState.value
        if (!current.hasData) return
        val tabState = if (tab == 0) current.videos else current.dynamics
        if (tabState.items.isEmpty()) reload(tab) else loadMore(tab)
    }

    private fun reload(tab: Int) {
        val keyword = mutableState.value.query.trim()
        if (keyword.isEmpty()) return
        if (tab == 0) {
            videoGeneration += 1
            videoJob?.cancel()
            mutableState.update { it.copy(videos = MemberSearchTabState(loading = true, hasMore = true)) }
            val request = videoGeneration
            videoJob = viewModelScope.launch { loadVideos(keyword, 1, request, append = false) }
        } else {
            dynamicGeneration += 1
            dynamicJob?.cancel()
            mutableState.update { it.copy(dynamics = MemberSearchTabState(loading = true, hasMore = true)) }
            val request = dynamicGeneration
            dynamicJob = viewModelScope.launch { loadDynamics(keyword, 1, "", request, append = false) }
        }
    }

    private fun cancelLoads() {
        videoGeneration += 1
        dynamicGeneration += 1
        videoJob?.cancel()
        dynamicJob?.cancel()
        videoJob = null
        dynamicJob = null
    }

    private suspend fun loadVideos(keyword: String, page: Int, requestGeneration: Int, append: Boolean) {
        try {
            val result = loadMemberSearchVideos(repository, mid, page, keyword)
            if (requestGeneration != videoGeneration) return
            val fresh = result.items.map(::snapshotBrowseItem)
            mutableState.update { old ->
                if (!old.hasData) old else {
                    val merged = if (append) (old.videos.items + fresh).distinctBy { it.kind to it.id } else fresh
                    old.copy(
                        videos = old.videos.copy(
                            items = merged,
                            total = result.total ?: old.videos.total,
                            loading = false,
                            loadingMore = false,
                            hasMore = result.hasMore,
                            page = if (fresh.isEmpty()) page else page + 1,
                            error = null,
                        ),
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (requestGeneration != videoGeneration) return
            mutableState.update { old ->
                if (!old.hasData) old else old.copy(
                    videos = old.videos.copy(
                        loading = false,
                        loadingMore = false,
                        error = failure.message?.takeIf(String::isNotBlank) ?: "加载失败，请重试",
                    ),
                )
            }
        }
    }

    private suspend fun loadDynamics(keyword: String, page: Int, offset: String, requestGeneration: Int, append: Boolean) {
        try {
            val result = loadMemberSearchDynamics(repository, mid, page, keyword, offset)
            if (requestGeneration != dynamicGeneration) return
            val fresh = result.items.map(::snapshotBrowseItem)
            mutableState.update { old ->
                if (!old.hasData) old else {
                    val merged = if (append) (old.dynamics.items + fresh).distinctBy { it.kind to it.id } else fresh
                    old.copy(
                        dynamics = old.dynamics.copy(
                            items = merged,
                            total = result.total ?: old.dynamics.total ?: 0,
                            loading = false,
                            loadingMore = false,
                            hasMore = result.hasMore,
                            page = if (fresh.isEmpty()) page else page + 1,
                            offset = result.nextOffset,
                            error = null,
                        ),
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (requestGeneration != dynamicGeneration) return
            mutableState.update { old ->
                if (!old.hasData) old else old.copy(
                    dynamics = old.dynamics.copy(
                        loading = false,
                        loadingMore = false,
                        error = failure.message?.takeIf(String::isNotBlank) ?: "加载失败，请重试",
                    ),
                )
            }
        }
    }

    class Factory(
        private val repository: BiliRepository,
        private val mid: Long,
        private val historyStore: MemberSearchHistoryStore? = null,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(MemberSearchViewModel::class.java))
            return MemberSearchViewModel(repository, mid, historyStore) as T
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MemberSearchScreen(
    repository: BiliRepository,
    mid: Long,
    uname: String = "",
    onBack: () -> Unit,
    navigate: (String, Map<String, String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val historyStore = remember(context, mid) { SharedMemberSearchHistoryStore(context, mid) }
    val vm: MemberSearchViewModel = viewModel(
        key = "member-search:${System.identityHashCode(repository)}:$mid",
        factory = remember(repository, mid, historyStore) { MemberSearchViewModel.Factory(repository, mid, historyStore) },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val pager = rememberPagerState(initialPage = state.selectedTab, pageCount = { 2 })
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val videoState = rememberLazyGridState()
    val dynamicState = rememberLazyListState()
    val clearOrBack: () -> Unit = {
        if (state.query.isEmpty()) onBack() else {
            vm.clear()
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    LaunchedEffect(pager.currentPage) { vm.selectTab(pager.currentPage) }
    LaunchedEffect(pager.isScrollInProgress) { if (pager.isScrollInProgress) keyboard?.hide() }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    MemberSearchInput(
                        state = state,
                        focusRequester = focusRequester,
                        onQueryChange = vm::updateQuery,
                        onSubmit = vm::submit,
                        onClear = clearOrBack,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = vm::submit) {
                        Icon(Icons.Outlined.Search, contentDescription = "搜索", modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
        ) {
            if (!state.hasData) {
                MemberSearchPrompt(uname, state.history, vm::search, vm::clearHistory, Modifier.fillMaxSize())
            } else {
                PrimaryTabRow(pager.currentPage) {
                    Tab(
                        selected = pager.currentPage == 0,
                        onClick = {
                            vm.selectTab(0)
                            scope.launch { pager.animateScrollToPage(0) }
                        },
                        text = { Text(memberSearchTabLabel("视频", state.videos.total)) },
                    )
                    Tab(
                        selected = pager.currentPage == 1,
                        onClick = {
                            vm.selectTab(1)
                            scope.launch { pager.animateScrollToPage(1) }
                        },
                        text = { Text(memberSearchTabLabel("动态", state.dynamics.total)) },
                    )
                }
                HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
                    MemberSearchTabPage(
                        tab = page,
                        state = if (page == 0) state.videos else state.dynamics,
                        navigate = navigate,
                        videoState = videoState,
                        dynamicState = dynamicState,
                        onLoadMore = { vm.loadMore(page) },
                        onRetry = { vm.retry(page) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MemberSearchInput(
    state: MemberSearchUiState,
    focusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
) {
    BasicTextField(
        value = state.query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
        decorationBox = { innerTextField ->
            Row(
                Modifier.fillMaxWidth().height(48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (state.query.isEmpty()) {
                        Text("搜索", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    innerTextField()
                }
                IconButton(onClick = onClear) {
                    Icon(Icons.Outlined.Clear, contentDescription = "清空", modifier = Modifier.size(22.dp))
                }
            }
        },
    )
}

@Composable
private fun MemberSearchPrompt(
    uname: String,
    history: List<String>,
    onSearch: (String) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1f))
        Text(
            "搜索「${uname}」的动态、视频",
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (history.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("搜索历史", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClearHistory) { Text("清空") }
            }
            LazyRow(
                Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(history) { word ->
                    Text(
                        word,
                        Modifier.clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.inverseOnSurface)
                            .clickable { onSearch(word) }
                            .padding(horizontal = 11.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.weight(if (history.isEmpty()) 3f else 2f))
    }
}

@Composable
private fun MemberSearchTabPage(
    tab: Int,
    state: MemberSearchTabState,
    navigate: (String, Map<String, String>) -> Unit,
    videoState: LazyGridState,
    dynamicState: LazyListState,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    when {
        state.loading && state.items.isEmpty() -> MemberSearchLoading(tab)
        state.items.isEmpty() -> BrowseFeedError(
            message = state.error,
            modifier = Modifier.fillMaxSize(),
            onRetry = onRetry,
        )
        tab == 0 -> MemberSearchVideoList(state, navigate, videoState, onLoadMore, onRetry)
        else -> MemberSearchDynamicList(state, navigate, dynamicState, onLoadMore, onRetry)
    }
}

@Composable
private fun MemberSearchLoading(tab: Int) {
    if (tab == 0) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(MEMBER_SEARCH_VIDEO_MAX_WIDTH.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 7.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            repeat(10) {
                item { BrowseFeedSkeleton(true, Modifier.fillMaxWidth().height(110.dp)) }
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            items(10) {
                BrowseFeedSkeleton(true, Modifier.fillMaxWidth().height(110.dp))
            }
        }
    }
}

@Composable
private fun MemberSearchVideoList(
    state: MemberSearchTabState,
    navigate: (String, Map<String, String>) -> Unit,
    listState: LazyGridState,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = ceil(maxWidth.value / MEMBER_SEARCH_VIDEO_MAX_WIDTH).toInt().coerceAtLeast(1)
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(top = 7.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            gridItems(state.items) { item ->
                HorizontalFeedCard(
                    item = item,
                    navigate = navigate,
                    modifier = Modifier.fillMaxWidth().height(110.dp),
                    search = true,
                ) {}
            }
            if (state.loadingMore) {
                item(span = { GridItemSpan(maxLineSpan) }) { MemberSearchFooterSpinner() }
            } else if (state.error != null) {
                item(span = { GridItemSpan(maxLineSpan) }) { MemberSearchRetryFooter(state.error, onRetry) }
            } else if (state.hasMore) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    LaunchedEffect(state.page, state.items.size) { onLoadMore() }
                    MemberSearchFooterSpinner()
                }
            }
        }
    }
}

@Composable
private fun MemberSearchDynamicList(
    state: MemberSearchTabState,
    navigate: (String, Map<String, String>) -> Unit,
    listState: LazyListState,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        items(state.items) { item -> MemberSearchDynamicCard(item, navigate) }
        if (state.loadingMore) {
            item { MemberSearchFooterSpinner() }
        } else if (state.error != null) {
            item { MemberSearchRetryFooter(state.error, onRetry) }
        } else if (state.hasMore) {
            item {
                LaunchedEffect(state.page, state.items.size) { onLoadMore() }
                MemberSearchFooterSpinner()
            }
        }
    }
}

@Composable
private fun MemberSearchDynamicCard(
    item: BrowseItem,
    navigate: (String, Map<String, String>) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clickable(enabled = item.destination != null) {
            item.destination?.let { navigate(it, item.arguments) }
        }.padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.cover.isNotBlank()) {
                AsyncImage(
                    model = item.cover,
                    contentDescription = item.title,
                    modifier = Modifier.size(40.dp).clip(CircleShape),
                    contentScale = ContentScale.Crop,
                )
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.subtitle.isNotBlank()) {
                    Text(
                        item.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (item.content.isNotBlank()) {
            Text(
                item.content,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 8,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (item.pictures.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(item.pictures) { url ->
                    AsyncImage(
                        model = url,
                        contentDescription = "动态图片",
                        modifier = Modifier.width(140.dp).height(100.dp).clip(RoundedCornerShape(6.dp)),
                        contentScale = ContentScale.Crop,
                    )
                }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .1f))
}

@Composable
private fun MemberSearchFooterSpinner() {
    Box(
        Modifier.fillMaxWidth().padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(Modifier.size(24.dp))
    }
}

@Composable
private fun MemberSearchRetryFooter(message: String?, onRetry: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            message ?: "加载失败，请重试",
            Modifier.weight(1f),
            color = MaterialTheme.colorScheme.error,
        )
        TextButton(onClick = onRetry) { Text("重试") }
    }
}














