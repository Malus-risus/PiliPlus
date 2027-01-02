package com.example.piliplus.feature.browse
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
private const val PC_USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.2 Safari/605.1.15"
private val GUARD_PENDANTS = listOf(
    "https://i0.hdslb.com/bfs/live/a454275dea465ac15a03f121f0d7edaf96e30bcf.png",
    "https://i0.hdslb.com/bfs/live/3b46129e796df42ec7356fcba77c8a79d47db682.png",
    "https://i0.hdslb.com/bfs/live/80f732943cc3367029df65e267960d56736a82ee.png",
)
internal data class UpowerRankItem(val mid: Long, val nickname: String, val avatar: String, val day: Long)
internal data class UpowerLevel(val privilegeType: Int, val name: String, val memberTotal: Long)
internal data class SeasonSeriesItem(val seasonId: Long?, val seriesId: Long?, val name: String, val cover: String, val ptime: Long, val total: Long)
internal data class MemberArchive(val aid: Long, val bvid: String, val title: String, val cover: String, val pubdate: Long, val duration: Long, val views: Long, val danmaku: Long)
internal data class GuardItem(val uid: Long, val username: String, val face: String, val guardLevel: Int)
internal data class MemberPage<T>(val items: List<T>, val hasMore: Boolean = true, val total: Int? = null, val levels: List<UpowerLevel> = emptyList(), val leading: List<T> = emptyList())
internal data class PagerState<T>(val items: List<T> = emptyList(), val leading: List<T> = emptyList(), val loading: Boolean = false, val loadingMore: Boolean = false, val hasMore: Boolean = true, val error: String? = null, val levels: List<UpowerLevel> = emptyList(), val selection: Int? = null)
internal fun parseUpower(data: JsonObject) = MemberPage(
    items = data.list("rank_info").map { row -> UpowerRankItem(row.str("mid").toLongOrNull() ?: 0L, row.str("nickname"), secureImage(row.str("avatar")), row.str("day").toLongOrNull() ?: 0L) },
    hasMore = false, // Flutter UpowerRankController.getDataList sets isEnd = true after the first page.
    levels = data.list("level_info").map { row -> UpowerLevel(row.str("privilege_type").toIntOrNull() ?: 0, row.str("name"), row.str("member_total").toLongOrNull() ?: 0L) },
)
internal fun parseSeasonSeries(data: JsonObject): MemberPage<SeasonSeriesItem> {
    val root = data.obj("items_lists").takeIf { it.isNotEmpty() } ?: data
    val items = (root.list("seasons_list") + root.list("series_list")).mapNotNull { entry ->
        val meta = entry.obj("meta").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        SeasonSeriesItem(meta.str("season_id").toLongOrNull(), meta.str("series_id").toLongOrNull(), plainText(meta.str("name")), secureImage(meta.str("cover")), meta.str("ptime").toLongOrNull() ?: 0L, meta.str("total").toLongOrNull() ?: 0L)
    }
    return MemberPage(items, hasMore = items.isNotEmpty(), total = root.obj("page").str("total").toIntOrNull())
}
internal fun parseSeasonArchives(data: JsonObject): MemberPage<MemberArchive> {
    val rows = data.list("archives")
    return MemberPage(rows.map { row ->
        val stat = row.obj("stat")
        MemberArchive(row.str("aid").toLongOrNull() ?: 0L, row.str("bvid"), plainText(row.str("title")), secureImage(row.str("pic")), row.str("pubdate").toLongOrNull() ?: 0L, row.str("duration").toLongOrNull() ?: 0L, stat.str("view").toLongOrNull() ?: 0L, stat.str("danmaku").toLongOrNull() ?: 0L)
    }, hasMore = rows.isNotEmpty(), total = data.obj("page").str("total").toIntOrNull())
}
internal fun parseMemberGuard(data: JsonObject) = MemberPage(
    items = data.list("guard_top_list").map { row -> GuardItem(row.str("uid").toLongOrNull() ?: 0L, row.str("username"), secureImage(row.str("face")), row.str("guard_level").toIntOrNull() ?: 0) },
    hasMore = data.number("has_more") == 1L,
)
internal fun splitGuardPage(result: MemberPage<GuardItem>, page: Int): MemberPage<GuardItem> = if (page == 1) result.copy(items = result.items.drop(3), leading = result.items.take(3), hasMore = result.hasMore && result.items.size > 3) else result
internal class MemberPagerViewModel<T>(initialSelection: Int? = null, private val loader: suspend (Int, Int?) -> MemberPage<T>) : ViewModel() {
    private val mutable = MutableStateFlow(PagerState<T>(selection = initialSelection))
    val state = mutable.asStateFlow()
    private var nextPage = 1
    private var job: Job? = null
    init { refresh() }
    fun refresh() {
        job?.cancel(); nextPage = 1
        mutable.value = mutable.value.copy(loading = true, loadingMore = false, hasMore = true, error = null)
        load(1, false)
    }
    fun loadMore() {
        val current = mutable.value
        if (current.loading || current.loadingMore || !current.hasMore) return
        mutable.value = current.copy(loadingMore = true, error = null)
        load(nextPage, true)
    }
    fun retry() = if (nextPage > 1) loadMore() else refresh()
    fun selectFilter(value: Int?) {
        if (mutable.value.selection == value) return
        mutable.value = mutable.value.copy(selection = value, items = emptyList(), leading = emptyList()); refresh()
    }
    private fun load(page: Int, append: Boolean) {
        job = viewModelScope.launch {
            try {
                val result = loader(page, mutable.value.selection)
                val old = mutable.value; val items = if (append) old.items + result.items else result.items
                val more = pageHasMore(result, page, append, old.items.size)
                nextPage = page + 1
                mutable.value = old.copy(items = items, leading = if (append) old.leading else result.leading, loading = false, loadingMore = false, hasMore = more, error = null, levels = if (append) old.levels else result.levels.ifEmpty { old.levels })
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutable.value = mutable.value.copy(loading = false, loadingMore = false, error = failure.message?.takeIf(String::isNotBlank) ?: "加载失败，请重试") }
        }
    }
}
internal fun pageHasMore(result: MemberPage<*>, page: Int, append: Boolean, previousItems: Int = 0): Boolean { val count = if (append) previousItems + result.items.size else result.items.size + result.leading.size; return result.hasMore && (if (page == 1) result.items.isNotEmpty() || result.leading.isNotEmpty() else result.items.isNotEmpty()) && (result.total?.let { count < it } ?: true) }
internal class PagerFactory<R>(private val initialSelection: Int? = null, private val loader: suspend (Int, Int?) -> MemberPage<R>) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(MemberPagerViewModel::class.java))
        return MemberPagerViewModel<R>(initialSelection, loader) as T
    }
}
internal suspend fun loadUpowerPage(repo: BiliRepository, upMid: Long, page: Int, privilege: Int?): MemberPage<UpowerRankItem> {
    val params = buildMap<String, Any?> {
        put("up_mid", upMid); put("pn", page); put("ps", 100)
        privilege?.let { put("privilege_type", it) }
        put("mobi_app", "web"); put("web_location", 333.1196)
        repo.api.session.csrf?.takeIf { it.isNotBlank() }?.let { put("csrf", it) }
    }
    return parseUpower(repo.api.get(BiliEndpoints.upowerRank, params))
}
internal suspend fun loadSeasonSeriesPage(repo: BiliRepository, mid: Long, page: Int): MemberPage<SeasonSeriesItem> =
    parseSeasonSeries(repo.api.get(BiliEndpoints.seasonSeries, mapOf("mid" to mid, "page_num" to page, "page_size" to 10)))
internal suspend fun loadArchivePage(repo: BiliRepository, mid: Long, item: SeasonSeriesItem, page: Int, sort: Int?): MemberPage<MemberArchive> {
    val season = item.seasonId != null; val asc = sort == 1
    val params: Map<String, Any?> = if (season) mapOf(
        "mid" to mid, "season_id" to item.seasonId, "sort_reverse" to asc,
        "page_size" to 30, "page_num" to page, "web_location" to 333.1387,
    ) else mapOf(
        "mid" to mid, "series_id" to item.seriesId, "sort" to if (asc) "asc" else "desc",
        "ps" to 30, "pn" to page, "web_location" to 333.1387,
    )
    val headers = mapOf("User-Agent" to PC_USER_AGENT, "Referer" to "https://space.bilibili.com/$mid", "Origin" to "https://space.bilibili.com")
    return parseSeasonArchives(repo.api.get(if (season) BiliEndpoints.seasonArchives else BiliEndpoints.seriesArchives, params, headers = headers))
}
internal suspend fun loadMemberGuardPage(repo: BiliRepository, mid: Long, page: Int): MemberPage<GuardItem> =
    splitGuardPage(parseMemberGuard(repo.api.get(BiliEndpoints.memberGuard, mapOf("page" to page, "page_size" to 20, "ruid" to mid))), page)
@Composable fun UpowerRankScreen(repository: BiliRepository, upMid: Long, privilegeType: Int? = null, onBack: () -> Unit, navigate: (String, Map<String, String>) -> Unit, modifier: Modifier = Modifier) {
    val vm: MemberPagerViewModel<UpowerRankItem> = viewModel(key = "upower:$upMid:$privilegeType",
        factory = remember(repository, upMid, privilegeType) { PagerFactory<UpowerRankItem>(privilegeType) { page, privilege -> loadUpowerPage(repository, upMid, page, privilege) } })
    val state by vm.state.collectAsStateWithLifecycle()
    val content: @Composable () -> Unit = { Column(Modifier.fillMaxSize()) {
        if (privilegeType == null && state.levels.size > 1) UpowerTabs(state.levels, state.selection, vm::selectFilter)
        PagedList(state, vm, Modifier.weight(1f), itemKey = { it.mid }, row = { index, item -> UpowerRow(index + 1, item, navigate) })
    } }
    if (privilegeType != null) Box(modifier.fillMaxSize()) { content() }
    else Scaffold(modifier = modifier, topBar = { MemberTopBar("充电排行榜", onBack) {
        TextButton(onClick = { navigate("webview", mapOf("url" to "https://member.bilibili.com/mall/upower-pay?mid=$upMid&oid=$upMid")) }) { Text("充电") }
    } }) { padding -> Box(Modifier.fillMaxSize().padding(padding)) { content() } }
}
@Composable fun MemberSeasonSeriesScreen(repository: BiliRepository, mid: Long, onBack: () -> Unit, navigate: (String, Map<String, String>) -> Unit, modifier: Modifier = Modifier) {
    var selected by remember(mid) { mutableStateOf<SeasonSeriesItem?>(null) }
    val current = selected
    BackHandler(current != null) { selected = null }
    if (current != null) { SeasonArchiveScreen(repository, mid, current, { selected = null }, navigate, modifier); return }
    val vm: MemberPagerViewModel<SeasonSeriesItem> = viewModel(key = "season-series:$mid",
        factory = remember(repository, mid) { PagerFactory<SeasonSeriesItem> { page, _ -> loadSeasonSeriesPage(repository, mid, page) } })
    val state by vm.state.collectAsStateWithLifecycle()
    Scaffold(modifier = modifier, topBar = { MemberTopBar("合集与列表", onBack) }) { padding ->
        PagedList(state, vm, Modifier.fillMaxSize().padding(padding), itemKey = { it.seasonId ?: it.seriesId ?: it.name },
            row = { _, item -> CoverCard(item.cover, item.name, "${if (item.seasonId != null) "合集" else "列表"}: ${item.total}", browsePubdate(item.ptime), item.seasonId != null || item.seriesId != null) { selected = item } })
    }
}
@Composable fun MemberGuardScreen(repository: BiliRepository, mid: Long, onBack: () -> Unit, navigate: (String, Map<String, String>) -> Unit, modifier: Modifier = Modifier) {
    val vm: MemberPagerViewModel<GuardItem> = viewModel(key = "member-guard:$mid",
        factory = remember(repository, mid) { PagerFactory<GuardItem> { page, _ -> loadMemberGuardPage(repository, mid, page) } })
    val state by vm.state.collectAsStateWithLifecycle()
    Scaffold(modifier = modifier, topBar = { MemberTopBar("大航海", onBack) }) { padding ->
        PagedList(state, vm, Modifier.fillMaxSize().padding(padding), itemKey = { it.uid }, row = { _, item -> GuardRow(item, navigate) }, leading = { GuardPodium(it, navigate) })
    }
}
@Composable
private fun SeasonArchiveScreen(repository: BiliRepository, mid: Long, item: SeasonSeriesItem, onBack: () -> Unit, navigate: (String, Map<String, String>) -> Unit, modifier: Modifier) {
    val id = item.seasonId ?: item.seriesId ?: 0L
    val vm: MemberPagerViewModel<MemberArchive> = viewModel(key = "season-archives:$mid:$id",
        factory = remember(repository, mid, item) { PagerFactory<MemberArchive>(0) { page, sort -> loadArchivePage(repository, mid, item, page, sort) } })
    val state by vm.state.collectAsStateWithLifecycle()
    Scaffold(modifier = modifier, topBar = { MemberTopBar(item.name, onBack) {
        TextButton(onClick = { vm.selectFilter(if (state.selection == 1) 0 else 1) }) { Text(if (state.selection == 1) "倒序" else "默认") }
    } }) { padding -> PagedList(state, vm, Modifier.fillMaxSize().padding(padding), itemKey = { it.bvid.ifBlank { it.aid.toString() } }, row = { _, archive ->
        CoverCard(archive.cover, archive.title, if (archive.duration > 0) browseDuration(archive.duration) else "", "${shortCount(archive.views)}播放 · ${archive.danmaku}弹幕", archive.bvid.isNotBlank() || archive.aid > 0) { openArchive(navigate, archive) }
    }) }
}
@OptIn(ExperimentalMaterial3Api::class) @Composable
private fun MemberTopBar(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } }, actions = actions)
}
@Composable private fun UpowerTabs(levels: List<UpowerLevel>, selected: Int?, onSelect: (Int?) -> Unit) { LazyRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { itemsIndexed(levels) { index, level -> val active = if (index == 0) selected == null else selected == level.privilegeType; Text("${level.name}(${level.memberTotal})", Modifier.clip(RoundedCornerShape(20.dp)).background(if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent).clickable { onSelect(if (index == 0) null else level.privilegeType) }.padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 14.sp, color = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface) } } }
@Composable
private fun UpowerRow(rank: Int, item: UpowerRankItem, navigate: (String, Map<String, String>) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = item.mid > 0) { navigate("member", mapOf("mid" to item.mid.toString())) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(rank.toString(), Modifier.width(32.dp), color = when (rank) { 1 -> Color(0xFFFDAD13); 2 -> Color(0xFF8AACE1); 3 -> Color(0xFFDFA777); else -> MaterialTheme.colorScheme.outline }, fontSize = 16.sp, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold)
        AsyncImage(item.avatar, item.nickname, Modifier.size(38.dp).clip(CircleShape), contentScale = ContentScale.Crop); Spacer(Modifier.width(12.dp))
        Text(item.nickname, Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(item.day.toString(), fontSize = 14.sp, fontWeight = FontWeight.Bold); Text(" 天", fontSize = 13.sp)
    }
}
@Composable
private fun CoverCard(cover: String, title: String, badge: String, bottom: String, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp, vertical = 5.dp)) {
        Box(Modifier.width(160.dp).height(100.dp)) {
            AsyncImage(cover, title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (badge.isNotBlank()) Text(badge, Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color(0x66000000), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp), color = Color.White, fontSize = 11.sp)
        }
        Spacer(Modifier.width(10.dp)); Column(Modifier.weight(1f).height(100.dp)) {
            Text(title, fontSize = 14.sp, lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis); Spacer(Modifier.weight(1f))
            Text(bottom, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, maxLines = 1)
        }
    }
}
private fun openArchive(navigate: (String, Map<String, String>) -> Unit, item: MemberArchive) { val args = buildMap { if (item.bvid.isNotBlank()) put("bvid", item.bvid); if (item.aid > 0) put("aid", item.aid.toString()) }; if (args.isNotEmpty()) navigate("video", args) }
@Composable
private fun GuardPodium(items: List<GuardItem>, navigate: (String, Map<String, String>) -> Unit) {
    Row(Modifier.fillMaxWidth()) { listOf(1 to 42, 0 to 50, 2 to 42).forEach { (index, size) ->
        val item = items.getOrNull(index)
        Box(Modifier.weight(1f)) { if (item != null) Column(Modifier.fillMaxWidth().clickable(enabled = item.uid > 0) { navigate("member", mapOf("mid" to item.uid.toString())) }.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.height(68.dp), contentAlignment = Alignment.BottomCenter) { GuardAvatar(item.face, item.guardLevel, size.dp) }
            Text(item.username, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } }
    } }
}
@Composable private fun GuardRow(item: GuardItem, navigate: (String, Map<String, String>) -> Unit) { Row(Modifier.fillMaxWidth().clickable(enabled = item.uid > 0) { navigate("member", mapOf("mid" to item.uid.toString())) }.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) { GuardAvatar(item.face, item.guardLevel, 32.dp); Spacer(Modifier.width(12.dp)); Text(item.username, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
@Composable private fun GuardAvatar(face: String, level: Int, size: Dp) { Box(Modifier.size(size), contentAlignment = Alignment.Center) { AsyncImage(secureImage(face), null, Modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop); GUARD_PENDANTS.getOrNull(level - 1)?.let { AsyncImage(it, null, Modifier.requiredSize(size * 1.35f)) } } }
@OptIn(ExperimentalMaterial3Api::class) @Composable
private fun <T> PagedList(state: PagerState<T>, vm: MemberPagerViewModel<T>, modifier: Modifier = Modifier, itemKey: (T) -> Any, row: @Composable (Int, T) -> Unit, leading: @Composable (List<T>) -> Unit = {}) {
    PullToRefreshBox(isRefreshing = state.loading && (state.items.isNotEmpty() || state.leading.isNotEmpty()), onRefresh = vm::refresh, modifier = modifier.fillMaxSize()) {
        when {
            state.loading && state.items.isEmpty() && state.leading.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            state.error != null && state.items.isEmpty() && state.leading.isEmpty() -> MemberMessage(state.error.orEmpty(), Modifier.fillMaxSize(), vm::retry)
            state.items.isEmpty() && state.leading.isEmpty() && !state.loading -> MemberMessage("", Modifier.fillMaxSize(), vm::retry)
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (state.leading.isNotEmpty()) item(key = "leading") { leading(state.leading) }
                itemsIndexed(state.items, key = { index, item -> "$index:${itemKey(item)}" }) { index, item -> row(index, item) }
                if (state.hasMore && state.error == null) item(key = "more") {
                    LaunchedEffect(state.items.size, state.leading.size) { vm.loadMore() }
                    Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
                }
                state.error?.let { message -> item(key = "error") { Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.error); TextButton(onClick = vm::retry) { Text("重试") }
                } } }
                if (!state.hasMore && state.items.isNotEmpty() && state.error == null) item(key = "end") { Text("已经到底了", Modifier.fillMaxWidth().padding(12.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}
@Composable private fun MemberMessage(message: String, modifier: Modifier = Modifier, retry: () -> Unit) { Column(modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { SelectionContainer { Text(message.ifBlank { "没有数据" }, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center) }; TextButton(onClick = retry) { Text("点击重试") } } }
