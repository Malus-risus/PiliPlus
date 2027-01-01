package com.example.piliplus.feature.player

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.AsyncImage
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@UnstableApi
@Composable
fun AudioScreen(
    repository: BiliRepository,
    settingsRepository: SettingsRepository,
    bvid: String,
    onBack: () -> Unit = {},
    cid: Long? = null,
    progressStore: PlaybackProgressStore? = null,
    preferences: PlayerPreferences = PlayerPreferences(),
    modifier: Modifier = Modifier,
    startMs: Long? = null,
    oid: Long? = null,
    memberId: Long? = null,
    onNavigate: ((String, Map<String, String>) -> Unit)? = null,
    accountId: String? = null,
    actionRepository: BiliRepository = repository,
    ownsMain: () -> Boolean = { true },
    folderOwner: String? = accountId,
    onCreateFavoriteFolder: (() -> Unit)? = null,
    folderResult: Map<String, String>? = null,
    onFolderResultConsumed: () -> Unit = {},
    shareToMessage: (@Composable (JsonObject, () -> Unit) -> Unit)? = null,
) {
    val context = LocalContext.current
    val settings: PlayerSettingsViewModel = viewModel(key = "player-settings", factory = PlayerSettingsViewModel.factory(settingsRepository))
    val saved by settings.state.collectAsStateWithLifecycle()
    val settingsError by settings.error.collectAsStateWithLifecycle()
    val wifi = remember(context) { context.playerOnWifi() }
    val audioQuality = saved.int(if (wifi) "defaultAudioQa" else "defaultAudioQaCellular", if (wifi) preferences.audioQuality else 30280)
    val resolvedPreferences = preferences.withSettings(saved)
    val identity = oid?.let { "au$it-$memberId" } ?: bvid
    val model: AudioPlaybackViewModel = viewModel(key = "audio-$identity", factory = AudioPlaybackViewModel.factory(repository, settingsRepository))
    val ui by model.state.collectAsStateWithLifecycle()
    val actionsModel = viewModel(key = "audio-actions-$accountId-$identity") {
        VideoActionsViewModel(actionRepository, folderOwner, ownsMain)
    }
    val actions = key(actionsModel) { actionsModel.state.collectAsStateWithLifecycle() }.value
    val actionListener = remember(actionRepository, settingsRepository) {
        AudioListenerRepository(actionRepository.api, settingsRepository::deviceBuvid)
    }
    val ownershipToken = remember(model) { java.util.UUID.randomUUID().toString() }
    val activeOwner by PlaybackTransport.owners.collectAsStateWithLifecycle()
    var ownsCurrentMedia by remember(model) { mutableStateOf(model.lastOwnershipToken != null && PlaybackTransport.ownerToken == model.lastOwnershipToken) }
    var controller by remember(model) { mutableStateOf<MediaController?>(null) }
    var activeBvid by rememberSaveable(identity, cid) { mutableStateOf(if (oid == null) bvid else "") }
    var selectedCid by rememberSaveable(identity, cid) { mutableLongStateOf(oid ?: cid ?: 0) }
    var selectedSubId by rememberSaveable(identity, cid) { mutableLongStateOf(if (oid != null && cid != null && cid != oid) cid else 0) }
    var source by remember(model) { mutableStateOf(model.configuredSource) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var appliedReload by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var repeat by rememberSaveable(bvid) { mutableIntStateOf(audioRepeatMode(saved.int("audioPlayMode", 1))) }
    var speed by rememberSaveable(bvid) { mutableFloatStateOf(1f) }
    var position by remember { mutableLongStateOf(0) }
    var duration by remember { mutableLongStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var seekTarget by remember { mutableStateOf<Long?>(null) }
    var playlistDialog by remember { mutableStateOf(false) }
    var repeatDialog by remember { mutableStateOf(false) }
    var timerDialog by remember { mutableStateOf(false) }
    var stopAt by rememberSaveable(bvid) { mutableLongStateOf(0) }
    var waitForCompletion by rememberSaveable(bvid) { mutableStateOf(false) }
    var timerWaiting by rememberSaveable(bvid) { mutableStateOf(false) }
    var minutes by remember { mutableStateOf("15") }
    var orderMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var shareDialog by remember { mutableStateOf(false) }
    var messageShare by remember(identity, accountId) { mutableStateOf<JsonObject?>(null) }
    var volumeDialog by remember { mutableStateOf(false) }
    var infoDialog by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val detail = ui.detail
    val playlist = remember(ui.playlist, ui.auPage) {
        ui.auPage?.items?.map { VideoPlaylistItem("", it.oid, it.detail.text("title")) } ?: ui.playlist
    }

    fun mediaId(media: PlaybackSource) = if (oid == null) media.downloadId
        else if (selectedSubId > 0) "au-${media.cid}-$selectedSubId" else "au-${media.cid}"

    fun ownsPlayer(): Boolean = ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken &&
        isPlaybackMedia(controller?.currentMediaItem?.mediaId, source?.let(::mediaId).orEmpty())
    fun selectPlayback(item: VideoPlaylistItem) { activeBvid = item.bvid; selectedCid = item.cid; selectedSubId = 0 }
    fun movePlayback(direction: Int) {
        val index = playlist.indexOfFirst { it.cid == source?.cid && it.bvid == source?.bvid }
        val next = adjacentPlaybackIndex(index, playlist.size, direction, cycle = false)
        if (next != null) selectPlayback(playlist[next])
    }
    fun completePlayback() {
        val player = controller ?: return
        if (!ownsPlayer()) return
        if (timerWaiting) { player.pause(); timerWaiting = false; return }
        val completion = playbackCompletion(repeat, playlist.indexOfFirst { it.cid == source?.cid && it.bvid == source?.bvid }, playlist.size, allowRelated = false)
        if (completion.replay) { player.seekTo(0); player.play() }
        else completion.index?.let { selectPlayback(playlist[it]) }
    }
    fun navigate(route: String, arguments: Map<String, String>) {
        if (ownsPlayer()) controller?.pause()
        if (onNavigate != null) return onNavigate(route, arguments)
        val uri = Uri.Builder().scheme("piliplus").authority(route).apply { arguments.forEach { (key, value) -> appendQueryParameter(key, value) } }.build()
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage(context.packageName))
    }
    val currentCompletion by rememberUpdatedState({ completePlayback() })

    DisposableEffect(ownershipToken) {
        model.onPlaybackAttached(ownershipToken)
        PlaybackTransport.ownerToken = ownershipToken
        onDispose {
            controller?.let { player ->
                val media = source ?: model.configuredSource
                if (media != null && ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken && isPlaybackMedia(player.currentMediaItem?.mediaId, mediaId(media))) {
                    player.recordProgress(saveLocal = true)
                    model.playbackIntent.onDetached(player.playWhenReady)
                    if (context.activity()?.isChangingConfigurations != true) {
                        player.pause()
                        PlaybackTransport.history = null
                        PlaybackTransport.stopAtMs = 0
                    }
                }
                player.release()
            }
        }
    }
    LaunchedEffect(reload) {
        withContext(Dispatchers.Main.immediate) {
            if (controller != null || PlaybackTransport.ownerToken != ownershipToken) return@withContext
            try {
                val connected = mediaController(context)
                if (PlaybackTransport.ownerToken == ownershipToken) controller = connected else connected.release()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "播放器连接失败" }
        }
    }
    DisposableEffect(controller) {
        val player = controller
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(playbackState: Int) {
                buffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_ENDED) currentCompletion()
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { if (ownsPlayer()) model.playbackIntent.onPlayWhenReadyChanged(playWhenReady) }
            override fun onPlayerError(exception: PlaybackException) { if (ownsPlayer()) error = "音频播放失败 ${exception.errorCodeName} · ${exception.message.orEmpty()}" }
        }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    LaunchedEffect(identity, activeBvid, selectedCid, preferences.videoQuality, reload, selectedSubId) {
        if (oid != null) model.loadAu(selectedCid, memberId, startMs, reload != appliedReload,
            selectedSubId.takeIf { it > 0 }, mainKey = accountId)
        else model.load(activeBvid, selectedCid, preferences.videoQuality, force = reload != appliedReload, startMs = startMs, initialCid = cid)
        appliedReload = reload
    }
    LaunchedEffect(saved.int("audioPlayMode", 1)) { repeat = audioRepeatMode(saved.int("audioPlayMode", 1)) }
    LaunchedEffect(controller, ui.source, ui.loading, audioQuality, reload, selectedSubId) {
        val player = controller ?: return@LaunchedEffect
        val media = ui.source ?: return@LaunchedEffect
        if (ui.loading || ui.error != null || PlaybackTransport.ownerToken != ownershipToken || media.bvid != activeBvid || selectedCid > 0 && media.cid != selectedCid) return@LaunchedEffect
        withContext(Dispatchers.Main.immediate) {
        loading = true; error = null
        try {
            val track = requireNotNull(selectAudioTrack(media.audio, audioQuality)) { "该视频没有独立音频轨道" }
            val previous = source ?: model.configuredSource
            val previousMatches = ownsCurrentMedia && previous != null && isPlaybackMedia(player.currentMediaItem?.mediaId, mediaId(previous))
            if (previousMatches) player.recordProgress(saveLocal = true)?.await()
            if (PlaybackTransport.ownerToken != ownershipToken) return@withContext
            val previousPosition = player.currentPosition.takeIf {
                previousMatches && previous != null && previous.cid == media.cid && previous.bvid == media.bvid &&
                    isPlaybackMedia(player.currentMediaItem?.mediaId, mediaId(previous))
            }
            PlaybackTransport.headers = model.audioHeaders(media, track.url)
            PlaybackTransport.offlineOnly = false
            val history = if (oid == null) PlaybackHistory(progressStore, null, player.continuingHistory(previousPosition)) else null
            PlaybackTransport.history = history
            val item = MediaItem.Builder().setMediaId(mediaId(media)).setUri(track.url)
                .setMimeType(track.mime.takeIf { it.startsWith("audio/") })
                .setMediaMetadata(MediaMetadata.Builder().setTitle(media.title).setArtist(media.ownerName)
                    .setArtworkUri(media.cover.takeIf(String::isNotBlank)?.let(Uri::parse))
                    .setExtras(android.os.Bundle().apply {
                        if (oid == null) { putString("bvid", media.bvid); putLong("cid", media.cid) }
                        putString("cover", media.cover)
                    }).build())
                .build().withPlaybackTimeline(PlaybackTimeline(declaredDurationMs = media.durationMs))
            val configuration = VideoPlaybackConfiguration(mediaId(media), 0, audioQuality, emptyList())
            val shouldPlay = model.playbackIntent.shouldPlay(configuration, player.currentMediaItem?.mediaId.takeIf { ownsCurrentMedia }, player.playWhenReady)
            check(player.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM)) { "播放器不支持设置播放流" }
            player.setPlaybackSpeed(speed); player.repeatMode = Player.REPEAT_MODE_OFF
            player.setMediaItem(history?.tag(item) ?: item, model.resolveStartPosition(history?.pausedMs ?: previousPosition, media))
            player.playWhenReady = shouldPlay; player.prepare()
            source = media; ownsCurrentMedia = true
            model.onMediaConfigured(media, configuration, shouldPlay)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "音频播放失败" }
        finally { loading = false }
        }
    }
    LaunchedEffect(controller, activeOwner, source) {
        withContext(Dispatchers.Main.immediate) {
            val player = controller ?: return@withContext
            if (!ownsPlayer()) return@withContext
            playing = player.isPlaying
            while (isActive && ownsPlayer()) {
                position = player.currentPlaybackPositionMs() ?: 0
                duration = player.completePlaybackDurationMs()
                delay(100)
            }
        }
    }
    LaunchedEffect(controller, source, stopAt, activeOwner, waitForCompletion) {
        withContext(Dispatchers.Main.immediate) {
            val player = controller ?: return@withContext
            if (!ownsPlayer()) return@withContext
            PlaybackTransport.stopAtMs = if (waitForCompletion) 0 else stopAt
            if (stopAt <= 0) return@withContext
            val deadline = stopAt
            delay((deadline - System.currentTimeMillis()).coerceAtLeast(0))
            if (!ownsPlayer()) return@withContext
            PlaybackTransport.stopAtMs = 0
            if (waitForCompletion) { if (player.isPlaying) timerWaiting = true } else player.pause()
            stopAt = 0
        }
    }
    LaunchedEffect(actionsModel, detail, ui.au, ui.source) {
        val aid = ui.au?.oid ?: detail?.number("aid") ?: return@LaunchedEffect
        if (aid > 0 && ui.source?.bvid == activeBvid) actionsModel.bind(activeBvid, aid,
            detail?.number("copyright", 1)?.toInt() ?: 1, ui.au, actionListener,
            auOwned = accountId != null && ui.au?.mainKey == accountId)
    }
    LaunchedEffect(ui.notice) { ui.notice?.let { snackbar.showSnackbar(it); model.clearNotice() } }
    LaunchedEffect(actionsModel, actions.notice) {
        actions.notice?.let { if (actionsModel.ownsMain()) snackbar.showSnackbar(it); actionsModel.clearNotice() }
    }
    LaunchedEffect(settingsError) { settingsError?.let { snackbar.showSnackbar(it); settings.clearError() } }

    val au = ui.au
    val current = source
    val owner = detail?.obj("owner")
    val stat = actions.auStat?.takeIf { actions.au == au } ?: detail?.obj("stat")
    val colors = MaterialTheme.colorScheme
    val modes = listOf(Icons.Default.Pause, Icons.Default.KeyboardDoubleArrowRight, Icons.Default.PlayCircleOutline, Icons.Default.Sync)
    @Composable
    fun information() {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
            current?.cover?.takeIf(String::isNotBlank)?.let { url ->
                AsyncImage(https(url), "封面", Modifier.align(Alignment.CenterHorizontally)
                    .size(if (oid == null) 302.dp else 170.dp, 170.dp).clip(MaterialTheme.shapes.medium)
                    .clickable { preview = true }, contentScale = ContentScale.Crop)
            }
            SelectionContainer { Text(detail?.text("title").orEmpty(), fontSize = 16.sp, lineHeight = 27.sp, modifier = Modifier.padding(vertical = 12.dp)) }
            current?.pageTitle?.takeIf { it != current.videoTitle }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (owner != null && owner.text("name").isNotBlank()) {
                Row(Modifier.clickable(enabled = owner.number("mid") > 0) { navigate("member", mapOf("mid" to owner.number("mid").toString())) },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    owner.text("face").takeIf(String::isNotBlank)?.let { AsyncImage(https(it), null, Modifier.size(22.dp).clip(CircleShape)) }
                    Text(owner.text("name"))
                }
                Spacer(Modifier.height(10.dp))
            }
            if (detail != null) {
                val id = detail.text("displayedOid").ifBlank { au?.let { "au${it.oid}" } ?: activeBvid }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Headphones, null, Modifier.size(14.dp), tint = colors.outline)
                    Text(" ${mediaCount(stat?.number("view") ?: 0)}   ${mediaDate(detail.number("pubdate"))}   ", fontSize = 13.sp, color = colors.outline)
                    Text(id, Modifier.clickable { context.copyPlayerText(id) }, color = colors.secondary, fontSize = 13.sp)
                }
                if (detail.text("desc").isNotBlank()) SelectionContainer { Text(detail.text("desc"), Modifier.padding(top = 10.dp)) }
            }
        }
    }

    @Composable
    fun controls() {
        Column {
            if (detail != null && stat != null) Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                val enabled = !ui.loading && !actions.loading && !actions.busy && actions.au == au &&
                    actions.aid == (au?.oid ?: detail.number("aid"))
                fun count(key: String, delta: Int = 0) = mediaCount((stat.number(key) + delta).coerceAtLeast(0))
                fun changed(flag: String, selected: Boolean) = when {
                    au == null || actions.auStat == null || stat.flag(flag) == selected -> 0
                    selected -> 1
                    else -> -1
                }
                @Composable
                fun RowScope.action(icon: ImageVector, label: String, text: String, active: Boolean = false,
                    longPress: (() -> Unit)? = null, click: () -> Unit) {
                    val tint = if (active) colors.primary else colors.onSurfaceVariant
                    key(actions.binding) {
                        Column(Modifier.weight(1f).fillMaxHeight().combinedClickable(enabled = enabled, onClick = click, onLongClick = longPress),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(icon, label, tint = tint)
                            Text(text, style = MaterialTheme.typography.labelMedium, color = tint)
                        }
                    }
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    TripleLikeButton(actionsModel, actions, enabled, count("like", changed("hasLike", actions.liked))) {}
                }
                action(Icons.Default.MonetizationOn, "投币", count("coin", if (au != null && !stat.flag("hasCoin")) actions.paidCoins else 0),
                    actions.paidCoins > 0) { actionsModel.forMedia(actions)?.showCoins() }
                val quick = saved.bool("enableQuickFav")
                action(if (actions.favorited) Icons.Default.Star else Icons.Outlined.StarBorder, "收藏",
                    actions.favoriteCount(stat.number("favorite"), audio = true), actions.favorited,
                    if (quick) ({ actionsModel.forMedia(actions)?.showFavorites() }) else null) {
                    actionsModel.forMedia(actions)?.showFavorites(quick, saved.long("quickFavId").takeIf { it > 0 },
                        settings.onInvalidQuickFavorite(actionsModel.ownsMain))
                }
                action(Icons.Default.ChatBubbleOutline, "评论", count("reply")) {
                    navigate("reply", mapOf("oid" to actions.aid.toString(), "type" to if (au == null) "1" else "14"))
                }
                action(Icons.Default.Share, "分享", count("share")) { shareDialog = true }
                if (detail.number("mvAid") > 0 && detail.number("mvCid") > 0) {
                    action(Icons.Default.PlayCircleOutline, "看MV", "看MV") {
                        navigate("video", mapOf("aid" to detail.number("mvAid").toString(), "cid" to detail.number("mvCid").toString()))
                    }
                }
            }
            Spacer(Modifier.height(25.dp))
            Slider((seekTarget ?: position).toFloat().coerceIn(0f, duration.coerceAtLeast(1).toFloat()), { seekTarget = it.toLong() },
                modifier = Modifier.height(16.dp),
                onValueChangeFinished = { if (ownsPlayer()) seekTarget?.let { controller?.seekPlaybackPosition(it) }; seekTarget = null },
                valueRange = 0f..duration.coerceAtLeast(1).toFloat(), enabled = ownsPlayer() && duration > 0)
            Row(Modifier.fillMaxWidth().height(30.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                if (current != null) {
                    Text(formatPlaybackTime(seekTarget ?: position), color = colors.outline, fontSize = 13.sp)
                    Text(formatPlaybackTime(duration), color = colors.outline, fontSize = 13.sp)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { repeatDialog = true }) { Icon(modes[repeat], "播放设置", Modifier.size(26.dp)) }
                IconButton(onClick = { movePlayback(-1) }, enabled = ownsPlayer()) { Icon(Icons.Default.SkipPrevious, "上一首", Modifier.size(40.dp)) }
                IconButton(onClick = { if (ownsPlayer()) controller?.let { if (it.isPlaying) it.pause() else { if (it.playbackState == Player.STATE_ENDED) it.seekTo(0); it.play() } } }, enabled = ownsPlayer()) {
                    Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "暂停" else "播放", Modifier.size(40.dp))
                }
                IconButton(onClick = { movePlayback(1) }, enabled = ownsPlayer()) { Icon(Icons.Default.SkipNext, "下一首", Modifier.size(40.dp)) }
                IconButton(onClick = { playlistDialog = true }, enabled = playlist.isNotEmpty()) { Icon(Icons.Default.Menu, "播放列表", Modifier.size(26.dp)) }
            }
            if (buffering) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
    Scaffold(modifier = modifier, snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        TopAppBar(title = {}, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            actions = {
                if (oid != null) Box {
                    IconButton(onClick = { orderMenu = true }, enabled = au != null && !ui.paging) { Icon(Icons.Default.Sort, "排序", Modifier.size(22.dp)) }
                    DropdownMenu(orderMenu, { orderMenu = false }) {
                        listOf("无序", "正序", "倒序", "随机").forEachIndexed { index, text ->
                            DropdownMenuItem(text = { Text(text, color = if (index == ui.order) colors.primary else colors.onSurface) },
                                onClick = { orderMenu = false; model.loadPage(false, index, accountId) })
                        }
                    }
                }
                IconButton(onClick = { timerDialog = true }) { Icon(Icons.Default.Schedule, "定时关闭", Modifier.size(22.dp)) }
                IconButton(onClick = { moreMenu = true }, enabled = ownsPlayer() || (oid == null && detail != null)) { Icon(Icons.Default.MoreVert, "更多", Modifier.size(22.dp)) }
            })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp).padding(bottom = 30.dp)) {
            if (loading || ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            (error ?: ui.error)?.let { Text(it, color = colors.error); TextButton(onClick = { reload++ }) { Text("重试") } }
            BoxWithConstraints(Modifier.weight(1f)) {
                if (maxWidth > maxHeight) Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { information() }
                    Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) { controls() }
                } else Column(Modifier.fillMaxSize()) { Box(Modifier.weight(1f).padding(bottom = 10.dp)) { information() }; controls() }
            }
        }
    }
    VideoActionsDialogs(actionsModel, actions, resolvedPreferences.coinWithLike, saved.feedBackEnable,
        onCreateFavoriteFolder, folderResult, onFolderResultConsumed) {
        settings.set("coinWithLike", JsonPrimitive(it))
    }
    if (preview && current != null) PlayerArtwork(current.cover) { preview = false }
    if (playlistDialog) ModalBottomSheet(onDismissRequest = { playlistDialog = false }) {
        val listState = rememberLazyListState(playlist.indexOfFirst { it.cid == current?.cid }.coerceAtLeast(0))
        val page = ui.auPage
        PullToRefreshBox(isRefreshing = ui.paging && page?.prev != null, onRefresh = { model.loadPage(true, mainKey = accountId) },
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
        LazyColumn(Modifier.fillMaxWidth(), state = listState) {
            items(playlist, key = { "${it.bvid}-${it.cid}" }) { item ->
                val selected = current != null && item.cid == current.cid && item.bvid == current.bvid
                val auItem = ui.auPage?.items?.firstOrNull { it.oid == item.cid }
                val parts = auItem?.detail?.objects("parts").orEmpty()
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().height(45.dp).clickable { if (!selected || selectedSubId > 0) selectPlayback(item); playlistDialog = false }
                        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (selected) Icon(Icons.Default.Equalizer, "正在播放", Modifier.size(16.dp), tint = colors.primary)
                        Text(item.title, modifier = Modifier.weight(1f), color = if (selected) colors.primary else colors.onSurface,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                        if (!selected && au != null) IconButton(onClick = { model.removeSong(item.cid) }) { Icon(Icons.Default.Clear, "移除", Modifier.size(18.dp)) }
                    }
                    if (parts.size > 1) parts.forEach { part ->
                        val partSubId = part.number("subId")
                        val partSelected = selected && (if (selectedSubId > 0) selectedSubId == partSubId else auItem?.subId == partSubId)
                        Row(Modifier.fillMaxWidth().height(45.dp).clickable {
                            if (!partSelected) {
                                activeBvid = item.bvid
                                selectedCid = item.cid
                                selectedSubId = partSubId
                            }
                            playlistDialog = false
                        }.padding(start = 48.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (partSelected) Icon(Icons.Default.Equalizer, "正在播放", Modifier.size(16.dp), tint = colors.primary)
                            Text(part.text("title").ifBlank { item.title }, modifier = Modifier.weight(1f),
                                color = if (partSelected) colors.primary else colors.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                        }
                    }
                }
            }
            if (page?.next != null) item {
                LaunchedEffect(page.next) { model.loadPage(false, mainKey = accountId) }
                if (ui.paging) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        }
        HorizontalDivider()
        TextButton(onClick = { playlistDialog = false }, modifier = Modifier.fillMaxWidth().height(45.dp)) { Text("关闭", color = colors.outline) }
    }
    if (repeatDialog) ModalBottomSheet(onDismissRequest = { repeatDialog = false }) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("播放倍速($speed)")
            Slider(speed.coerceIn(0.5f, 2f), { speed = kotlin.math.round(it * 10) / 10 }, onValueChangeFinished = { if (ownsPlayer()) controller?.setPlaybackSpeed(speed) }, valueRange = 0.5f..2f, steps = 14)
            Text("播放模式")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                PlaybackRepeatMode.entries.take(4).forEach { mode ->
                    val tint = if (repeat == mode.ordinal) colors.primary else colors.outline
                    Column(Modifier.clickable {
                        if (repeat != mode.ordinal) { repeat = mode.ordinal; settings.set("audioPlayMode", JsonPrimitive(repeat)) }
                        repeatDialog = false
                    }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(modes[mode.ordinal], null, Modifier.size(40.dp).padding(7.dp), tint = tint)
                        Text(mode.label, color = tint, fontSize = 13.sp)
                    }
                }
            }
        }
    }
    if (moreMenu) ModalBottomSheet(onDismissRequest = { moreMenu = false }) {
        if (oid == null) {
            val ugcAid = detail?.number("aid")?.takeIf { it > 0 } ?: actions.aid.takeIf { it > 0 }
            if (ugcAid != null) TextButton(onClick = {
                moreMenu = false
                navigate("webview", mapOf("url" to "https://www.bilibili.com/appeal/?avid=$ugcAid"))
            }) { Text("举报") }
            val detailBvid = current?.bvid?.takeIf(String::isNotBlank) ?: activeBvid
            val detailCid = current?.cid?.takeIf { it > 0 } ?: selectedCid
            if (detailBvid.isNotBlank() || ugcAid != null) TextButton(onClick = {
                moreMenu = false
                navigate("video", buildMap {
                    if (detailBvid.isNotBlank()) put("bvid", detailBvid)
                    ugcAid?.let { put("aid", it.toString()) }
                    if (detailCid > 0) put("cid", detailCid.toString())
                })
            }) { Text("跳转详情") }
        }
        TextButton(onClick = { moreMenu = false; infoDialog = true }) { Text("播放信息") }
        TextButton(onClick = { moreMenu = false; volumeDialog = true }) { Text("播放器音量: ${((controller?.volume ?: 1f) * 100).toInt()}%") }
    }
    if (infoDialog && current != null) AlertDialog(onDismissRequest = { infoDialog = false }, title = { Text("播放信息") },
        text = { val track = selectAudioTrack(current.audio, audioQuality)
            Text(listOfNotNull(track?.codecs, track?.mime, track?.bandwidth?.takeIf { it > 0 }?.let { "${it / 1000} kbps" },
                formatPlaybackTime(duration)).filter(String::isNotBlank).joinToString("\n")) },
        confirmButton = { TextButton(onClick = { infoDialog = false }) { Text("关闭") } })
    if (volumeDialog) {
        var volume by remember { mutableFloatStateOf(controller?.volume ?: 1f) }
        AlertDialog(onDismissRequest = { volumeDialog = false }, title = { Text("播放器音量: ${(volume * 100).toInt()}%") },
            text = { Slider(volume, { volume = it; if (ownsPlayer()) controller?.volume = it }) },
            confirmButton = { TextButton(onClick = { volumeDialog = false }) { Text("确定") } })
    }
    if (shareDialog && current != null) {
        val url = au?.url ?: "https://www.bilibili.com/video/$activeBvid"
        val messageContent = if (oid == null && shareToMessage != null && current.bvid == activeBvid) {
            detail?.takeIf { it.text("bvid", activeBvid) == activeBvid }?.let(::ugcMessageShareContent)
        } else null
        Dialog(onDismissRequest = { shareDialog = false }) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = PiliPlusTheme.surfaces.dialogBackgroundColor) {
                Column(Modifier.widthIn(min = 280.dp).width(IntrinsicSize.Max)
                    .verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                    PlayerShareOption("复制链接") { shareDialog = false; context.copyPlayerText(url) }
                    PlayerShareOption("其它app打开") {
                        shareDialog = false
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(url)), null))
                    }
                    PlayerShareOption("分享视频") { shareDialog = false; context.sharePlayerText("${current.title} UP主: ${current.ownerName} - $url") }
                    PlayerShareOption("分享至动态") { shareDialog = false; actionsModel.forMedia(actions)?.showRepost() }
                    if (messageContent != null) PlayerShareOption("分享至消息") {
                        shareDialog = false
                        messageShare = messageContent
                    }
                }
            }
        }
    }
    messageShare?.let { content -> shareToMessage?.invoke(content) { messageShare = null } }
    if (actions.repost != null && current != null) ModalBottomSheet(onDismissRequest = { actionsModel.forMedia(actions)?.editRepost(null) }) {
        Column(Modifier.fillMaxWidth().padding(16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("分享至动态", Modifier.weight(1f))
                Button(onClick = { actionsModel.forMedia(actions)?.repost() }, enabled = !actions.busy) { Text("发布") }
            }
            OutlinedTextField(actions.repost, { actionsModel.forMedia(actions)?.editRepost(it) }, Modifier.fillMaxWidth(), placeholder = { Text("说点什么吧") },
                enabled = !actions.busy, minLines = 3)
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(https(current.cover), null, Modifier.size(60.dp), contentScale = ContentScale.Crop)
                Text("@${current.ownerName}\n${current.title}", Modifier.padding(start = 12.dp), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (timerDialog) AlertDialog(onDismissRequest = { timerDialog = false }, title = { Text("定时关闭") }, text = {
        Column {
            Row { listOf(15, 30, 45, 60).forEach { value -> TextButton(onClick = { minutes = value.toString() }) { Text("$value") } } }
            OutlinedTextField(minutes, { minutes = it }, label = { Text("分钟") }, singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(waitForCompletion, { waitForCompletion = it }); Text("等待当前音频播放结束") }
            TextButton(onClick = { stopAt = 0; timerWaiting = false; PlaybackTransport.stopAtMs = 0; timerDialog = false }) { Text("取消定时") }
        }
    }, confirmButton = { TextButton(onClick = {
        val deadline = System.currentTimeMillis() + requireNotNull(minutes.toIntOrNull()) * 60_000L
        stopAt = deadline; timerWaiting = false; PlaybackTransport.stopAtMs = if (waitForCompletion) 0 else deadline; timerDialog = false
    }, enabled = minutes.toIntOrNull()?.let { it > 0 } == true) { Text("确定") } },
        dismissButton = { TextButton(onClick = { timerDialog = false }) { Text("取消") } })
}

@Composable
internal fun PlayerShareOption(label: String, action: () -> Unit) {
    Text(label, Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = action)
        .padding(horizontal = 16.dp, vertical = 14.dp), style = MaterialTheme.typography.bodyMedium)
}

internal fun ugcMessageShareContent(detail: JsonObject): JsonObject? {
    val aid = detail.number("aid").takeIf { it > 0 } ?: return null
    val title = detail.text("title")
    val owner = detail.obj("owner")
    return buildJsonObject {
        put("id", aid.toString())
        put("title", title)
        put("headline", title)
        put("source", 5)
        put("thumb", detail.text("pic"))
        put("author", owner.text("name"))
        put("author_id", owner.number("mid").toString())
    }
}
