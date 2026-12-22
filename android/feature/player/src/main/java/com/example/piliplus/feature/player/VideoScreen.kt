package com.example.piliplus.feature.player

import com.example.piliplus.core.designsystem.AlertDialog

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun VideoScreen(
    repository: BiliRepository,
    bvid: String,
    onBack: () -> Unit = {},
    onVideo: (String) -> Unit = {},
    onUploader: (Long) -> Unit = {},
    onReplies: (Long) -> Unit = {},
    episodeId: Long? = null,
    cid: Long? = null,
    page: Int? = null,
    startMs: Long? = null,
    aid: Long? = null,
    progressStore: PlaybackProgressStore? = null,
    blockedWords: List<String> = emptyList(),
    onAudio: (String, Long, Long?) -> Unit = { _, _, _ -> },
    preferences: PlayerPreferences = PlayerPreferences(),
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val model: VideoPlaybackViewModel = viewModel(key = "video-$bvid-$aid-$episodeId", factory = VideoPlaybackViewModel.factory(repository, preferences.autoPlay))
    val ownershipToken = remember(model) { java.util.UUID.randomUUID().toString() }
    var ownsCurrentMedia by remember(model) { mutableStateOf(model.lastOwnershipToken != null && PlaybackTransport.ownerToken == model.lastOwnershipToken) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    val ui by model.state.collectAsStateWithLifecycle()
    val activeOwner by PlaybackTransport.owners.collectAsStateWithLifecycle()
    val detail = ui.detail
    var source by remember(bvid, aid, episodeId) { mutableStateOf<PlaybackSource?>(null) }
    var selectedCid by rememberSaveable(bvid, aid, episodeId, cid, page) { mutableStateOf(cid ?: 0L) }
    var quality by remember(bvid, aid, episodeId) { mutableIntStateOf(preferences.videoQuality) }
    var reload by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var background by remember { mutableStateOf(preferences.backgroundPlay) }
    var showDanmaku by remember { mutableStateOf(preferences.showDanmaku) }
    var danmaku by remember(bvid, aid, selectedCid) { mutableStateOf<List<Danmaku>>(emptyList()) }
    var position by remember { mutableLongStateOf(0) }
    val segment by remember { derivedStateOf { position / 360_000 + 1 } }
    val loadedSegments = remember(bvid, aid, selectedCid) { mutableSetOf<Long>() }
    var selectedSubtitle by remember(selectedCid) { mutableIntStateOf(-1) }
    var subtitleCues by remember(selectedCid) { mutableStateOf<List<SubtitleCue>>(emptyList()) }
    var qualityMenu by remember { mutableStateOf(false) }
    var subtitleMenu by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var liked by remember(bvid, aid) { mutableStateOf(false) }
    var showCoin by remember { mutableStateOf(false) }
    var folders by remember { mutableStateOf<List<JsonObject>?>(null) }
    val related = ui.related
    val progressPreferences = remember(context) { context.getSharedPreferences("playback-progress", Context.MODE_PRIVATE) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val pip = context.activity()?.isInPictureInPictureMode == true
    var expanded by remember { mutableStateOf(false) }
    val fullPlayer = landscape || pip || expanded
    val actionBvid = source?.bvid?.takeIf(String::isNotBlank) ?: bvid
    val episode = detail?.objects("episodes")?.firstOrNull { it.number("id") == episodeId }
    val actionAid = detail?.number("aid")?.takeIf { it > 0 } ?: episode?.number("aid") ?: 0
    val ugc = episodeId == null && actionBvid.isNotBlank()

    fun action(block: suspend () -> Unit) {
        scope.launch {
            try { block() }
            catch (exception: Exception) { if (exception is CancellationException) throw exception; snackbar.showSnackbar(exception.message ?: "操作失败") }
        }
    }

    DisposableEffect(ownershipToken) {
        model.onPlaybackAttached(ownershipToken)
        PlaybackTransport.ownerToken = ownershipToken
        onDispose {
            val player = controller
            val current = source ?: model.configuredSource
            if (player != null && current != null && ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken && isPlaybackMedia(player.currentMediaItem?.mediaId, current.downloadId)) {
                val wasPlaying = player.playWhenReady
                current.playbackTimeline().progressForPersistence(player.currentMediaItemIndex, player.currentPosition)?.let { progress ->
                    val value = PlaybackPosition(current.bvid, current.cid, progress.positionMs, progress.durationMs, current.title, current.cover)
                    progressPreferences.edit().putLong("${current.bvid}-${current.cid}", value.positionMs).apply()
                    progressStore?.let { store -> PlaybackProgressSaves.save(store, value) }
                }
                if (!background && context.activity()?.isInPictureInPictureMode != true) player.pause()
                model.playbackIntent.onDetached(wasPlaying)
            }
            player?.release()
        }
    }
    LaunchedEffect(reload) {
        if (controller != null || PlaybackTransport.ownerToken != ownershipToken) return@LaunchedEffect
        try {
            val connected = mediaController(context)
            if (PlaybackTransport.ownerToken == ownershipToken) controller = connected else connected.release()
        }
        catch (exception: Exception) { if (exception is CancellationException) throw exception; error = exception.message ?: "播放器连接失败" }
    }
    DisposableEffect(controller, lifecycle, background) {
        val player = controller
        val observer = LifecycleEventObserver { _, event ->
            val media = source ?: model.configuredSource
            if (event == Lifecycle.Event.ON_STOP && !background && context.activity()?.isInPictureInPictureMode != true && player != null && media != null && ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken && isPlaybackMedia(player.currentMediaItem?.mediaId, media.downloadId)) player.pause()
        }
        lifecycle.addObserver(observer)
        val listener = object : Player.Listener {
            override fun onPlayerError(exception: PlaybackException) { if (PlaybackTransport.ownerToken == ownershipToken) error = "播放失败：${exception.errorCodeName} · ${exception.message.orEmpty()}" }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val media = model.configuredSource
                if (player != null && media != null && ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken && isPlaybackMedia(player.currentMediaItem?.mediaId, media.downloadId)) model.playbackIntent.onPlayWhenReadyChanged(playWhenReady)
            }
        }
        player?.addListener(listener)
        onDispose { lifecycle.removeObserver(observer); player?.removeListener(listener) }
    }
    LaunchedEffect(bvid, aid, episodeId, selectedCid, quality, reload, page, startMs) {
        model.load(bvid, episodeId, selectedCid, quality, force = reload > 0, page = page, startMs = startMs, initialCid = cid, aid = aid)
    }
    LaunchedEffect(preferences.videoQuality) { quality = preferences.videoQuality }
    LaunchedEffect(preferences.backgroundPlay) { background = preferences.backgroundPlay }
    LaunchedEffect(preferences.showDanmaku) { showDanmaku = preferences.showDanmaku }
    LaunchedEffect(controller, preferences.speed, preferences.repeatMode) {
        val media = source ?: model.configuredSource
        if (!ownsCurrentMedia || PlaybackTransport.ownerToken != ownershipToken || media == null || !isPlaybackMedia(controller?.currentMediaItem?.mediaId, media.downloadId)) return@LaunchedEffect
        controller?.setPlaybackSpeed(preferences.speed)
        controller?.repeatMode = if (preferences.repeatMode == 2) Player.REPEAT_MODE_ONE else if (preferences.repeatMode == 3) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
    }
    LaunchedEffect(controller, ui.source, selectedCid, quality, preferences.audioQuality, preferences.preferredCodecs, reload) {
        val player = controller ?: return@LaunchedEffect
        val media = ui.source ?: return@LaunchedEffect
        if (PlaybackTransport.ownerToken != ownershipToken || selectedCid > 0 && media.cid != selectedCid) return@LaunchedEffect
        loading = true; error = null
        try {
            val configuration = VideoPlaybackConfiguration(media.downloadId, quality, preferences.audioQuality, preferences.preferredCodecs)
            model.playbackIntent.onConfigurationRequested(configuration)
            val previous = source ?: model.configuredSource
            val previousMatches = ownsCurrentMedia && previous != null && isPlaybackMedia(player.currentMediaItem?.mediaId, previous.downloadId)
            val previousPosition = previous?.takeIf { previousMatches && it.downloadId == media.downloadId }?.globalPositionMs(player.currentMediaItemIndex, player.currentPosition)
            if (previous != null && previousMatches) {
                previous.playbackTimeline().progressForPersistence(player.currentMediaItemIndex, player.currentPosition)?.let { progress ->
                    val old = PlaybackPosition(previous.bvid, previous.cid, progress.positionMs, progress.durationMs, previous.title, previous.cover)
                    progressPreferences.edit().putLong("${old.bvid}-${old.cid}", old.positionMs).apply()
                    progressStore?.let { PlaybackProgressSaves.write(it, old) }
                }
            }
            if (PlaybackTransport.ownerToken != ownershipToken) return@LaunchedEffect
            val (item, headers) = withContext(Dispatchers.IO) { BiliMediaSources.mediaItem(context, repository, media, quality, preferences.audioQuality, preferences.preferredCodecs) }
            if (PlaybackTransport.ownerToken != ownershipToken) return@LaunchedEffect
            PlaybackTransport.headers = headers; PlaybackTransport.offlineOnly = false; PlaybackTransport.repository = repository; PlaybackTransport.progressStore = progressStore
            PlaybackTransport.stopAtMs = 0
            val resume = model.resolveStartPosition(previousPosition, media)
            val multipleParts = media.video.isEmpty() && media.progressive.size > 1
            val seekPosition = media.seekPosition(resume)
            val shouldPlay = model.playbackIntent.shouldPlay(configuration, player.currentMediaItem?.mediaId.takeIf { ownsCurrentMedia }, player.playWhenReady)
            if (multipleParts) {
                check(player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) { "播放器不支持设置分段列表" }
                val items = media.progressive.mapIndexed { i, url -> item.buildUpon().setUri(url).setMediaId("${media.downloadId}-$i").build().withPlaybackTimeline(media.playbackTimeline(), i) }
                player.setMediaItems(items, seekPosition?.mediaItemIndex ?: 0, seekPosition?.positionMs ?: 0L)
            } else {
                check(player.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM)) { "播放器不支持设置播放流" }
                player.setMediaItem(item, seekPosition?.positionMs ?: 0L)
            }
            val warning = if (seekPosition == null) {
                "缺少分段时长，无法定位到指定时间，将从首段加载"
            } else null
            player.setPlaybackSpeed(preferences.speed); player.repeatMode = if (preferences.repeatMode == 2) Player.REPEAT_MODE_ONE else if (preferences.repeatMode == 3) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
            source = media
            ownsCurrentMedia = true
            model.onMediaConfigured(media, configuration, positionAccepted = seekPosition != null, playWhenReady = shouldPlay)
            player.playWhenReady = shouldPlay
            player.prepare()
            warning?.let { text -> scope.launch { snackbar.showSnackbar(text) } }
        } catch (exception: Exception) { if (exception is CancellationException) throw exception; error = exception.message ?: "播放流加载失败" }
        finally { loading = false }
    }
    LaunchedEffect(source?.cid, segment, showDanmaku) {
        val current = source ?: return@LaunchedEffect
        if (!showDanmaku || segment in loadedSegments) return@LaunchedEffect
        try {
            val items = loadDanmaku(repository, current.cid, segment)
            danmaku = (danmaku + items).distinctBy { Triple(it.id, it.timeMs, it.text) }.sortedBy(Danmaku::timeMs).takeLast(100_000)
            loadedSegments += segment
        } catch (exception: Exception) { if (exception is CancellationException) throw exception; snackbar.showSnackbar("弹幕暂时不可用：${exception.message.orEmpty()}") }
    }
    LaunchedEffect(selectedSubtitle, source?.cid) {
        val track = source?.subtitles?.getOrNull(selectedSubtitle)
        subtitleCues = emptyList()
        if (track != null) try {
            val data = Json.parseToJsonElement(repository.api.raw(track.url).decodeToString()).jsonObject
            subtitleCues = data.objects("body").map { SubtitleCue((it.decimal("from") * 1000).toLong(), (it.decimal("to") * 1000).toLong(), it.text("content")) }
        } catch (exception: Exception) { if (exception is CancellationException) throw exception; snackbar.showSnackbar("字幕加载失败：${exception.message.orEmpty()}") }
    }
    BackHandler(expanded && !pip) { expanded = false; context.activity()?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }

    Scaffold(modifier = modifier, snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        if (!fullPlayer) TopAppBar(title = { Text("播放") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            val player = controller
            if (player != null && ownsCurrentMedia && activeOwner == ownershipToken) PlayerSurface(player, modifier = if (fullPlayer) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                danmaku = danmaku, showDanmaku = showDanmaku, blockedWords = blockedWords, subtitles = subtitleCues, preferences = preferences, ownershipToken = ownershipToken,
                onPosition = { position = it }, fullscreen = expanded, onFullscreen = { expanded = it }, error = error ?: ui.error, onRetry = { reload++ },
                onPip = { if (enterPlayerPip(context)) background = true else action { snackbar.showSnackbar("此设备无法进入画中画") } })
            else Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) { CircularProgressIndicator() }
            if (!fullPlayer) LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (loading || ui.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                (error ?: ui.error)?.let { text -> item { Text(text, color = MaterialTheme.colorScheme.error); TextButton(onClick = { reload++ }) { Text("重试") } } }
                item {
                    Text(source?.title ?: detail?.text("title") ?: bvid, style = MaterialTheme.typography.titleLarge)
                    val owner = detail?.obj("owner")
                    TextButton(onClick = { owner?.number("mid")?.let(onUploader) }, enabled = owner?.number("mid") != null && owner.number("mid") > 0) { Text(owner?.text("name") ?: "UP主") }
                    Text(detail?.text("desc").orEmpty(), style = MaterialTheme.typography.bodyMedium)
                }
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Box {
                            val actualQuality = source?.video?.firstOrNull { it.id == quality }?.id ?: source?.video?.maxOfOrNull(DashTrack::id) ?: quality
                            TextButton(onClick = { qualityMenu = true }, enabled = source?.video?.isNotEmpty() == true) { Text(source?.qualityNames?.get(actualQuality) ?: "清晰度 $actualQuality") }
                            DropdownMenu(qualityMenu, { qualityMenu = false }) {
                                (source?.qualityNames?.keys.orEmpty() + source?.video?.map(DashTrack::id).orEmpty()).distinct().sortedDescending().forEach { code ->
                                    DropdownMenuItem(text = { Text(source?.qualityNames?.get(code) ?: code.toString()) }, onClick = { if (code != actualQuality) quality = code; qualityMenu = false })
                                }
                            }
                        }
                        Box {
                            TextButton(onClick = { subtitleMenu = true }, enabled = source?.subtitles?.isNotEmpty() == true) { Text(source?.subtitles?.getOrNull(selectedSubtitle)?.name ?: "字幕") }
                            DropdownMenu(subtitleMenu, { subtitleMenu = false }) {
                                DropdownMenuItem(text = { Text("关闭") }, onClick = { selectedSubtitle = -1; subtitleMenu = false })
                                source?.subtitles?.forEachIndexed { i, track -> DropdownMenuItem(text = { Text(track.name) }, onClick = { selectedSubtitle = i; subtitleMenu = false }) }
                            }
                        }
                        FilterChip(selected = showDanmaku, onClick = { showDanmaku = !showDanmaku }, label = { Text("弹幕") })
                        Spacer(Modifier.width(8.dp))
                        FilterChip(selected = background, onClick = { background = !background }, label = { Text("后台播放") })
                        TextButton(onClick = { action { val current = requireNotNull(source) { "播放流尚未加载" }; OfflineDownloads.enqueue(context, repository, current, quality, preferences.audioQuality, preferences.preferredCodecs); snackbar.showSnackbar("已加入离线下载队列") } }, enabled = source != null) { Text("下载") }
                        TextButton(onClick = {
                            source?.let { current ->
                                val start = controller?.takeIf { ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken && isPlaybackMedia(it.currentMediaItem?.mediaId, current.downloadId) }
                                    ?.let { current.globalPositionMs(it.currentMediaItemIndex, it.currentPosition) }
                                onAudio(current.bvid, current.cid, start)
                            }
                        }, enabled = ugc && source?.audio?.isNotEmpty() == true) { Text("听视频") }
                    }
                }
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(onClick = { action { repository.api.post("/x/web-interface/archive/like", mapOf("bvid" to actionBvid, "like" to if (liked) 2 else 1)); liked = !liked } }, enabled = ugc) { Text(if (liked) "已点赞" else "点赞") }
                        TextButton(onClick = { showCoin = true }, enabled = ugc) { Text("投币") }
                        TextButton(onClick = { action {
                            val mid = repository.api.get("/x/web-interface/nav").number("mid")
                            require(mid > 0) { "请先登录" }
                            folders = repository.api.get("/x/v3/fav/folder/created/list-all", mapOf("up_mid" to mid, "type" to 2, "rid" to actionAid)).objects("list")
                        } }, enabled = ugc && actionAid > 0) { Text("收藏") }
                        TextButton(onClick = { actionAid.takeIf { it > 0 }?.let(onReplies) }, enabled = actionAid > 0) { Text("评论 ${detail?.obj("stat")?.number("reply") ?: 0}") }
                        TextButton(onClick = {
                            val url = if (episodeId != null) "https://www.bilibili.com/bangumi/play/ep$episodeId" else "https://www.bilibili.com/video/$actionBvid"
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${source?.title.orEmpty()} $url"), "分享视频"))
                        }) { Text("分享") }
                    }
                }
                item {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        OutlinedTextField(value = message, onValueChange = { message = it }, placeholder = { Text("发送弹幕") }, singleLine = true, modifier = Modifier.weight(1f))
                        TextButton(onClick = { action { val current = requireNotNull(source); repository.sendDanmaku(current.cid, message, position, current.bvid); message = ""; snackbar.showSnackbar("弹幕已发送") } }, enabled = message.isNotBlank() && source?.bvid?.isNotBlank() == true) { Text("发送") }
                    }
                }
                val pages = detail?.objects("pages").orEmpty()
                if (pages.size > 1) item { Text("分P", style = MaterialTheme.typography.titleMedium) }
                items(pages, key = { "page-${it.number("cid")}" }) { page ->
                    if (pages.size > 1) OutlinedButton(onClick = { selectedCid = page.number("cid") }, modifier = Modifier.fillMaxWidth()) { Text("P${page.number("page")} ${page.text("part")}${if ((source?.cid ?: selectedCid) == page.number("cid")) " · 正在播放" else ""}") }
                }
                if (related.isNotEmpty()) item { Text("相关推荐", style = MaterialTheme.typography.titleMedium) }
                items(related, key = { "related-${it.text("bvid")}" }) { item ->
                    OutlinedCard(onClick = { onVideo(item.text("bvid")) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { Text(item.text("title")); Text(item.obj("owner").text("name"), style = MaterialTheme.typography.bodySmall) } }
                }
            }
        }
    }
    if (showCoin) AlertDialog(onDismissRequest = { showCoin = false }, title = { Text("给视频投币") }, text = { Text("请选择投币数量，提交后将消耗账户硬币。") },
        confirmButton = { Row { listOf(1, 2).forEach { count -> TextButton(onClick = { showCoin = false; action { repository.api.post("/x/web-interface/coin/add", mapOf("bvid" to actionBvid, "multiply" to count, "select_like" to 0)); snackbar.showSnackbar("已投 $count 枚硬币") } }) { Text("$count 枚") } } } }, dismissButton = { TextButton(onClick = { showCoin = false }) { Text("取消") } })
    folders?.let { list -> AlertDialog(onDismissRequest = { folders = null }, title = { Text("选择收藏夹") }, text = {
        LazyColumn { if (list.isEmpty()) item { Text("暂无收藏夹，请先创建收藏夹") }; items(list) { folder -> TextButton(onClick = { folders = null; action {
            repository.api.post("/x/v3/fav/resource/deal", mapOf("rid" to actionAid, "type" to 2, "add_media_ids" to folder.number("id"), "del_media_ids" to "")); snackbar.showSnackbar("已收藏")
        } }) { Text(folder.text("title")) } } }
    }, confirmButton = { TextButton(onClick = { folders = null }) { Text("关闭") } }) }
}
