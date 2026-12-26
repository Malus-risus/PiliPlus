package com.example.piliplus.feature.browse

import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.launch

@Composable
internal fun BrowseSearchScreen(
    route: String, args: Map<String, String>, navigate: SearchNavigate, api: BiliApiClient, mid: Long?,
    supplied: BrowseDataSource, modifier: Modifier, settings: SettingsRepository?, database: PiliDatabase?,
    feedback: RootFeedbackState?,
) {
    val context = LocalContext.current.applicationContext
    val owner = LocalActivity.current as? ViewModelStoreOwner ?: checkNotNull(LocalViewModelStoreOwner.current)
    val sessions: SearchSessions = viewModel(viewModelStoreOwner = owner)
    val prefs = remember(settings) { settings ?: SearchDefaults.settings(context) }
    val source = remember(supplied, api, prefs) {
        if (supplied !== BrowseDataSource.Unavailable) supplied else BiliBrowseDataSource(BiliRepository(api),
            preferenceProvider = {
                val p = prefs.preferences.value
                BrowsePreferences(blackMids = p.blackMids, smallCardWidth = p.double("smallCardWidth", 240.0).toFloat())
            })
    }
    val notice: (String) -> Unit = { message ->
        if (feedback != null) feedback.showNotice(message)
        else Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
    val back = { navigate("back", emptyMap()) }
    val key = "browse:$route:$mid:${args.toSortedMap()}"
    Surface(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            when (route) {
                "search" -> {
                    val vm: SearchViewModel = viewModel(key = key) {
                        SearchViewModel(source, SearchHistoryRepository(context, database ?: SearchDefaults.database(context), prefs),
                            sessions, args, mid)
                    }
                    SearchInput(vm, navigate, back, notice)
                }
                "searchTrending" -> {
                    val vm: BrowseViewModel = viewModel(key = key,
                        factory = BrowseViewModel.Factory(source, route, emptyMap(), mid))
                    SearchTrending(vm, navigate, back)
                }
                "searchResult" -> SearchResults(key, args, sessions, source, mid, api, navigate, back, notice, feedback)
            }
        }
    }
}

@Composable
private fun SearchResults(
    key: String,
    args: Map<String, String>,
    sessions: SearchSessions,
    source: BrowseDataSource,
    mid: Long?,
    api: BiliApiClient,
    navigate: SearchNavigate,
    back: () -> Unit,
    notice: (String) -> Unit,
    feedback: RootFeedbackState?,
) {
    val results: SearchResultsViewModel = viewModel(key = key) { SearchResultsViewModel(source, args, mid) }
    val filters by results.filters.collectAsStateWithLifecycle()
    val initial = (args["initIndex"]?.toIntOrNull() ?: 0).coerceIn(searchTabs.indices)
    val pager = rememberPagerState(initialPage = initial, pageCount = { searchTabs.size })
    val lists = searchTabs.map { rememberLazyGridState() }
    val scope = rememberCoroutineScope()
    val counts = remember { mutableStateMapOf<Int, Int>() }
    val keyword = args["keyword"].orEmpty()
    val fromSearch = args["fromSearch"] == "true"
    LaunchedEffect(pager.currentPage) {
        if (fromSearch) args["tag"]?.let { sessions.inputs[it]?.initIndex = pager.currentPage }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp)
            .padding(start = 4.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            Text(keyword, Modifier.weight(1f).clickable {
                if (fromSearch) args["tag"]?.let { sessions.inputs[it]?.editResultKeyword(keyword) }
                back()
                if (!fromSearch) navigate("search", mapOf("text" to keyword))
            }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .08f))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()
            .padding(start = 8.dp, end = 8.dp, top = 4.dp)) {
            searchTabs.forEachIndexed { index, (_, label) ->
                val active = index == pager.currentPage
                val requester = remember { BringIntoViewRequester() }
                LaunchedEffect(active) { if (active) requester.bringIntoView() }
                val suffix = counts[index]?.let { " ${if (it > 99) "99+" else it}" }.orEmpty()
                Box(Modifier.bringIntoViewRequester(requester).selectable(active, role = Role.Tab) {
                    scope.launch {
                        if (active && !pager.isScrollInProgress) lists[index].animateScrollToItem(0)
                        else pager.animateScrollToPage(index, animationSpec = browseTabAnimation)
                    }
                }.padding(horizontal = 3.dp, vertical = 8.dp).heightIn(min = 30.dp)
                    .background(if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        RoundedCornerShape(20.dp)).padding(horizontal = 13.dp), contentAlignment = Alignment.Center) {
                    Text("$label$suffix", fontSize = 13.sp, maxLines = 1,
                        color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.outline)
                }
            }
        }
        HorizontalPager(pager, Modifier.weight(1f), key = { searchTabs[it].first }) { page ->
            val vm = remember(results, page) { results.panel(page) }
            val state by vm.state.collectAsStateWithLifecycle()
            val navigation by vm.navigation.collectAsStateWithLifecycle()
            val active = pager.currentPage == page
            val settled = pager.settledPage == page
            LaunchedEffect(settled, state.loading, state.error, state.totalResults) {
                if (settled) results.autoTarget(page, state)?.let { navigate(it.first, it.second) }
            }
            LaunchedEffect(active, navigation) {
                if (active) navigation?.let { navigate(it.first, it.second); vm.clearNavigation() }
            }
            LaunchedEffect(active, state.notice) {
                if (active) state.notice?.let { notice(it); vm.clearNotice() }
            }
            LaunchedEffect(state.totalResults, state.loading, state.error) {
                if (!state.loading && state.error == null) state.totalResults?.let { counts[page] = it }
            }
            val list = lists[page]
            var filtering by remember { mutableStateOf(false) }
            if (filtering && state.loading && active) {
                DisposableEffect(feedback) {
                    feedback?.showLoading("loading")
                    onDispose { feedback?.setRemoteLoading(false) }
                }
            }
            LaunchedEffect(state.loading, filtering) { if (!state.loading) filtering = false }
            SearchResultGrid(searchTabs[page].first, state, vm, navigate, list, api) {
                SearchResultsFilters(filters[page]) { next, label ->
                    list.requestScrollToItem(0)
                    label?.let { notice("「$it」的筛选结果") }
                    filtering = true
                    results.apply(page, next)
                }
            }
        }
    }
}

@Composable
internal fun searchTitle(text: String, bold: Boolean = false): androidx.compose.ui.text.AnnotatedString {
    val color = MaterialTheme.colorScheme.primary
    return remember(text, color, bold) {
        buildAnnotatedString {
            searchSpans(text) { part, emphasized ->
                if (emphasized) withStyle(SpanStyle(color = color, fontWeight = if (bold) FontWeight.Bold else null)) {
                    append(part)
                } else append(part)
            }
        }
    }
}

@Composable
internal fun SearchBarRow(back: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(start = 4.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
        Spacer(Modifier.width(20.dp))
        content()
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .08f))
}

@Composable
private fun SearchInput(vm: SearchViewModel, navigate: SearchNavigate, back: () -> Unit, notice: (String) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val window = LocalWindowInfo.current.containerSize
    val portrait = window.height > window.width
    var returning by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(vm) {
        if (returning) vm.resume()
        returning = true
        focus.requestFocus()
        keyboard?.show()
        onPauseOrDispose { }
    }
    LaunchedEffect(state.navigation) {
        state.navigation?.let {
            manager.clearFocus()
            vm.navigated()
            navigate(it.first, it.second)
        }
    }
    LaunchedEffect(state.notice) {
        state.notice?.let { notice(it); vm.notice(null) }
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        SearchBarRow(back) {
            BasicTextField(
                value = state.text, onValueChange = vm::change,
                modifier = Modifier.weight(1f).focusRequester(focus).testTag("search-input"),
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.submit() }),
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.CenterStart) {
                        if (state.text.isEmpty()) Text(state.hint ?: "搜索", maxLines = 1,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        field()
                    }
                },
            )
            if (state.showUid) IconButton(onClick = { navigate("member", mapOf("mid" to state.text)) }) {
                Icon(Icons.Outlined.PersonOutline, "UID搜索用户", Modifier.size(22.dp))
            }
            IconButton(onClick = {
                if (state.text.isEmpty()) back()
                else { vm.change(""); focus.requestFocus(); keyboard?.show() }
            }) { Icon(Icons.Outlined.Clear, "清空", Modifier.size(22.dp)) }
            IconButton(onClick = { vm.submit() }) { Icon(Icons.Outlined.Search, "搜索", Modifier.size(22.dp)) }
        }
        val hot = state.options?.hot == true
        val discovery = state.options?.discovery == true
        LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), state = rememberLazyListState()) {
            items(state.suggestions) { item ->
                Text(searchTitle(item.title, bold = true), Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                    .clickable { vm.submit(item.id, keepSuggestions = true) }
                    .padding(start = 20.dp, top = 9.dp, bottom = 9.dp), fontSize = 14.sp)
            }
            if (!portrait && (hot || discovery)) {
                item {
                    Row {
                        Column(Modifier.weight(1f)) {
                            if (hot) SearchWords(state.hot, vm, navigate, true)
                            if (discovery) SearchWords(state.discovery, vm, navigate, !hot)
                        }
                        Box(Modifier.weight(1f)) { SearchHistoryBlock(vm, state, portrait) }
                    }
                }
            } else {
                if (hot) item { SearchWords(state.hot, vm, navigate, true) }
                if (state.history.isNotEmpty()) item { SearchHistoryBlock(vm, state, portrait) }
                if (discovery) item { SearchWords(state.discovery, vm, navigate, false) }
            }
        }
    }
}

@Composable
private fun SearchHeading(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
        lineHeight = 16.sp, maxLines = 1)
}

@Composable
private fun SearchWords(section: BrowseSection, vm: SearchViewModel, navigate: SearchNavigate, first: Boolean) {
    val hot = section.id == "searchTrending"
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(10.dp, if (first) 25.dp else 4.dp, 4.dp, 25.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 6.dp)
            .height(32.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchHeading(if (hot) "大家都在搜" else "搜索发现")
            if (hot) {
                Spacer(Modifier.width(14.dp))
                Row(Modifier.clip(RoundedCornerShape(20.dp)).clickable { navigate("searchTrending", emptyMap()) }
                    .padding(horizontal = 10.dp).height(32.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("完整榜单", fontSize = 13.sp, lineHeight = 13.sp, color = colors.outline)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = colors.outline)
                }
            }
            Spacer(Modifier.weight(1f))
            SearchHeadingButton(true) { vm.refresh(hot) }
        }
        if (section.error != null) BrowseFeedError(section.error) { vm.refresh(hot) }
        else section.items.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                pair.forEach { word ->
                    SearchWord(word, false, Modifier.weight(1f).clip(RoundedCornerShape(3.dp))
                        .clickable { vm.submit(word.id) }.padding(start = 8.dp, end = 10.dp, top = 5.dp, bottom = 5.4.dp))
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SearchHeadingButton(refresh: Boolean, click: () -> Unit) {
    val color = MaterialTheme.colorScheme.secondary
    Row(Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = click)
        .padding(horizontal = 10.dp).height(32.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (refresh) Icons.Outlined.Refresh else Icons.Outlined.ClearAll, null, Modifier.size(18.dp), tint = color)
        Spacer(Modifier.width(8.dp))
        Text(if (refresh) "刷新" else "清空", fontSize = 14.sp, lineHeight = 14.sp, color = color)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchHistoryBlock(vm: SearchViewModel, state: SearchState, portrait: Boolean) {
    if (state.history.isEmpty()) return
    var action by remember { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    val enabled = state.options?.record == true
    val iconColor = colors.onSurfaceVariant.copy(alpha = .8f)
    val top = if (!portrait) 25.dp else if (state.options?.hot == true) 0.dp else 6.dp
    Column(Modifier.fillMaxWidth().padding(10.dp, top, 6.dp, 25.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            SearchHeading("搜索历史")
            Spacer(Modifier.width(12.dp))
            IconButton(vm::toggleRecord, Modifier.size(36.dp)) {
                Icon(Icons.Outlined.History, if (enabled) "记录搜索" else "无痕搜索",
                    Modifier.size(22.dp).drawWithContent {
                        drawContent()
                        if (!enabled) drawLine(iconColor, Offset(size.width * .15f, size.height * .15f),
                            Offset(size.width * .85f, size.height * .85f), 2.dp.toPx())
                    }, tint = iconColor)
            }
            IconButton({ action = "transfer" }, Modifier.size(36.dp)) {
                Icon(Icons.Outlined.ImportExport, "导入/导出历史记录", Modifier.size(22.dp), tint = iconColor)
            }
            Spacer(Modifier.weight(1f))
            SearchHeadingButton(false) { action = "clear" }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.history.forEach { word ->
                Text(word, Modifier.clip(RoundedCornerShape(6.dp)).background(colors.inverseOnSurface)
                    .combinedClickable(onClick = { vm.submit(word) }, onLongClick = { vm.remove(word) })
                    .padding(horizontal = 11.dp, vertical = 8.dp),
                    fontSize = 14.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = colors.onSurfaceVariant)
            }
        }
    }
    SearchHistoryDialogs(vm, state, action) { action = "" }
}
