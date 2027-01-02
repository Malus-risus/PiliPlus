package com.example.piliplus.feature.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlin.math.ceil

internal const val MEMBER_SEARCH_VIDEO_PAGE_SIZE = 30
internal const val MEMBER_SEARCH_DYNAMIC_PAGE_SIZE = 20
private const val MEMBER_SEARCH_VIDEO_MAX_WIDTH = 480f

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
    val error: String? = null,
)

internal data class MemberSearchUiState(
    val query: String = "",
    val submitted: String = "",
    val videos: MemberSearchTabState = MemberSearchTabState(),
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
    currentMid: Long?,
    source: BrowseDataSource,
) : BrowseViewModel(source, "memberSearch", mapOf("mid" to mid.toString()), currentMid, loadImmediately = false) {
    private val search = MutableStateFlow(MemberSearchUiState())
    val searchState: StateFlow<MemberSearchUiState> = search.asStateFlow()
    private var videoJob: Job? = null

    fun updateQuery(value: String) {
        if (value.isEmpty()) {
            videoJob?.cancel()
            clearSearch()
            search.value = MemberSearchUiState()
        } else {
            search.update { it.copy(query = value) }
        }
    }

    fun submit() {
        val keyword = search.value.query.trim()
        if (keyword.isEmpty()) return
        search.update { it.copy(submitted = keyword) }
        reloadVideos()
        clearSearch()
        filters(mapOf("keyword" to keyword))
    }

    fun loadMoreVideos() {
        val current = search.value
        val videos = current.videos
        if (videos.loading || videos.loadingMore || !videos.hasMore) return
        search.update { it.copy(videos = videos.copy(loadingMore = true, error = null)) }
        videoJob = viewModelScope.launch { loadVideos(current.submitted, videos.page, append = true) }
    }

    fun reloadVideos() {
        val keyword = search.value.submitted
        if (keyword.isEmpty()) return
        videoJob?.cancel()
        search.update { it.copy(videos = MemberSearchTabState(loading = true)) }
        videoJob = viewModelScope.launch { loadVideos(keyword, 1, append = false) }
    }

    private suspend fun loadVideos(keyword: String, page: Int, append: Boolean) {
        try {
            val result = loadMemberSearchVideos(repository, mid, page, keyword)
            currentCoroutineContext().ensureActive()
            val fresh = result.items.map(::snapshotBrowseItem)
            search.update { old ->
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
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            search.update { old ->
                old.copy(
                    videos = old.videos.copy(
                        loading = false,
                        loadingMore = false,
                        error = failure.message?.takeIf(String::isNotBlank) ?: "加载失败，请重试",
                    ),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MemberSearchScreen(
    repository: BiliRepository,
    mid: Long,
    uname: String,
    currentMid: Long?,
    sessionKey: String,
    smallCardWidth: Float,
    dynamicsWaterfallFlow: Boolean,
    dynamicFilters: DynamicFeedFilters,
    feedback: RootFeedbackState,
    publications: DynamicPublications,
    shareToMessage: @Composable (JsonObject, () -> Unit) -> Unit,
    onBack: () -> Unit,
    navigate: (String, Map<String, String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = remember(repository, dynamicFilters, sessionKey) {
        BiliBrowseDataSource(repository, dynamicFilters = dynamicFilters, dynamicDetailOwner = sessionKey)
    }
    val vm = viewModel<MemberSearchViewModel>(key = "member-search:$mid:$sessionKey") {
        MemberSearchViewModel(repository, mid, currentMid, source)
    }
    val state by vm.searchState.collectAsStateWithLifecycle()
    val dynamics by vm.state.collectAsStateWithLifecycle()
    val pager = rememberPagerState(pageCount = { 2 })
    val reselect = remember { MutableSharedFlow<BrowseScrollAction>(extraBufferCapacity = 1) }
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val videoState = rememberLazyGridState()
    val submit: () -> Unit = {
        if (state.query.isNotBlank()) {
            videoState.requestScrollToItem(0)
            reselect.tryEmit(BrowseScrollAction.SCROLL_TO_TOP)
            vm.submit()
        }
    }
    val clearOrBack: () -> Unit = {
        if (state.query.isEmpty()) onBack() else {
            vm.updateQuery("")
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    LaunchedEffect(pager.isScrollInProgress) { if (pager.isScrollInProgress) keyboard?.hide() }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    MemberSearchInput(
                        query = state.query,
                        focusRequester = focusRequester,
                        onQueryChange = vm::updateQuery,
                        onSubmit = submit,
                        onClear = clearOrBack,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = submit) {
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
            if (state.submitted.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = BiasAlignment(0f, -.5f)) {
                    Text("搜索「${uname}」的动态、视频", textAlign = TextAlign.Center)
                }
            } else {
                PrimaryTabRow(pager.currentPage) {
                    Tab(
                        selected = pager.currentPage == 0,
                        onClick = {
                            scope.launch {
                                if (pager.currentPage == 0) videoState.animateScrollToItem(0)
                                else pager.animateScrollToPage(0)
                            }
                        },
                        text = { Text(memberSearchTabLabel("视频", state.videos.total)) },
                    )
                    Tab(
                        selected = pager.currentPage == 1,
                        onClick = {
                            if (pager.currentPage == 1) reselect.tryEmit(BrowseScrollAction.SCROLL_TO_TOP)
                            else scope.launch { pager.animateScrollToPage(1) }
                        },
                        text = { Text(memberSearchTabLabel("动态", dynamics.totalResults)) },
                    )
                }
                val active = LocalBrowsePageActive.current
                HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page ->
                    if (page == 0) {
                        val videos = state.videos
                        when {
                            videos.loading -> MemberSearchLoading()
                            videos.items.isEmpty() -> BrowseFeedError(videos.error, Modifier.fillMaxSize(), onRetry = vm::reloadVideos)
                            else -> MemberSearchVideoList(videos, navigate, videoState, vm::loadMoreVideos)
                        }
                    } else key(state.submitted) {
                        CompositionLocalProvider(LocalBrowsePageActive provides (active && pager.currentPage == page)) {
                            BrowseScreen("memberSearch", vm.arguments, navigate, repository.api, currentMid,
                                dataSource = source, model = vm, showTopBar = false, showRouteLinks = false,
                                smallCardWidth = smallCardWidth, dynamicsWaterfallFlow = dynamicsWaterfallFlow,
                                dynamicFilters = dynamicFilters, searchFeedback = feedback, shareToMessage = shareToMessage,
                                scrollActions = reselect, sessionKey = sessionKey, publications = publications)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MemberSearchInput(
    query: String,
    focusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
) {
    BasicTextField(
        value = query,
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
                    if (query.isEmpty()) {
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
private fun MemberSearchLoading() {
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
}

@Composable
private fun MemberSearchVideoList(
    state: MemberSearchTabState,
    navigate: (String, Map<String, String>) -> Unit,
    listState: LazyGridState,
    onLoadMore: () -> Unit,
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
                item(span = { GridItemSpan(maxLineSpan) }) { MemberSearchRetryFooter(state.error, onLoadMore) }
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
