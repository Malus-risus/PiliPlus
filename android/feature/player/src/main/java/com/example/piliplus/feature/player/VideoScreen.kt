package com.example.piliplus.feature.player

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import com.example.piliplus.core.data.PreferenceBox
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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
    seasonId: Long? = null,
    pugvAid: Long? = null,
    pugv: Boolean? = null,
    mediaCover: @Composable (JsonObject, () -> Unit, () -> Unit) -> Unit,
    mediaArguments: Map<String, String> = emptyMap(),
    onNotice: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val settingsModel: PlayerSettingsViewModel = viewModel(key = "player-settings", factory = PlayerSettingsViewModel.factory(context))
    val savedSettings by settingsModel.state.collectAsStateWithLifecycle()
    val savedVoiceBalance = (savedSettings.value("audioNormalization") as? JsonPrimitive)?.contentOrNull?.let { it != "0" }
    val resolvedPreferences = preferences.withSettings(savedSettings).copy(voiceBalance = savedVoiceBalance ?: preferences.voiceBalance)
    val settingsError by settingsModel.error.collectAsStateWithLifecycle()
    val model: VideoPlaybackViewModel = viewModel(key = "video-$bvid-$aid-$episodeId-$seasonId-$pugvAid-$pugv", factory = VideoPlaybackViewModel.factory(repository, resolvedPreferences.autoPlay))
    val actionsModel: VideoActionsViewModel = viewModel(key = "video-actions-$bvid-$aid-$episodeId-$seasonId-$pugvAid-$pugv", factory = VideoActionsViewModel.factory(repository))
    val actions by actionsModel.state.collectAsStateWithLifecycle()
    val downloadModel: VideoDownloadViewModel = viewModel(key = "video-download-$bvid-$aid-$episodeId-$seasonId-$pugvAid-$pugv", factory = VideoDownloadViewModel.factory(context, repository))
    val downloadState by downloadModel.state.collectAsStateWithLifecycle()
    val ownershipToken = remember(model) { java.util.UUID.randomUUID().toString() }
    var ownsCurrentMedia by remember(model) { mutableStateOf(model.lastOwnershipToken != null && PlaybackTransport.ownerToken == model.lastOwnershipToken) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val backgroundPlayback = remember(ownershipToken) { BackgroundPlayback() }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    val ui by model.state.collectAsStateWithLifecycle()
    val activeOwner by PlaybackTransport.owners.collectAsStateWithLifecycle()
    val detail = ui.detail
    var source by remember(bvid, aid, episodeId) { mutableStateOf<PlaybackSource?>(null) }
    var activeBvid by rememberSaveable(bvid, aid, episodeId) { mutableStateOf(bvid) }
    var activeEpisodeId by rememberSaveable(bvid, aid, episodeId) { mutableStateOf(episodeId) }
    var selectedCid by rememberSaveable(bvid, aid, episodeId, cid, page) { mutableStateOf(cid ?: 0L) }
    var quality by remember(bvid, aid, episodeId) { mutableIntStateOf(resolvedPreferences.videoQuality) }
    var audioQuality by remember(bvid, aid, episodeId) { mutableIntStateOf(resolvedPreferences.audioQuality) }
    var preferredCodecs by remember(bvid, aid, episodeId) { mutableStateOf(resolvedPreferences.preferredCodecs) }
    var reload by remember { mutableIntStateOf(0) }
    var appliedReload by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var background by remember { mutableStateOf(resolvedPreferences.backgroundPlay) }
    var showDanmaku by remember { mutableStateOf(resolvedPreferences.showDanmaku) }
    var danmakuSettings by remember { mutableStateOf(false) }
    var tripling by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0) }
    val segment by remember { derivedStateOf { position / 360_000 + 1 } }
    var selectedSubtitle by remember(selectedCid) { mutableIntStateOf(-1) }
    var qualityMenu by remember { mutableStateOf(false) }
    var audioMenu by remember { mutableStateOf(false) }
    var codecMenu by remember { mutableStateOf(false) }
    var repeatMenu by remember { mutableStateOf(false) }
    var subtitleMenu by remember { mutableStateOf(false) }
    var sendOptions by remember { mutableStateOf(false) }
    val related = ui.related
    val progressPreferences = remember(context) { context.getSharedPreferences("playback-progress", Context.MODE_PRIVATE) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val pip = context.activity()?.isInPictureInPictureMode == true
    var expanded by remember { mutableStateOf(false) }
    var landscapeExited by remember { mutableStateOf(false) }
    val fullPlayer = pip || expanded || landscape && !landscapeExited
    LaunchedEffect(landscape) { if (!landscape) landscapeExited = false }
    val actionBvid = source?.bvid?.takeIf(String::isNotBlank) ?: activeBvid
    val episode = detail?.objects("episodes")?.firstOrNull { it.number("id") == activeEpisodeId }
    val actionAid = detail?.number("aid")?.takeIf { it > 0 } ?: episode?.number("aid") ?: 0
    val ugc = activeEpisodeId == null && actionBvid.isNotBlank()
    val queueModel: MediaQueueViewModel = viewModel(key = "media-$bvid-$aid-$episodeId-$mediaArguments") {
        MediaQueueViewModel(repository, MediaQueue.from(mediaArguments))
    }
    val queue by queueModel.state.collectAsStateWithLifecycle()
    var showQueue by rememberSaveable { mutableStateOf(false) }
    val playlist = videoPlaylist(detail, source)
    val playback = remember(queue, actionBvid, playlist, detail) {
        val parts = if (detail?.objects("pages").orEmpty().size > 1) playlist else emptyList()
        queuePlayback(queue, actionBvid, parts).ifEmpty { playlist }
    }

    fun action(block: suspend () -> Unit) {
        scope.launch {
            try { block() }
            catch (exception: Exception) { if (exception is CancellationException) throw exception; snackbar.showSnackbar(exception.message ?: "操作失败") }
        }
    }

    fun selectPlayback(item: VideoPlaylistItem) {
        activeBvid = item.bvid
        activeEpisodeId = item.episodeId
        selectedCid = item.cid
    }
    LaunchedEffect(queue?.pending) {
        queue?.pending?.let { selectPlayback(it); queueModel.consumed() }
    }
    LaunchedEffect(queue?.notice) {
        queue?.notice?.let { onNotice(it); queueModel.clearNotice() }
    }
    LaunchedEffect(actionBvid, queue?.entries) {
        val entries = queue?.entries.orEmpty()
        val index = entries.indexOfFirst { it.video?.bvid == actionBvid }
        if (index >= 0 && index >= entries.size - 2) queueModel.load()
    }
    fun movePlayback(direction: Int) {
        val index = playback.indexOfFirst { it.cid == source?.cid }
        val target = adjacentPlaybackIndex(index, playback.size, direction, resolvedPreferences.repeatMode == 3)
        if (target != null) selectPlayback(playback[target])
        else scope.launch { snackbar.showSnackbar(if (direction < 0) "已经是第一集了" else "已经是最后一集了") }
    }
    fun completePlayback() {
        runOnMain {
            val player = controller ?: return@runOnMain
            val media = source ?: return@runOnMain
            if (!ownsCurrentMedia || PlaybackTransport.ownerToken != ownershipToken || !isPlaybackMedia(player.currentMediaItem?.mediaId, media.downloadId)) return@runOnMain
            val result = playbackCompletion(resolvedPreferences.repeatMode, playback.indexOfFirst { it.cid == media.cid }, playback.size, allowRelated = activeEpisodeId == null)
            when {
                result.replay -> { if (!player.seekPlaybackPosition(0)) player.seekTo(0, 0); player.play() }
                result.index != null -> selectPlayback(playback[result.index])
                result.related -> {
                    val nextVideo = related.firstOrNull()
                    if (nextVideo != null) selectPlayback(VideoPlaylistItem(nextVideo.text("bvid"), nextVideo.number("cid"), nextVideo.text("title")))
                    else scope.launch { snackbar.showSnackbar("暂无相关视频，停止连播") }
                }
            }
        }
    }
    val currentCompletion by rememberUpdatedState({ completePlayback() })

    DisposableEffect(ownershipToken) {
        model.onPlaybackAttached(ownershipToken)
        PlaybackTransport.ownerToken = ownershipToken
        onDispose {
            runOnMain {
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
    }
    LaunchedEffect(reload) {
        if (controller != null || PlaybackTransport.ownerToken != ownershipToken) return@LaunchedEffect
        withContext(Dispatchers.Main.immediate) {
            try {
                val connected = mediaController(context)
                if (PlaybackTransport.ownerToken == ownershipToken) controller = connected else connected.release()
            }
            catch (exception: Exception) { if (exception is CancellationException) throw exception; error = exception.message ?: "播放器连接失败" }
        }
    }
    DisposableEffect(controller, lifecycle, background) {
        val player = controller
        val observer = LifecycleEventObserver { _, event ->
            runOnMain {
                val media = source ?: model.configuredSource
                val owner = player != null && media != null && ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken && isPlaybackMedia(player.currentMediaItem?.mediaId, media.downloadId)
                if (event == Lifecycle.Event.ON_STOP && backgroundPlayback.stop(player?.isPlaying == true, background, context.activity()?.isInPictureInPictureMode == true, owner)) player?.pause()
                if (event == Lifecycle.Event.ON_START && backgroundPlayback.start(owner)) player?.play()
            }
        }
        lifecycle.addObserver(observer)
        val listener = object : Player.Listener {
            override fun onPlayerError(exception: PlaybackException) {
                runOnMain { if (PlaybackTransport.ownerToken == ownershipToken) error = "播放失败：${exception.errorCodeName} · ${exception.message.orEmpty()}" }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                runOnMain {
                    if (playbackState == Player.STATE_ENDED && player != null && player.currentMediaItemIndex == player.mediaItemCount - 1) currentCompletion()
                }
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                runOnMain {
                    val media = model.configuredSource
                    if (player != null && media != null && ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken && isPlaybackMedia(player.currentMediaItem?.mediaId, media.downloadId)) model.playbackIntent.onPlayWhenReadyChanged(playWhenReady)
                }
            }
        }
        runOnMain { player?.addListener(listener) }
        onDispose { runOnMain { lifecycle.removeObserver(observer); player?.removeListener(listener) } }
    }
    LaunchedEffect(activeBvid, aid, activeEpisodeId, selectedCid, quality, reload, page, startMs, seasonId, pugvAid, pugv, resolvedPreferences.voiceBalance) {
        model.load(activeBvid, activeEpisodeId, selectedCid, quality, force = reload != appliedReload, page = page, startMs = startMs, initialCid = cid, aid = aid.takeIf { activeBvid == bvid }, seasonId = seasonId, pugvAid = pugvAid, pugv = pugv, voiceBalance = resolvedPreferences.voiceBalance)
        appliedReload = reload
    }
    LaunchedEffect(resolvedPreferences.videoQuality) { quality = resolvedPreferences.videoQuality }
    LaunchedEffect(resolvedPreferences.audioQuality) { audioQuality = resolvedPreferences.audioQuality }
    LaunchedEffect(resolvedPreferences.preferredCodecs) { preferredCodecs = resolvedPreferences.preferredCodecs }
    LaunchedEffect(resolvedPreferences.backgroundPlay) { background = resolvedPreferences.backgroundPlay }
    LaunchedEffect(resolvedPreferences.showDanmaku) { showDanmaku = resolvedPreferences.showDanmaku }
    LaunchedEffect(controller, resolvedPreferences.speed, resolvedPreferences.repeatMode) {
        withContext(Dispatchers.Main.immediate) {
            val media = source ?: model.configuredSource
            if (!ownsCurrentMedia || PlaybackTransport.ownerToken != ownershipToken || media == null || !isPlaybackMedia(controller?.currentMediaItem?.mediaId, media.downloadId)) return@withContext
            controller?.setPlaybackSpeed(resolvedPreferences.speed)
            controller?.repeatMode = Player.REPEAT_MODE_OFF
        }
    }
    LaunchedEffect(controller, ui.source, ui.loading, selectedCid, quality, audioQuality, preferredCodecs, reload) {
        val media = ui.source ?: return@LaunchedEffect
        if (ui.loading || ui.error != null || PlaybackTransport.ownerToken != ownershipToken || selectedCid > 0 && media.cid != selectedCid || media.episodeId != activeEpisodeId || activeEpisodeId == null && activeBvid.isNotBlank() && media.bvid != activeBvid) return@LaunchedEffect
        withContext(Dispatchers.Main.immediate) {
        val player = controller ?: return@withContext
        loading = true; error = null
        try {
            val configuration = VideoPlaybackConfiguration(media.downloadId, quality, audioQuality, preferredCodecs)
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
            if (PlaybackTransport.ownerToken != ownershipToken) return@withContext
            val (item, headers) = withContext(Dispatchers.IO) { BiliMediaSources.mediaItem(context, repository, media, quality, audioQuality, preferredCodecs) }
            if (PlaybackTransport.ownerToken != ownershipToken) return@withContext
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
            player.setPlaybackSpeed(resolvedPreferences.speed); player.repeatMode = Player.REPEAT_MODE_OFF
            source = media
            ownsCurrentMedia = true
            model.onMediaConfigured(media, configuration, positionAccepted = seekPosition != null, playWhenReady = shouldPlay)
            player.playWhenReady = shouldPlay
            player.prepare()
            warning?.let { text -> scope.launch { snackbar.showSnackbar(text) } }
        } catch (exception: Exception) { if (exception is CancellationException) throw exception; error = exception.message ?: "播放流加载失败" }
        finally { loading = false }
        }
    }
    LaunchedEffect(source?.cid, segment, showDanmaku) {
        source?.takeIf { showDanmaku }?.let { model.requestDanmaku(it.cid, segment) }
    }
    LaunchedEffect(selectedSubtitle, source?.cid) { model.requestSubtitle(source?.subtitles?.getOrNull(selectedSubtitle)) }
    LaunchedEffect(source?.cid, resolvedPreferences.showSeekPreview) {
        source?.takeIf { resolvedPreferences.showSeekPreview && it.bvid.isNotBlank() }?.let { model.requestSeekPreview(it.bvid, it.cid) }
    }
    LaunchedEffect(actionBvid, actionAid, ugc) {
        if (ugc && actionAid > 0) actionsModel.bind(actionBvid, actionAid, detail?.number("copyright", 1)?.toInt() ?: 1)
    }
    LaunchedEffect(ui.notice) { ui.notice?.let { snackbar.showSnackbar(it); model.clearNotice() } }
    LaunchedEffect(actions.notice) { actions.notice?.let { snackbar.showSnackbar(it); actionsModel.clearNotice() } }
    LaunchedEffect(actions.sentDanmaku) { actions.sentDanmaku?.let(model::addSentDanmaku) }
    LaunchedEffect(downloadState.notice) { downloadState.notice?.let { snackbar.showSnackbar(it); downloadModel.clearNotice() } }
    LaunchedEffect(settingsError) { settingsError?.let { snackbar.showSnackbar(it); settingsModel.clearError() } }
    fun changeFullscreen(value: Boolean) { expanded = value; landscapeExited = !value && landscape }
    BackHandler(fullPlayer && !pip) {
        changeFullscreen(false)
        fullscreenExitOrientation(resolvedPreferences.fullscreenMode)?.let { context.activity()?.requestedOrientation = it }
    }

    @Composable
    fun streamControls() {
        queue?.let { list ->
            TextButton(onClick = {
                if (list.entries.isEmpty()) queueModel.load() else showQueue = true
            }) { Text(list.title) }
        }
        Box {
            val tracks = source?.let { BiliMediaSources.videoTracks(it, quality, preferredCodecs) }.orEmpty()
            val actualQuality = tracks.firstOrNull()?.id ?: quality
            TextButton(onClick = { qualityMenu = true }, enabled = source?.video?.isNotEmpty() == true) { Text(source?.qualityNames?.get(actualQuality) ?: "画质 $actualQuality") }
            DropdownMenu(qualityMenu, { qualityMenu = false }) {
                (source?.qualityNames?.keys.orEmpty() + source?.video?.map(DashTrack::id).orEmpty()).distinct().sortedDescending().forEach { code ->
                    DropdownMenuItem(text = { Text(source?.qualityNames?.get(code) ?: code.toString()) }, enabled = source?.video?.any { it.id == code } == true,
                        onClick = { if (code != actualQuality) quality = code; qualityMenu = false })
                }
            }
        }
        Box {
            TextButton(onClick = { audioMenu = true }, enabled = source?.audio?.isNotEmpty() == true) { Text(audioQualityLabel(source?.let { selectAudioTrack(it.audio, audioQuality)?.id } ?: audioQuality)) }
            DropdownMenu(audioMenu, { audioMenu = false }) {
                source?.audio?.map(DashTrack::id)?.distinct()?.sortedDescending()?.forEach { code ->
                    DropdownMenuItem(text = { Text(audioQualityLabel(code)) }, onClick = { audioQuality = code; audioMenu = false })
                }
            }
        }
        Box {
            val tracks = source?.let { BiliMediaSources.videoTracks(it, quality, preferredCodecs) }.orEmpty()
            TextButton(onClick = { codecMenu = true }, enabled = source?.video?.isNotEmpty() == true) { Text(tracks.firstOrNull()?.let(::videoCodecFamily) ?: "编码") }
            DropdownMenu(codecMenu, { codecMenu = false }) {
                source?.video?.map(::videoCodecFamily)?.distinct()?.forEach { codec ->
                    DropdownMenuItem(text = { Text(codec) }, onClick = {
                        preferredCodecs = listOf(codec) + preferredCodecs.filterNot { it == codec }
                        settingsModel.set("preferCodecs", JsonArray(preferredCodecs.map(::JsonPrimitive)))
                        codecMenu = false
                    })
                }
            }
        }
        Box {
            TextButton(onClick = { repeatMenu = true }) { Text(PlaybackRepeatMode.from(resolvedPreferences.repeatMode).label) }
            DropdownMenu(repeatMenu, { repeatMenu = false }) {
                PlaybackRepeatMode.entries.forEach { mode ->
                    DropdownMenuItem(text = { Text(mode.label) }, onClick = { settingsModel.set("playRepeat", JsonPrimitive(mode.ordinal), PreferenceBox.VIDEO); repeatMenu = false })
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
        FilterChip(selected = showDanmaku, onClick = { showDanmaku = !showDanmaku; settingsModel.set("enableShowDanmaku", JsonPrimitive(showDanmaku)) }, label = { Text("弹幕") })
        TextButton(onClick = { danmakuSettings = true }) { Text("弹幕设置") }
        FilterChip(selected = background, onClick = { background = !background; settingsModel.set("continuePlayInBackground", JsonPrimitive(background)) }, label = { Text("后台播放") })
        TextButton(onClick = { source?.let { downloadModel.show(it, playlist, resolvedPreferences, savedSettings.bool("cachePlayInfo", true)) } }, enabled = source != null) { Text("缓存") }
        TextButton(onClick = {
            runOnMain {
                source?.let { current ->
                    val start = controller?.takeIf { ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken && isPlaybackMedia(it.currentMediaItem?.mediaId, current.downloadId) }
                        ?.let { current.globalPositionMs(it.currentMediaItemIndex, it.currentPosition) }
                    onAudio(current.bvid, current.cid, start)
                }
            }
        }, enabled = ugc && source?.audio?.isNotEmpty() == true) { Text("听视频") }
    }

    Scaffold(modifier = modifier, snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        if (!fullPlayer) TopAppBar(title = { Text("播放") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            val player = controller
            if (player != null && ownsCurrentMedia && activeOwner == ownershipToken) PlayerSurface(player, modifier = if (fullPlayer) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                danmaku = ui.danmaku, showDanmaku = showDanmaku, blockedWords = blockedWords, subtitles = ui.subtitleCues, preferences = resolvedPreferences, ownershipToken = ownershipToken,
                onPosition = { position = it }, fullscreen = fullPlayer && !pip, onFullscreen = ::changeFullscreen, error = error ?: ui.error, onRetry = { reload++ },
                onPip = { if (enterPlayerPip(context)) background = true else action { snackbar.showSnackbar("此设备无法进入画中画") } },
                seekPreview = ui.seekPreview, onSpeed = { settingsModel.set("playSpeedDefault", JsonPrimitive(it), PreferenceBox.VIDEO) },
                onPrevious = if (playback.size > 1) ({ movePlayback(-1) }) else null,
                onNext = if (playback.size > 1) ({ movePlayback(1) }) else null,
                interactionActive = tripling, extraControls = { if (fullPlayer) streamControls() })
            else Box(if (fullPlayer) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                if (error == null && ui.error == null) CircularProgressIndicator()
                else Column { Text(error ?: ui.error.orEmpty()); TextButton(onClick = { reload++ }) { Text("重试") } }
            }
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
                    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { streamControls() }
                }
                item {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TripleLikeButton(actions.liked, ugc && !actions.loading && !actions.busy, actions.hasTriple, actionsModel::like, actionsModel::triple) { tripling = it }
                        TextButton(onClick = actionsModel::showCoins, enabled = ugc && !actions.busy) { Text("投币") }
                        Box(Modifier.combinedClickable(
                            enabled = ugc && actionAid > 0 && !actions.busy,
                            onClick = { actionsModel.showFavorites(savedSettings.bool("enableQuickFav"), savedSettings.long("quickFavId").takeIf { it > 0 }) },
                            onLongClick = if (savedSettings.bool("enableQuickFav")) ({ actionsModel.showFavorites() }) else null,
                        ).padding(horizontal = 12.dp, vertical = 12.dp)) { Text("收藏", color = if (actions.favorited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
                        TextButton(onClick = { actionAid.takeIf { it > 0 }?.let(onReplies) }, enabled = actionAid > 0) { Text("评论 ${detail?.obj("stat")?.number("reply") ?: 0}") }
                        TextButton(onClick = {
                            val url = if (episodeId != null) "https://www.bilibili.com/bangumi/play/ep$episodeId" else "https://www.bilibili.com/video/$actionBvid"
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${source?.title.orEmpty()} $url"), "分享视频"))
                        }) { Text("分享") }
                    }
                }
                item {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        OutlinedTextField(value = actions.message, onValueChange = actionsModel::setMessage, placeholder = { Text("发送弹幕") }, singleLine = true, modifier = Modifier.weight(1f))
                        TextButton(onClick = { sendOptions = !sendOptions }) { Text("样式") }
                        TextButton(onClick = { source?.let { actionsModel.sendDanmaku(it.cid, position) } }, enabled = actions.message.isNotBlank() && source?.bvid?.isNotBlank() == true && !actions.busy) { Text("发送") }
                    }
                }
                if (sendOptions) item {
                    DanmakuSendOptions(actions, actionsModel::setDanmakuMode, actionsModel::setDanmakuFontSize, actionsModel::setDanmakuColor)
                }
                if (playlist.size > 1) item { Text(if (activeEpisodeId != null) "选集" else if (detail?.objects("pages").orEmpty().size > 1) "分P" else "合集", style = MaterialTheme.typography.titleMedium) }
                items(playlist, key = { "playlist-" + it.cid }) { item ->
                    if (playlist.size > 1) OutlinedButton(onClick = { selectPlayback(item) }, modifier = Modifier.fillMaxWidth()) { Text(item.title + if (source?.cid == item.cid) " · 正在播放" else "") }
                }
                if (related.isNotEmpty()) item { Text("相关推荐", style = MaterialTheme.typography.titleMedium) }
                items(related, key = { "related-${it.text("bvid")}" }) { item ->
                    OutlinedCard(onClick = { onVideo(item.text("bvid")) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) { Text(item.text("title")); Text(item.obj("owner").text("name"), style = MaterialTheme.typography.bodySmall) } }
                }
            }
        }
    }
    VideoActionsDialogs(actionsModel, actions, resolvedPreferences.coinWithLike) { settingsModel.set("coinWithLike", JsonPrimitive(it)) }
    if (danmakuSettings) DanmakuSettingsDialog(resolvedPreferences, { danmakuSettings = false }, settingsModel::saveDanmaku)
    if (showQueue) queue?.let { list ->
        MediaQueueSheet(list, actionBvid, queueModel, onNotice, mediaCover, onDismiss = { showQueue = false },
            onSelect = { showQueue = false; selectPlayback(it) })
    }
    VideoDownloadDialog(downloadModel, downloadState, source, { settingsModel.set("cachePlayInfo", JsonPrimitive(it)) }) {
        action { context.startActivity(Intent("com.example.piliplus.SHORTCUT", android.net.Uri.parse("piliplus://download")).setPackage(context.packageName)) }
    }
}
