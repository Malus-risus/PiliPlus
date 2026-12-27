package com.example.piliplus.feature.player

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

internal enum class LiveContributionRankTab(val title: String, val type: String, val rankSwitch: String) {
    Online("在线榜", "online_rank", "contribution_rank"),
    Daily("日榜", "daily_rank", "today_rank"),
    Weekly("周榜", "weekly_rank", "current_week_rank"),
    Monthly("月榜", "monthly_rank", "current_month_rank"),
}

internal data class LiveContributionRankEntry(
    val uid: Long?, val name: String, val face: String?, val score: Long?, val medal: JsonObject?,
)

internal suspend fun BiliRepository.liveContributionRank(
    anchorId: Long, roomId: Long, tab: LiveContributionRankTab,
): List<LiveContributionRankEntry> {
    val data = api.get(BiliEndpoints.liveContributionRank, mapOf(
        "ruid" to anchorId, "room_id" to roomId, "page" to 1, "page_size" to 100,
        "type" to tab.type, "switch" to tab.rankSwitch, "platform" to "web", "web_location" to 444.8,
    ), wbi = true)
    val rows = data["item"].takeUnless { it == JsonNull } ?: return emptyList()
    return (rows as? JsonArray ?: invalidRank("item")).map { raw ->
        val row = raw as? JsonObject ?: invalidRank("item[]")
        val user = row.rankObject("uinfo")
        val medal = user?.rankObject("medal")?.also {
            it.rankInt("id")
            it.rankInt("ruid")
        }?.takeIf {
            val name = it.rankString("name")
            val level = it.rankInt("level")
            val start = it.rankString("v2_medal_color_start")
            val text = it.rankString("v2_medal_color_text")
            name != null && level != null && start != null && text != null
        }
        LiveContributionRankEntry(row.rankInt("uid"), row.rankString("name") ?: invalidRank("name"),
            row.rankString("face"), row.rankInt("score"), medal)
    }
}

private fun invalidRank(field: String): Nothing = throw ApiException(-32700, "榜单数据格式错误：$field")

private fun JsonObject.rankObject(key: String) = this[key].takeUnless { it == JsonNull }?.let {
    it as? JsonObject ?: invalidRank(key)
}

private fun JsonObject.rankString(key: String) = this[key].takeUnless { it == JsonNull }?.let {
    (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content ?: invalidRank(key)
}

private fun JsonObject.rankInt(key: String) = this[key].takeUnless { it == JsonNull }?.let {
    (it as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.longOrNull ?: invalidRank(key)
}

internal data class LiveContributionRankPage(
    val entries: List<LiveContributionRankEntry> = emptyList(),
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
)

internal class LiveContributionRankViewModel(
    private val read: suspend (LiveContributionRankTab) -> List<LiveContributionRankEntry>,
) : ViewModel() {
    private val _pages = MutableStateFlow<Map<LiveContributionRankTab, LiveContributionRankPage>>(emptyMap())
    val pages = _pages.asStateFlow()

    fun visit(tab: LiveContributionRankTab) {
        if (tab !in pages.value) load(tab)
    }

    fun load(tab: LiveContributionRankTab, refresh: Boolean = false) {
        val current = pages.value[tab]
        if (current?.loading == true || current?.refreshing == true) return
        publish(tab, if (refresh && current != null) current.copy(refreshing = true)
            else LiveContributionRankPage(loading = true))
        viewModelScope.launch {
            val next = try {
                LiveContributionRankPage(entries = read(tab))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LiveContributionRankPage(error = error.message ?: "请求失败")
            }
            ensureActive()
            publish(tab, next)
        }
    }

    private fun publish(tab: LiveContributionRankTab, page: LiveContributionRankPage) {
        _pages.update { it + (tab to page) }
    }
}

@Composable
internal fun LiveContributionRankPanel(
    repository: BiliRepository, anchorId: Long, roomId: Long, onUploader: (Long) -> Unit,
) {
    val owner = remember(repository, anchorId, roomId) {
        object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
    }
    val rank = viewModel(viewModelStoreOwner = owner) {
        LiveContributionRankViewModel { repository.liveContributionRank(anchorId, roomId, it) }
    }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    key(owner) { LiveContributionRankContent(rank, onUploader) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiveContributionRankContent(rank: LiveContributionRankViewModel, onUploader: (Long) -> Unit) {
    val pages by rank.pages.collectAsStateWithLifecycle()
    val tabs = LiveContributionRankTab.entries
    val pager = rememberPagerState { tabs.size }
    val lists = tabs.map { key(it) { rememberLazyListState() } }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val preferences = LocalLiveEmotePreferences.current
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    // Use the existing baseline art in the host APK without a browse/app dependency.
    val errorArt = remember(context) { context.resources.getIdentifier("browse_http_error", "drawable", context.packageName) }
    val avatarArt = remember(context) { context.resources.getIdentifier("mine_noface", "drawable", context.packageName) }
    val avatar = if (avatarArt != 0) painterResource(avatarArt) else null
    LaunchedEffect(rank, pager.settledPage) { rank.visit(tabs[pager.settledPage]) }
    Column(Modifier.fillMaxSize()) {
        PrimaryTabRow(
            selectedTabIndex = pager.currentPage,
            divider = { HorizontalDivider(color = colors.outline.copy(alpha = 0.3f)) },
        ) {
            tabs.forEachIndexed { index, tab ->
                Tab(
                    selected = pager.currentPage == index,
                    onClick = {
                        scope.launch {
                            if (!pager.isScrollInProgress && pager.settledPage == index) {
                                lists[index].rankScrollToTop(with(density) { 60.dp.roundToPx() })
                            } else {
                                pager.animateScrollToPage(index, animationSpec = tween(300, easing = RankTabEasing))
                            }
                        }
                    },
                    modifier = Modifier.height(45.dp),
                    selectedContentColor = colors.primary,
                    unselectedContentColor = colors.onSurfaceVariant,
                ) { Text(tab.title, style = MaterialTheme.typography.titleSmall, maxLines = 1) }
            }
        }
        LivePager(pager, preferences, Modifier.weight(1f).fillMaxWidth()) { index ->
            val tab = tabs[index]
            val page = pages[tab] ?: LiveContributionRankPage(loading = true)
            PullToRefreshBox(
                isRefreshing = page.refreshing,
                onRefresh = { rank.load(tab, refresh = true) },
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(state = lists[index], modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 100.dp)) {
                    when {
                        page.loading -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        page.entries.isEmpty() -> item {
                            RankError(page.error, errorArt) { rank.load(tab) }
                        }
                        else -> itemsIndexed(page.entries) { position, entry ->
                            RankRow(position, entry, tab == LiveContributionRankTab.Online, avatar, onUploader)
                        }
                    }
                }
            }
        }
    }
}

private val RankTabEasing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

private suspend fun LazyListState.rankScrollToTop(rowPx: Int) {
    val offset = firstVisibleItemIndex * rowPx + firstVisibleItemScrollOffset
    val viewport = layoutInfo.viewportSize.height
    if (offset == 0 || viewport == 0) return
    if (offset >= viewport * 7) scrollToItem(0)
    else animateScrollBy(-offset.toFloat(), tween(500, easing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)))
}

@Composable
private fun RankError(message: String?, art: Int, onRetry: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (art != 0) {
            Spacer(Modifier.height(40.dp))
            Image(painterResource(art), null, Modifier.height(200.dp).aspectRatio(716.4612f / 606.00222f))
            Spacer(Modifier.height(30.dp))
        }
        SelectionContainer(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
            Text(message ?: "没有数据", style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        }
        FilledTonalButton(onClick = onRetry, colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = primary.copy(alpha = 20f / 255), contentColor = primary,
        )) { Text("点击重试") }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable
private fun RankRow(
    index: Int, entry: LiveContributionRankEntry, showScore: Boolean, placeholder: Painter?, onUploader: (Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val rankColor = when (index) {
        0 -> Color(0xFFFDAD13)
        1 -> Color(0xFF8AACE1)
        2 -> Color(0xFFDFA777)
        else -> colors.outline
    }
    val context = LocalContext.current
    val preferences = LocalLiveEmotePreferences.current
    val quality = preferences.int("defaultPicQa", 10)
    val dimColor = preferences.long("reduceLuxColor", 0xffffffffL)
    val filter = if (colors.surface.luminance() < 0.5f && dimColor != 0xffffffffL)
        ColorFilter.tint(Color(dimColor), BlendMode.Modulate) else null
    val avatar = remember(context, entry.face, quality) {
        liveEmoteImageUrl(entry.face.orEmpty(), 10, quality)?.let {
            ImageRequest.Builder(context).data(it).crossfade(120).build()
        }
    }
    val open = entry.uid?.let { uid -> Modifier.clickable(role = Role.Button) { onUploader(uid) } } ?: Modifier
    Row(Modifier.fillMaxWidth().height(60.dp).then(open).padding(start = 10.dp, top = 9.dp, end = 16.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 1f)) {
            Text((index + 1).toString(), Modifier.width(32.dp), color = rankColor, textAlign = TextAlign.Center,
                fontSize = 16.sp, fontWeight = FontWeight.Bold, fontStyle = FontStyle.Italic)
        }
        AsyncImage(avatar, null, Modifier.size(42.dp).clip(CircleShape)
            .background(colors.inverseOnSurface.copy(alpha = 0.4f)), contentScale = ContentScale.Crop,
            placeholder = placeholder, error = placeholder, fallback = placeholder, colorFilter = filter)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(entry.name, style = MaterialTheme.typography.bodyMedium)
            entry.medal?.let { LiveMedalBadge(it) }
        }
        if (showScore) Text(entry.score.toString(), color = colors.outline, style = MaterialTheme.typography.bodyMedium)
    }
}
