package com.example.piliplus.feature.browse

import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.OfflineBolt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.ShareContact
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Composable
internal fun ShareContacts(
    repository: BiliRepository, mid: Long, onSelect: (ShareContact) -> Unit, onBack: () -> Unit,
) {
    key(repository, mid) { ShareContactsContent(repository, mid, onSelect, onBack) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareContactsContent(
    repository: BiliRepository, mid: Long, onSelect: (ShareContact) -> Unit, onBack: () -> Unit,
) {
    var leaving by remember { mutableStateOf(false) }
    if (leaving) return
    val owner = rememberContactModels()
    val source = remember { ShareContactsSource(repository) }
    val pager = rememberPagerState { 2 }
    val following = rememberLazyGridState()
    val fans = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    val select: (ShareContact) -> Unit = { contact ->
        if (!leaving) {
            leaving = true
            onSelect(contact)
        }
    }
    if (searching) {
        val keyboard = LocalSoftwareKeyboardController.current
        val close = {
            keyboard?.hide()
            searching = false
        }
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        val backOwner = if (dialogWindow == null) LocalOnBackPressedDispatcherOwner.current
            else dialogWindow.callback as? OnBackPressedDispatcherOwner
        if (backOwner != null) {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides backOwner,
                LocalLifecycleOwner provides backOwner,
            ) {
                BackHandler(onBack = close)
            }
        }
        ContactSearch(source, mid, onBack = close) {
            keyboard?.hide()
            select(it)
        }
    } else {
        val context = LocalContext.current.applicationContext
        val settings = remember(context) { SearchDefaults.settings(context) }
        val preferences by settings.preferences.collectAsStateWithLifecycle()
        val smallCardWidth = preferences.double("smallCardWidth", 240.0).toFloat()
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = { Text("通讯录") },
                    navigationIcon = { ContactBack(onBack) },
                    actions = {
                        IconButton(onClick = { searching = true }) { Icon(Icons.Outlined.Search, "搜索") }
                        Spacer(Modifier.width(16.dp))
                    },
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                PrimaryTabRow(selectedTabIndex = pager.currentPage) {
                    listOf("我的关注", "我的粉丝").forEachIndexed { page, title ->
                        Tab(
                            selected = pager.currentPage == page,
                            onClick = { scope.launch { pager.animateScrollToPage(page, animationSpec = browseTabAnimation) } },
                            text = { Text(title) },
                        )
                    }
                }
                HorizontalPager(pager, Modifier.weight(1f), overscrollEffect = null) { page ->
                    val route = if (page == 0) "following" else "fans"
                    val model: BrowseViewModel = viewModel(viewModelStoreOwner = owner, key = route) {
                        BrowseViewModel(source, route, emptyMap(), mid)
                    }
                    ContactList(
                        model, if (page == 0) following else fans, page == 1,
                        pager.currentPage == page, smallCardWidth, select,
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberContactModels(): ViewModelStoreOwner {
    val owner = remember {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    return owner
}

private class ShareContactsSource(private val repository: BiliRepository) : BrowseDataSource {
    private val members = BrowseMemberSource(repository)

    override suspend fun load(request: BrowseRequest): BrowsePage {
        val page = if (request.route == "fans") {
            // Flutter's contact picker requests attention order for fans.
            val mid = requireNotNull(request.currentMid?.takeIf { it > 0 }) { "账号未登录" }
            val data = repository.api.get(BiliEndpoints.fans, mapOf(
                "vmid" to mid, "pn" to request.page, "ps" to 20,
                "order" to "desc", "order_type" to "attention",
            ))
            val items = data.list("list").ifEmpty { data.list("items") }.map(BrowseParsers::member)
            BrowsePage(items, totalResults = data.str("total").toIntOrNull() ?: 0)
        } else members.load(request.route, request)
        // These are page-number requests. Keep the cursor stable so BrowseViewModel stops duplicate-only pages.
        return page.copy(cursor = emptyMap(), hasMore = page.items.isNotEmpty(), advancePage = page.items.isNotEmpty())
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactList(
    model: BrowseViewModel, grid: LazyGridState, isFans: Boolean, active: Boolean,
    smallCardWidth: Float, onSelect: (ShareContact) -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    var pullingFrom by remember(model) { mutableStateOf<BrowseState?>(null) }
    LaunchedEffect(state.loading) { if (!state.loading) pullingFrom = null }
    val visible = if (state.loading) pullingFrom ?: state else state
    val rows = visible.items
    if (active) LoadMoreContacts(model, state) {
        val layout = grid.layoutInfo
        layout.totalItemsCount == rows.size && layout.visibleItemsInfo.lastOrNull()?.index == rows.lastIndex
    }
    PullToRefreshBox(
        isRefreshing = state.loading && pullingFrom != null,
        onRefresh = {
            val current = model.state.value
            if (!current.loading && !current.loadingMore) {
                pullingFrom = current
                model.refresh(clear = true)
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val columns = if (isFans) favoriteFoldersColumnCount(maxWidth.value, smallCardWidth) else 1
            LazyVerticalGrid(GridCells.Fixed(columns), Modifier.fillMaxSize(), state = grid) {
                if (rows.isEmpty()) {
                    if (visible.loading) items(if (isFans) 16 else 12) {
                        BrowseFeedSkeleton(horizontal = true, Modifier.fillMaxWidth().height(66.dp), type = "bili_user")
                    } else item(span = { GridItemSpan(maxLineSpan) }) {
                        BrowseFeedError(visible.error, includeNavigationBar = false,
                            onRetry = { model.refresh(clear = true) })
                    }
                }
                items(rows) { ContactRow(it, onSelect, isFans) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactSearch(
    source: ShareContactsSource, mid: Long, onBack: () -> Unit, onSelect: (ShareContact) -> Unit,
) {
    val owner = rememberContactModels()
    val model: BrowseViewModel = viewModel(viewModelStoreOwner = owner) {
        BrowseViewModel(source, "following", emptyMap(), mid, loadImmediately = false)
    }
    val state by model.state.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val list = rememberLazyListState()
    LaunchedEffect(Unit) {
        focus.requestFocus()
        keyboard?.show()
    }
    val submit = {
        if (query.isNotBlank()) {
            keyboard?.hide()
            list.requestScrollToItem(0)
            model.filters(mapOf("keyword" to query))
        }
    }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                navigationIcon = { ContactBack(onBack) },
                title = {
                    MemberSearchInput(query, focus, { query = it }, submit) {
                        if (query.isEmpty()) onBack() else {
                            query = ""
                            model.clearSearch()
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
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(), state = list) {
            if (state.items.isEmpty()) item {
                val retry = if (state.loading || "keyword" !in state.filters) null else submit
                BrowseFeedError(state.error, includeNavigationBar = false, onRetry = retry)
            }
            items(state.items) { ContactRow(it, onSelect) }
        }
    }
    LoadMoreContacts(model, state) {
        val layout = list.layoutInfo
        layout.totalItemsCount == state.items.size && layout.visibleItemsInfo.lastOrNull()?.index == state.items.lastIndex
    }
}

@Composable
private fun LoadMoreContacts(model: BrowseViewModel, state: BrowseState, atEnd: () -> Boolean) {
    val latestAtEnd by rememberUpdatedState(atEnd)
    val total = state.totalResults.takeUnless { "keyword" in state.filters }
    val count = state.items.size
    val canLoad = count > 0 && state.hasMore && !state.loading && (total == null || count < total)
    LaunchedEffect(model, count, state.filters, canLoad) {
        if (canLoad) {
            // A failed append retains the rows and page. Retry on the next arrival at the end, not on completion.
            snapshotFlow { latestAtEnd() }.collect { if (it) model.loadMore() }
        }
    }
}

@Composable
private fun ContactBack(onBack: () -> Unit) {
    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
}

@Composable
private fun ContactRow(item: BrowseItem, onSelect: (ShareContact) -> Unit, isFans: Boolean = false) {
    val mid = item.id.toLongOrNull()?.takeIf { it > 0 }
    val name = item.raw.str("uname", item.raw.str("name"))
    val avatar = item.raw.str("face", item.raw.str("upic", item.raw.str("avatar")))
    val sign = (item.raw["sign"] as? JsonPrimitive)?.contentOrNull
    val verify = if (isFans) -1L else item.raw.obj("official_verify").number("type", -1)
    Row(
        Modifier.fillMaxWidth().then(if (isFans) Modifier.height(66.dp) else Modifier)
            .clickable(enabled = mid != null && name.isNotBlank()) { if (mid != null) onSelect(ShareContact(mid, name, avatar)) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = if (isFans) Alignment.Top else Alignment.CenterVertically,
    ) {
        Box(Modifier.size(45.dp)) {
            BrowseAvatarImage(item.cover, Modifier.fillMaxSize())
            if (verify == 0L || verify == 1L) {
                Icon(
                    Icons.Filled.OfflineBolt, if (verify == 0L) "认证个人" else "认证机构",
                    Modifier.align(Alignment.BottomEnd).size(14.dp).background(MaterialTheme.colorScheme.surface, CircleShape),
                    tint = if (verify == 0L) Color(0xffffcc00) else Color(0xff40c4ff),
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (isFans) Text(name, fontSize = 14.sp)
            else Text(name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sign != null) Text(sign, fontSize = 13.sp, color = MaterialTheme.colorScheme.outline,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
