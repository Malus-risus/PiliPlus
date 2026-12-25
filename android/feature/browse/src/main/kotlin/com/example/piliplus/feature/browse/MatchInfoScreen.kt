package com.example.piliplus.feature.browse

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MatchInfoScreen(
    repository: BiliRepository,
    cid: Long,
    onBack: () -> Unit,
    navigate: (String, Map<String, String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val model: MatchInfoViewModel = viewModel(key = "match-info:$cid") {
        MatchInfoViewModel(repository, cid)
    }
    val state by model.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("比赛详情") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { insets ->
        PullToRefreshBox(
            isRefreshing = state.commentsRefreshing,
            onRefresh = model::refreshComments,
            modifier = Modifier.fillMaxSize().padding(insets),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                item(key = "match-info") {
                    when {
                        state.infoLoading -> Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center,
                        ) { CircularProgressIndicator() }
                        state.infoError != null -> BrowseFeedError(
                            message = state.infoError,
                            onRetry = model::retryInfo,
                        )
                        else -> state.contest?.let { contest ->
                            MatchInfoCard(
                                contest = contest,
                                onLive = {
                                    matchLiveDestination(contest)?.let { (route, args) ->
                                        navigate(route, args)
                                    }
                                },
                                onReplay = {
                                    matchReplayDestination(contest.playback)?.let { (route, args) ->
                                        navigate(route, args)
                                    }
                                },
                            )
                        }
                    }
                }
                stickyHeader(key = "comment-header") {
                    MatchCommentHeader(
                        count = state.commentCount,
                        sort = state.commentSort,
                        onSort = model::toggleCommentSort,
                    )
                }
                when {
                    (state.commentsLoading || state.commentsRefreshing || state.infoLoading) && state.comments.isEmpty() -> item(key = "comments-loading") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                            contentAlignment = Alignment.Center,
                        ) { CircularProgressIndicator() }
                    }
                    state.commentsError != null && state.comments.isEmpty() -> item(key = "comments-error") {
                        BrowseFeedError(message = state.commentsError, onRetry = model::retryComments)
                    }
                    state.comments.isEmpty() && !state.infoLoading && state.infoError == null -> item(key = "comments-empty") {
                        BrowseFeedError(message = "还没有评论", onRetry = model::retryComments)
                    }
                    else -> {
                        items(state.comments, key = { it.id }) { comment ->
                            MatchCommentRow(comment)
                        }
                        state.commentsError?.let { message ->
                            item(key = "comments-more-error") {
                                BrowseFeedError(message = message, onRetry = model::retryComments)
                            }
                        }
                        if (state.commentsLoading && state.comments.isNotEmpty()) {
                            item(key = "comments-loading-more") {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                        } else if (state.hasMoreComments && state.commentsError == null && !state.commentsRefreshing) {
                            item(key = "comments-load-more") {
                                LaunchedEffect(state.comments.size) {
                                    model.loadMoreComments()
                                }
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("加载更多", color = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MatchInfoCard(contest: MatchContest, onLive: () -> Unit, onReplay: () -> Unit) {
    val homeTeam = contest.homeTeam
    val awayTeam = contest.awayTeam
    if (homeTeam == null || awayTeam == null) return
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        contest.season?.title?.let {
            Text(it, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        }
        val statusLine = matchStatusLine(contest)
        if (statusLine.isNotEmpty()) {
            Text(
                text = statusLine,
                modifier = Modifier.padding(top = 4.dp),
                fontSize = 13.sp,
                color = colors.outline,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(5.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            TeamInfo(homeTeam, Modifier.weight(1f))
            Text(
                text = matchScoreText(contest),
                modifier = Modifier.padding(horizontal = 12.dp),
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp,
                maxLines = 1,
            )
            TeamInfo(awayTeam, Modifier.weight(1f))
        }
        val replayVisible = matchReplayVisible(contest)
        val liveLabel = matchLiveButtonLabel(contest)
        if (replayVisible || liveLabel != null) {
            Row(
                modifier = Modifier.padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (replayVisible) MatchActionButton("回放", filled = false, onClick = onReplay)
                liveLabel?.let { label ->
                    MatchActionButton(label, filled = contest.contestStatus == 2, onClick = onLive)
                }
            }
        }
    }
}

@Composable
private fun MatchActionButton(label: String, filled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val padding = PaddingValues(horizontal = 16.dp)
    val shape = RoundedCornerShape(6.dp)
    if (filled) {
        FilledTonalButton(onClick = onClick, contentPadding = padding, shape = shape) { Text(label) }
    } else {
        OutlinedButton(
            onClick = onClick,
            contentPadding = padding,
            shape = shape,
            border = BorderStroke(1.dp, colors.outline),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurfaceVariant),
        ) { Text(label) }
    }
}

@Composable
private fun TeamInfo(team: MatchTeam, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val logo = matchTeamLogo(team)
        if (logo.isNotBlank()) {
            AsyncImage(
                model = logo,
                contentDescription = team.title ?: "战队图标",
                modifier = Modifier.size(50.dp),
                contentScale = ContentScale.Fit,
            )
        } else {
            Spacer(Modifier.size(50.dp))
        }
        team.title?.let {
            Text(it, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun MatchCommentHeader(count: Long, sort: Int, onSort: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .padding(start = 12.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${shortCount(count.coerceAtLeast(0))}条回复", modifier = Modifier.weight(1f))
        TextButton(onClick = onSort, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Icon(
                Icons.AutoMirrored.Filled.Sort,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.secondary,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = if (sort == 1) "最热" else "最新",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
    }
}

@Composable
private fun MatchCommentRow(comment: BrowseItem) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (comment.cover.isNotBlank()) {
            AsyncImage(
                model = comment.cover,
                contentDescription = null,
                modifier = Modifier.size(36.dp).clip(CircleShape),
                contentScale = ContentScale.Crop,
            )
        } else {
            Box(Modifier.size(36.dp).clip(CircleShape).background(colors.surfaceVariant))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = comment.title,
                    modifier = Modifier.weight(1f),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (comment.subtitle.isNotBlank()) {
                    Text(comment.subtitle, fontSize = 11.sp, color = colors.outline)
                }
            }
            if (comment.content.isNotBlank()) {
                Text(comment.content, modifier = Modifier.padding(top = 4.dp), fontSize = 14.sp)
            }
            if (comment.pictures.isNotEmpty()) {
                Row(
                    modifier = Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    comment.pictures.take(3).forEach { picture ->
                        AsyncImage(
                            model = picture,
                            contentDescription = null,
                            modifier = Modifier.size(72.dp).clip(RoundedCornerShape(4.dp)),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
        }
    }
}

internal data class MatchTeam(
    val title: String? = null,
    val logo: String? = null,
    val logoFull: String? = null,
)

internal data class MatchSeason(
    val title: String? = null,
    val logo: String? = null,
)

internal data class MatchContest(
    val id: Long? = null,
    val gameStage: String? = null,
    val stime: Long? = null,
    val homeScore: Int? = null,
    val awayScore: Int? = null,
    val liveRoom: Long? = null,
    val season: MatchSeason? = null,
    val homeTeam: MatchTeam? = null,
    val awayTeam: MatchTeam? = null,
    val contestStatus: Int? = null,
    val playback: String? = null,
)

private fun JsonObject.matchText(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.matchLong(key: String): Long? =
    matchText(key)?.toLongOrNull()

private fun JsonObject.matchInt(key: String): Int? =
    matchText(key)?.toIntOrNull()

private fun JsonObject.matchObject(key: String): JsonObject? =
    this[key] as? JsonObject

internal fun parseMatchContest(data: JsonObject): MatchContest? =
    (data["contest"] as? JsonObject)?.let(::parseContest)

internal fun parseSearchContest(raw: JsonObject): MatchContest {
    val fields = mapOf("ID" to "id", "gameStage" to "game_stage", "homeScore" to "home_score",
        "awayScore" to "away_score", "liveRoom" to "live_room", "homeTeam" to "home_team",
        "awayTeam" to "away_team", "contestStatus" to "contest_status")
    return parseContest(JsonObject(raw.mapKeys { (key, _) -> fields[key] ?: key }))
}

internal fun parseContest(raw: JsonObject): MatchContest = MatchContest(
    id = raw.matchLong("id"),
    gameStage = raw.matchText("game_stage")?.takeIf { it.isNotEmpty() },
    stime = raw.matchLong("stime"),
    homeScore = raw.matchInt("home_score"),
    awayScore = raw.matchInt("away_score"),
    liveRoom = raw.matchLong("live_room"),
    season = raw.matchObject("season")?.let {
        MatchSeason(title = it.matchText("title"), logo = it.matchText("logo"))
    },
    homeTeam = raw.matchObject("home_team")?.let {
        MatchTeam(title = it.matchText("title"), logo = it.matchText("logo"), logoFull = it.matchText("logoFull"))
    },
    awayTeam = raw.matchObject("away_team")?.let {
        MatchTeam(title = it.matchText("title"), logo = it.matchText("logo"), logoFull = it.matchText("logoFull"))
    },
    contestStatus = raw.matchInt("contest_status"),
    playback = raw.matchText("playback"),
)

internal fun matchTeamLogo(team: MatchTeam?): String {
    if (team == null) return ""
    val full = team.logoFull
    if (!full.isNullOrBlank()) return secureImage(full)
    val logo = team.logo
    if (logo.isNullOrBlank()) return ""
    return secureImage("https://i1.hdslb.com$logo")
}

internal fun matchScoreText(contest: MatchContest): String =
    if (contest.contestStatus == 1) "VS"
    else "${contest.homeScore ?: 0} : ${contest.awayScore ?: 0}"

internal fun formatMatchScheduleTime(seconds: Long): String {
    if (seconds == 0L) return ""
    return Instant.ofEpochSecond(seconds)
        .atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("yy-MM-dd HH:mm", Locale.ROOT))
}

internal fun matchStatusLine(
    contest: MatchContest,
    nowSeconds: Long = System.currentTimeMillis() / 1000,
): String {
    val stage = contest.gameStage.orEmpty()
    val detail = when (contest.contestStatus) {
        3 -> "    ${browsePubdate(contest.stime, nowSeconds)} 已结束"
        1 -> contest.stime?.let { "    ${formatMatchScheduleTime(it)}" }.orEmpty()
        else -> ""
    }
    return stage + detail
}

internal fun matchLiveButtonLabel(contest: MatchContest): String? = when {
    contest.contestStatus == 2 -> "观看直播"
    contest.liveRoom != null -> "直播间"
    else -> null
}

internal fun matchLiveDestination(contest: MatchContest): Pair<String, Map<String, String>>? =
    contest.liveRoom?.takeIf { it > 0 }?.let { "liveRoom" to mapOf("roomId" to it.toString()) }

internal fun matchReplayVisible(contest: MatchContest): Boolean =
    contest.contestStatus != 2 && !contest.playback.isNullOrBlank()

internal fun matchReplayDestination(playback: String?): Pair<String, Map<String, String>>? {
    val value = playback?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val target = searchLink(value) ?: return null
    val route = if (target.first == "videoV") "video" else target.first
    return route to target.second
}

internal data class MatchInfoUiState(
    val infoLoading: Boolean = true,
    val infoError: String? = null,
    val contest: MatchContest? = null,
    val comments: List<BrowseItem> = emptyList(),
    val commentCount: Long = 0,
    val commentsLoading: Boolean = false,
    val commentsRefreshing: Boolean = false,
    val commentsError: String? = null,
    val hasMoreComments: Boolean = false,
    val commentSort: Int = 1,
)

internal class MatchInfoViewModel(
    private val repository: BiliRepository,
    private val cid: Long,
) : ViewModel() {
    private val mutable = MutableStateFlow(MatchInfoUiState())
    val state = mutable.asStateFlow()
    private var infoJob: Job? = null
    private var commentsJob: Job? = null
    private var commentPage = 1
    private var commentOffset: String? = null

    init {
        loadInfo()
    }

    fun retryInfo() = loadInfo()

    fun refreshComments() = loadComments(refresh = true, pull = true)

    fun retryComments() = loadComments(refresh = true, pull = state.value.comments.isNotEmpty())

    fun toggleCommentSort() {
        val next = if (state.value.commentSort == 1) 0 else 1
        mutable.update { it.copy(commentSort = next) }
        loadComments(refresh = true)
    }

    fun loadMoreComments() {
        val current = state.value
        if (current.commentsLoading || current.commentsRefreshing || !current.hasMoreComments) return
        loadComments(refresh = false)
    }

    private fun loadInfo() {
        infoJob?.cancel()
        infoJob = viewModelScope.launch {
            mutable.update { it.copy(infoLoading = true, infoError = null) }
            if (cid <= 0) {
                mutable.update { it.copy(infoLoading = false, infoError = "比赛编号无效") }
                return@launch
            }
            try {
                val data = repository.api.get(
                    BiliEndpoints.matchInfo,
                    mapOf("cid" to cid, "platform" to 2),
                )
                val contest = parseMatchContest(data)
                loadComments(refresh = true)
                mutable.update { it.copy(infoLoading = false, infoError = null, contest = contest) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutable.update {
                    it.copy(infoLoading = false, infoError = failure.matchErrorMessage("比赛信息加载失败"))
                }
            }
        }
    }

    private fun loadComments(refresh: Boolean, pull: Boolean = false) {
        val current = state.value
        if (!refresh && (current.commentsLoading || current.commentsRefreshing || !current.hasMoreComments)) return
        if (refresh) {
            commentsJob?.cancel()
            commentPage = 1
            commentOffset = null
        }
        val page = if (refresh) 1 else commentPage
        val offset = if (refresh) null else commentOffset
        val sort = current.commentSort
        val previousCursor = offset?.let { mapOf("offset" to it) } ?: emptyMap()
        mutable.update { old ->
            old.copy(
                commentsLoading = !pull,
                commentsRefreshing = refresh && pull,
                commentsError = null,
                comments = if (refresh && !pull) emptyList() else old.comments,
                hasMoreComments = if (refresh && !pull) false else old.hasMoreComments,
            )
        }
        commentsJob = viewModelScope.launch {
            try {
                if (cid <= 0) throw IllegalArgumentException("比赛编号无效")
                val data = repository.replies(cid, page, 27, sort, offset)
                val raw = (BrowseParsers.objects(data, "top_replies") + BrowseParsers.objects(data, "replies"))
                    .distinctBy { firstText(it.str("rpid_str"), it.str("rpid")) }
                val args = mapOf("oid" to cid.toString(), "type" to "27", "sort" to sort.toString())
                val items = raw.map { BrowseParsers.reply(it, args) }
                val pageData = BrowsePaging.page(data, items, page, previousCursor = previousCursor)
                val next = pageData.cursor["offset"]
                val hasMore = items.isNotEmpty() && pageData.hasMore && !(next != null && next == offset)
                val count = matchCommentCount(data)
                mutable.update { old ->
                    old.copy(
                        comments = if (refresh) items else (old.comments + items).distinctBy { it.id },
                        commentCount = count ?: old.commentCount,
                        commentsLoading = false,
                        commentsRefreshing = false,
                        commentsError = null,
                        hasMoreComments = hasMore,
                    )
                }
                commentPage = page + 1
                commentOffset = next
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutable.update {
                    it.copy(
                        commentsLoading = false,
                        commentsRefreshing = false,
                        commentsError = failure.matchErrorMessage("评论加载失败"),
                    )
                }
            }
        }
    }

    private fun matchCommentCount(data: JsonObject): Long? {
        val text = firstText(
            data.obj("cursor").str("all_count"),
            data.obj("page").str("count"),
            data.obj("subject_control").str("count"),
            data.str("total"),
        )
        return text.toLongOrNull()?.takeIf { it >= 0 }
    }
}

private fun Throwable.matchErrorMessage(fallback: String): String =
    (this as? ApiException)?.message?.takeIf { it.isNotBlank() } ?: fallback
