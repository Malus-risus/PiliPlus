package com.example.piliplus.feature.tools

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.ViewColumn
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal typealias ToolNavigate = (String, Map<String, String>) -> Unit

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun MusicScreen(
    id: String, repository: BiliRepository?, settings: SettingsRepository?,
    navigate: ToolNavigate, onBack: (() -> Unit)?,
) {
    val context = LocalContext.current
    val model = viewModel<MusicViewModel>(key = "bgm:$id") {
        MusicViewModel(id, MusicRepository(repository ?: BiliRepository(BiliApiClient())), settings)
    }
    val state by model.state.collectAsStateWithLifecycle()
    ToolEvents(model.messages) { context.notice(it) }
    ToolEvents(model.videos) { navigate("/videoV", it) }
    val item = state.detail
    var related by rememberSaveable(id) { mutableStateOf(false) }
    var ratioDialog by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }
    val portrait = LocalConfiguration.current.orientation != Configuration.ORIENTATION_LANDSCAPE
    val scroll = rememberLazyListState()
    val threshold = with(LocalDensity.current) { 45.dp.roundToPx() }
    val showTitle by remember(scroll, threshold) {
        derivedStateOf { scroll.firstVisibleItemIndex > 0 || scroll.firstVisibleItemScrollOffset > threshold }
    }
    val opacity by animateFloatAsState(if (portrait && showTitle) 1f else 0f, tween(300))
    if (related && item != null) {
        BackHandler { related = false }
        MusicVideos(item, model, state) { related = false }
        return
    }
    Scaffold(topBar = {
        ToolBar(onBack, title = {
            if (item != null && opacity > 0f) Row(Modifier.alpha(opacity).padding(end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                MusicImage(item.cover, Modifier.size(36.dp), avatar = true)
                Text(item.title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }) {
            if (!portrait) IconButton(onClick = { ratioDialog = true }) {
                Icon(Icons.Outlined.ViewColumn, "页面比例调节", Modifier.size(19.dp))
            }
        }
    }) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            if (item == null) {
                if (!state.loading) Column(Modifier.verticalScroll(rememberScrollState())) {
                    ToolError(state.error ?: "没有数据", retry = model::load)
                }
                return@Box
            }
            val card: @Composable () -> Unit = {
                MusicCard(item, navigate, openCover = { preview = it }, related = { related = true })
            }
            Row(Modifier.fillMaxSize()) {
                if (!portrait) LazyColumn(Modifier.fillMaxWidth(state.ratio).fillMaxHeight()) {
                    item { card() }
                    item { HeatChart(item.heat) }
                }
                PullToRefreshBox(
                    isRefreshing = state.replyLoading && state.replies.isNotEmpty(),
                    onRefresh = { model.replies(refresh = true) }, modifier = Modifier.weight(1f).fillMaxHeight(),
                ) {
                    LazyColumn(state = scroll, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 100.dp)) {
                        if (portrait) {
                            item { card() }
                            item { HeatChart(item.heat) }
                        }
                        if (item.oid > 0) {
                            stickyHeader {
                                Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text("${musicCount(item.comments.coerceAtLeast(0))}条回复", Modifier.weight(1f))
                                    TextButton(onClick = { model.replies(refresh = true, changeSort = true) }) {
                                        Icon(Icons.AutoMirrored.Filled.Sort, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.secondary)
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (state.hot) "最热" else "最新", fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary)
                                    }
                                }
                            }
                            items(state.replies, key = { it.id }) { reply ->
                                MusicReplyRow(id, item, reply, model, navigate, { preview = it })
                            }
                            val replyError = state.replyError
                            when {
                                replyError != null -> item { ToolError(replyError, retry = { model.replies() }) }
                                state.replyLoading && state.replies.isEmpty() -> items(12) { MusicSkeleton(reply = true) }
                                state.replyLoading -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                                !state.end -> item { LaunchedEffect(state.replies.size) { model.replies() } }
                                state.replies.isEmpty() -> item { ToolError("还没有评论", retry = { model.replies(refresh = true) }) }
                            }
                        }
                    }
                }
            }
            AnimatedVisibility(visible = !scroll.lastScrolledForward || !scroll.canScrollBackward,
                modifier = Modifier.align(Alignment.BottomEnd),
                enter = slideInVertically { it }, exit = slideOutVertically { it }) {
                Column(horizontalAlignment = Alignment.End) {
                    if (item.oid > 0) FloatingActionButton(onClick = { model.compose() }, modifier = Modifier.padding(16.dp)) {
                        Icon(Icons.AutoMirrored.Filled.Reply, "回复")
                    }
                    if (state.showBar) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .08f))
                        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                            val outline = MaterialTheme.colorScheme.outline
                            TextButton(modifier = Modifier.weight(1f), onClick = {
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, musicShareUrl(id))
                                runCatching { context.startActivity(Intent.createChooser(send, null)) }.onFailure { context.notice("分享失败") }
                            }) {
                                Icon(Icons.Default.Share, null, Modifier.size(16.dp), tint = outline)
                                Spacer(Modifier.width(8.dp))
                                Text("分享", color = outline)
                            }
                            TextButton(modifier = Modifier.weight(1f), enabled = !state.busy, onClick = model::wish) {
                                val color = if (item.wished) MaterialTheme.colorScheme.primary else outline
                                Icon(if (item.wished) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                                    if (item.wished) "取消点赞" else "点赞", Modifier.size(16.dp), tint = color)
                                Spacer(Modifier.width(8.dp))
                                Text(item.wishes?.let(::musicCount) ?: "点赞", color = color)
                            }
                        }
                    }
                }
            }
            if (state.composer) MusicComposer(state, model)
            preview?.let { MusicPreview(it) { preview = null } }
        }
    }
    if (ratioDialog) Dialog(onDismissRequest = { ratioDialog = false }) {
        Slider(value = state.ratio, onValueChange = { model.ratio(it) }, valueRange = 0.1f..0.9f, steps = 79,
            onValueChangeFinished = { model.ratio(model.state.value.ratio, save = true) })
    }
}

@Composable
internal fun MusicImage(url: String, modifier: Modifier, avatar: Boolean = false) {
    AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = modifier.clip(if (avatar) CircleShape else RoundedCornerShape(6.dp)))
}

private fun Context.searchMusic(item: MusicDetail) {
    val intents = listOf(
        MediaStore.INTENT_ACTION_MEDIA_SEARCH,
        MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH,
    ).map { action ->
        Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addCategory(Intent.CATEGORY_DEFAULT)
            putExtra(SearchManager.QUERY, item.title)
            putExtra(MediaStore.EXTRA_MEDIA_TITLE, item.title)
            if (item.origin.isNotEmpty()) putExtra(MediaStore.EXTRA_MEDIA_ARTIST, item.origin)
            if (item.album.isNotEmpty()) putExtra(MediaStore.EXTRA_MEDIA_ALBUM, item.album)
        }
    }
    val opened = intents.any { intent ->
        runCatching { packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null }
            .getOrDefault(false) && runCatching { startActivity(intent) }.isSuccess
    }
    if (!opened) copyToolText(item.title)
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun MusicCard(item: MusicDetail, navigate: ToolNavigate, openCover: (String) -> Unit, related: () -> Unit) {
    val context = LocalContext.current
    val outline = MaterialTheme.colorScheme.outline
    Card(Modifier.fillMaxWidth().padding(8.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MusicImage(item.cover, Modifier.size(80.dp).clickable(enabled = item.cover.isNotBlank(), onClickLabel = "查看封面") { openCover(item.cover) })
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(item.title, Modifier.fillMaxWidth().combinedClickable(
                        onClick = { context.searchMusic(item) }, onLongClick = { context.copyToolText(item.title) },
                    ).basicMarquee(iterations = Int.MAX_VALUE, spacing = MarqueeSpacing(30.dp)),
                        style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        item.artists.forEach { artist ->
                            val click = Modifier.clickable {
                                if (artist.mid > 0) navigate("/member", mapOf("mid" to artist.mid.toString()))
                                else context.copyToolText(artist.name)
                            }
                            val label: @Composable () -> Unit = {
                                Text("${artist.identity}: ${artist.name}", style = MaterialTheme.typography.bodySmall)
                            }
                            if (artist.face.isNotEmpty()) Row(click, verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                MusicImage(artist.face, Modifier.size(15.dp), avatar = true)
                                label()
                            } else Box(click) { label() }
                        }
                        if (item.publish.isNotEmpty()) Text("发行日期：${item.publish}", style = MaterialTheme.typography.bodySmall, color = outline)
                    }
                    Spacer(Modifier.height(3.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        item.badges.forEach { MusicBadge(it) }
                        if (item.mv.isNotEmpty()) MusicBadge("看MV") { navigate("/videoV", item.mv) }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            SelectionContainer {
                Text(buildList {
                    if (item.origin.isNotEmpty()) add("原唱：${item.origin}")
                    if (item.album.isNotEmpty()) add("专辑：${item.album}")
                    if (item.source.isNotEmpty()) add("出处：${item.source}")
                }.joinToString("\n"), style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("热歌榜排名", style = MaterialTheme.typography.bodyMedium)
                MusicRank(item.lastHeat, "热度")
                MusicRank(item.plays, "总播放量")
                Row(Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = related).padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    MusicRank(item.relations, "使用稿件量")
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = outline)
                }
            }
        }
    }
}

@Composable
internal fun MusicBadge(text: String, click: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.clip(RoundedCornerShape(4.dp)).background(colors.secondaryContainer.copy(alpha = .5f))
        .then(if (click == null) Modifier else Modifier.clickable(onClick = click)).padding(horizontal = 3.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (click != null) Icon(Icons.Outlined.PlayCircleOutline, null, Modifier.size(11.dp), tint = colors.onSecondaryContainer)
        Text(text, color = colors.onSecondaryContainer, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 11.sp)
    }
}

@Composable
private fun MusicRank(count: Long, name: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(musicCount(count), style = MaterialTheme.typography.bodyMedium)
        Text(name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun HeatChart(days: List<SongHeat>) {
    if (days.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val dates = remember(days) {
        val format = DateTimeFormatter.ofPattern("MM-dd").withZone(ZoneId.systemDefault())
        days.map { format.format(Instant.ofEpochSecond(it.date)) }
    }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("近${days.size}日热度趋势", style = MaterialTheme.typography.titleMedium)
        Canvas(Modifier.padding(top = 12.dp, end = 22.dp).fillMaxWidth().aspectRatio(2f).semantics {
            contentDescription = days.indices.joinToString { "${dates[it]} ${days[it].heat}" }
        }) {
            val left = 55.dp.toPx()
            val bottom = size.height - 42.dp.toPx()
            if (size.width <= left || bottom <= 0f) return@Canvas
            val min = days.minOf { it.heat }.toDouble()
            val max = days.maxOf { it.heat }.toDouble()
            val w = size.width - left
            val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = scheme.onSurface.toArgb()
                textSize = 12.sp.toPx()
                textAlign = android.graphics.Paint.Align.RIGHT
            }
            val step = (days.size / (w / 42.dp.toPx()).coerceAtLeast(1f)).toInt().coerceAtLeast(1)
            val line = Path()
            for (i in 0..4) {
                val y = bottom * (4 - i) / 4
                drawLine(scheme.outline.copy(alpha = .35f), androidx.compose.ui.geometry.Offset(left, y),
                    androidx.compose.ui.geometry.Offset(size.width, y))
                if (max != min || i == 2) drawContext.canvas.nativeCanvas.drawText(
                    musicCount((min + (max - min) * i / 4).toLong()), left - 5.dp.toPx(), y + text.textSize / 3, text)
            }
            days.forEachIndexed { index, day ->
                val x = left + if (days.size == 1) w / 2 else w * index / days.lastIndex
                val y = if (max == min) bottom / 2 else bottom * ((max - day.heat) / (max - min)).toFloat()
                if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
                if (index % step == 0 || index == days.lastIndex) {
                    drawLine(scheme.outline.copy(alpha = .35f), androidx.compose.ui.geometry.Offset(x, 0f),
                        androidx.compose.ui.geometry.Offset(x, bottom))
                    rotate(-45f, androidx.compose.ui.geometry.Offset(x, bottom + 12.dp.toPx())) {
                        drawContext.canvas.nativeCanvas.drawText(dates[index], x, bottom + 12.dp.toPx(), text)
                    }
                }
            }
            drawPath(line, scheme.primary, style = Stroke(1.dp.toPx()))
            line.lineTo(size.width, bottom)
            line.lineTo(left, bottom)
            line.close()
            drawPath(line, Brush.verticalGradient(listOf(scheme.primary.copy(alpha = .5f), scheme.onPrimary.copy(alpha = .5f)), endY = bottom))
            drawRect(scheme.onSurface, topLeft = androidx.compose.ui.geometry.Offset(left, 0f),
                size = androidx.compose.ui.geometry.Size(w, bottom), style = Stroke(1.dp.toPx()))
        }
    }
}
