package com.example.piliplus.feature.player

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonPrimitive

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun AudioScreen(
    repository: BiliRepository,
    bvid: String,
    onBack: () -> Unit = {},
    cid: Long? = null,
    progressStore: PlaybackProgressStore? = null,
    preferences: PlayerPreferences = PlayerPreferences(),
    modifier: Modifier = Modifier,
    startMs: Long? = null,
) {
    val context = LocalContext.current
    val settings: PlayerSettingsViewModel = viewModel(key = "player-settings", factory = PlayerSettingsViewModel.factory(context))
    val saved by settings.state.collectAsStateWithLifecycle()
    val settingsError by settings.error.collectAsStateWithLifecycle()
    val wifi = remember(context) { context.playerOnWifi() }
    val audioQuality = saved.int(if (wifi) "defaultAudioQa" else "defaultAudioQaCellular", if (wifi) preferences.audioQuality else 30280)
    val resolvedPreferences = preferences.withSettings(saved)
    val model: AudioPlaybackViewModel = viewModel(key = "audio-$bvid", factory = AudioPlaybackViewModel.factory(repository))
    val ui by model.state.collectAsStateWithLifecycle()
    val actionsModel: VideoActionsViewModel = viewModel(key = "audio-actions-$bvid", factory = VideoActionsViewModel.factory(repository))
    val actions by actionsModel.state.collectAsStateWithLifecycle()
    val ownershipToken = remember(model) { java.util.UUID.randomUUID().toString() }
    val activeOwner by PlaybackTransport.owners.collectAsStateWithLifecycle()
    var ownsCurrentMedia by remember(model) { mutableStateOf(model.lastOwnershipToken != null && PlaybackTransport.ownerToken == model.lastOwnershipToken) }
    var controller by remember(model) { mutableStateOf<MediaController?>(null) }
    var activeBvid by rememberSaveable(bvid, cid) { mutableStateOf(bvid) }
    var selectedCid by rememberSaveable(bvid, cid) { mutableLongStateOf(cid ?: 0) }
    var source by remember(model) { mutableStateOf(model.configuredSource) }
    var artwork by remember(bvid) { mutableStateOf<ImageBitmap?>(null) }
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
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val progressPreferences = remember(context) { context.getSharedPreferences("playback-progress", Context.MODE_PRIVATE) }
    val detail = ui.detail
    val playlist = ui.playlist

    fun ownsPlayer(): Boolean = ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken &&
        isPlaybackMedia(controller?.currentMediaItem?.mediaId, source?.downloadId.orEmpty())
    fun progress(player: MediaController, media: PlaybackSource): PlaybackPosition? =
        media.playbackTimeline().progressForPersistence(0, player.currentPosition)?.let {
            PlaybackPosition(media.bvid, media.cid, it.positionMs, it.durationMs, media.title, media.cover)
        }
    fun selectPlayback(item: VideoPlaylistItem) { activeBvid = item.bvid; selectedCid = item.cid }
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
                if (media != null && ownsCurrentMedia && PlaybackTransport.ownerToken == ownershipToken && isPlaybackMedia(player.currentMediaItem?.mediaId, media.downloadId)) {
                    progress(player, media)?.let { value ->
                        progressPreferences.edit().putLong("${value.bvid}-${value.cid}", value.positionMs).apply()
                        progressStore?.let { PlaybackProgressSaves.save(it, value) }
                    }
                    model.playbackIntent.onDetached(player.playWhenReady)
                    if (context.activity()?.isChangingConfigurations != true) { player.pause(); PlaybackTransport.stopAtMs = 0 }
                }
                player.release()
            }
        }
    }
    LaunchedEffect(reload) {
        if (controller != null || PlaybackTransport.ownerToken != ownershipToken) return@LaunchedEffect
        try {
            val connected = mediaController(context)
            if (PlaybackTransport.ownerToken == ownershipToken) controller = connected else connected.release()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "播放器连接失败" }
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
    LaunchedEffect(activeBvid, selectedCid, preferences.videoQuality, reload) {
        model.load(activeBvid, selectedCid, preferences.videoQuality, force = reload != appliedReload, startMs = startMs, initialCid = cid)
        appliedReload = reload
    }
    LaunchedEffect(ui.artworkBytes) {
        artwork = ui.artworkBytes?.let { bytes -> withContext(Dispatchers.IO) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() } }
    }
    LaunchedEffect(saved.int("audioPlayMode", 1)) { repeat = audioRepeatMode(saved.int("audioPlayMode", 1)) }
    LaunchedEffect(controller, ui.source, ui.loading, audioQuality, reload) {
        val player = controller ?: return@LaunchedEffect
        val metadata = detail ?: return@LaunchedEffect
        val media = ui.source ?: return@LaunchedEffect
        if (ui.loading || ui.error != null || PlaybackTransport.ownerToken != ownershipToken || media.bvid != activeBvid || selectedCid > 0 && media.cid != selectedCid) return@LaunchedEffect
        loading = true; error = null
        try {
            val track = requireNotNull(selectAudioTrack(media.audio, audioQuality)) { "该视频没有独立音频轨道" }
            val previous = source ?: model.configuredSource
            val previousMatches = ownsCurrentMedia && previous != null && isPlaybackMedia(player.currentMediaItem?.mediaId, previous.downloadId)
            val previousPosition = player.currentPosition.takeIf { previousMatches && previous?.downloadId == media.downloadId }
            if (previous != null && previousMatches) progress(player, previous)?.let { value ->
                progressPreferences.edit().putLong("${value.bvid}-${value.cid}", value.positionMs).apply()
                progressStore?.let { PlaybackProgressSaves.write(it, value) }
            }
            if (PlaybackTransport.ownerToken != ownershipToken) return@LaunchedEffect
            PlaybackTransport.headers = repository.api.mediaHeaders(track.url, "https://www.bilibili.com/video/${media.bvid}")
            PlaybackTransport.offlineOnly = false; PlaybackTransport.repository = repository; PlaybackTransport.progressStore = progressStore
            val item = MediaItem.Builder().setMediaId(media.downloadId).setUri(track.url).setMimeType(MimeTypes.AUDIO_MP4)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(media.title).setArtist(metadata.obj("owner").text("name"))
                    .setArtworkUri(media.cover.takeIf(String::isNotBlank)?.let(Uri::parse))
                    .setExtras(android.os.Bundle().apply { putString("bvid", media.bvid); putLong("cid", media.cid); putString("cover", media.cover) }).build())
                .build().withPlaybackTimeline(PlaybackTimeline(declaredDurationMs = media.durationMs))
            val configuration = VideoPlaybackConfiguration(media.downloadId, 0, audioQuality, emptyList())
            val shouldPlay = model.playbackIntent.shouldPlay(configuration, player.currentMediaItem?.mediaId.takeIf { ownsCurrentMedia }, player.playWhenReady)
            check(player.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM)) { "播放器不支持设置播放流" }
            player.setPlaybackSpeed(speed); player.repeatMode = Player.REPEAT_MODE_OFF
            player.setMediaItem(item, model.resolveStartPosition(previousPosition, media))
            player.playWhenReady = shouldPlay; player.prepare()
            source = media; ownsCurrentMedia = true
            model.onMediaConfigured(media, configuration, shouldPlay)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "音频播放失败" }
        finally { loading = false }
    }
    LaunchedEffect(controller, activeOwner, source) {
        val player = controller ?: return@LaunchedEffect
        if (!ownsPlayer()) return@LaunchedEffect
        playing = player.isPlaying
        while (isActive && ownsPlayer()) {
            position = player.currentPlaybackPositionMs() ?: 0
            duration = player.completePlaybackDurationMs()
            delay(100)
        }
    }
    LaunchedEffect(controller, source, stopAt, activeOwner, waitForCompletion) {
        if (!ownsPlayer()) return@LaunchedEffect
        PlaybackTransport.stopAtMs = if (waitForCompletion) 0 else stopAt
        if (stopAt <= 0) return@LaunchedEffect
        val deadline = stopAt
        delay((deadline - System.currentTimeMillis()).coerceAtLeast(0))
        if (!ownsPlayer()) return@LaunchedEffect
        PlaybackTransport.stopAtMs = 0
        if (waitForCompletion) timerWaiting = true else controller?.pause()
        stopAt = 0
    }
    LaunchedEffect(detail?.number("aid"), activeBvid) { detail?.number("aid")?.takeIf { it > 0 }?.let { actionsModel.bind(activeBvid, it, detail?.number("copyright", 1)?.toInt() ?: 1) } }
    LaunchedEffect(actions.notice) { actions.notice?.let { snackbar.showSnackbar(it); actionsModel.clearNotice() } }
    LaunchedEffect(settingsError) { settingsError?.let { snackbar.showSnackbar(it); settings.clearError() } }

    @Composable
    fun information() {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            artwork?.let { Image(it, "视频封面", contentScale = ContentScale.Fit, modifier = Modifier.widthIn(max = 302.dp).fillMaxWidth().height(170.dp)) }
            Text(detail?.text("title") ?: bvid, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(vertical = 12.dp))
            source?.pageTitle?.takeIf { it != source?.videoTitle }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            val owner = detail?.obj("owner")
            TextButton(onClick = { navigate("member", mapOf("mid" to owner?.number("mid").toString())) }, enabled = (owner?.number("mid") ?: 0) > 0) { Text(owner?.text("name").orEmpty()) }
            Text(detail?.text("desc").orEmpty())
        }
    }
    @Composable
    fun controls() {
        Column {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TripleLikeButton(actions.liked, !actions.loading && !actions.busy, actions.hasTriple, actionsModel::like, actionsModel::triple) { }
                TextButton(onClick = actionsModel::showCoins, enabled = !actions.busy) { Text("投币") }
                TextButton(onClick = { actionsModel.showFavorites() }, enabled = !actions.busy) { Text(if (actions.favorited) "已收藏" else "收藏") }
                TextButton(onClick = { navigate("reply", mapOf("oid" to detail?.number("aid").toString(), "type" to "1")) }, enabled = (detail?.number("aid") ?: 0) > 0) { Text("评论") }
                TextButton(onClick = { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${source?.title.orEmpty()} https://www.bilibili.com/video/$activeBvid"), "分享视频")) }) { Text("分享") }
            }
            Slider((seekTarget ?: position).toFloat().coerceIn(0f, duration.coerceAtLeast(1).toFloat()), { seekTarget = it.toLong() },
                onValueChangeFinished = { if (ownsPlayer()) seekTarget?.let { controller?.seekPlaybackPosition(it) }; seekTarget = null },
                valueRange = 0f..duration.coerceAtLeast(1).toFloat(), enabled = ownsPlayer() && duration > 0)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(formatPlaybackTime(position)); Text(formatPlaybackTime(duration)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { repeatDialog = true }) { Text(PlaybackRepeatMode.from(repeat).label) }
                IconButton(onClick = { movePlayback(-1) }, enabled = ownsPlayer()) { Icon(Icons.Default.SkipPrevious, "上一首") }
                IconButton(onClick = { if (ownsPlayer()) controller?.let { if (it.isPlaying) it.pause() else { if (it.playbackState == Player.STATE_ENDED) it.seekTo(0); it.play() } } }, enabled = ownsPlayer()) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "暂停" else "播放") }
                IconButton(onClick = { movePlayback(1) }, enabled = ownsPlayer()) { Icon(Icons.Default.SkipNext, "下一首") }
                TextButton(onClick = { playlistDialog = true }) { Text("播放列表") }
            }
            if (buffering) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
    Scaffold(modifier = modifier, snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        TopAppBar(title = { Text("听视频") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } },
            actions = { TextButton(onClick = { timerDialog = true }) { Text(if (stopAt > 0 || timerWaiting) "定时已开启" else "定时关闭") } })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp, vertical = 16.dp)) {
            if (loading || ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            (error ?: ui.error)?.let { Text(it, color = MaterialTheme.colorScheme.error); TextButton(onClick = { reload++ }) { Text("重试") } }
            BoxWithConstraints(Modifier.weight(1f)) {
                if (maxWidth > maxHeight) Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { information() }; Box(Modifier.weight(1f)) { controls() } }
                else Column(Modifier.fillMaxSize()) { Box(Modifier.weight(1f)) { information() }; controls() }
            }
        }
    }
    VideoActionsDialogs(actionsModel, actions, resolvedPreferences.coinWithLike) { settings.set("coinWithLike", JsonPrimitive(it)) }
    if (playlistDialog) AlertDialog(onDismissRequest = { playlistDialog = false }, title = { Text("播放列表") },
        text = { LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) { items(playlist) { item -> TextButton(onClick = { selectPlayback(item); playlistDialog = false }) { Text(item.title + if (item.cid == source?.cid) " · 正在播放" else "") } } } },
        confirmButton = { TextButton(onClick = { playlistDialog = false }) { Text("关闭") } })
    if (repeatDialog) AlertDialog(onDismissRequest = { repeatDialog = false }, title = { Text("播放设置") }, text = {
        Column {
            Text("播放倍速 ($speed)")
            Slider(speed.coerceIn(0.5f, 2f), { speed = it }, onValueChangeFinished = { if (ownsPlayer()) controller?.setPlaybackSpeed(speed) }, valueRange = 0.5f..2f, steps = 14)
            PlaybackRepeatMode.entries.take(4).forEach { mode -> TextButton(onClick = { repeat = mode.ordinal; settings.set("audioPlayMode", JsonPrimitive(repeat)); repeatDialog = false }) { Text(mode.label) } }
        }
    }, confirmButton = { TextButton(onClick = { repeatDialog = false }) { Text("关闭") } })
    if (timerDialog) AlertDialog(onDismissRequest = { timerDialog = false }, title = { Text("定时关闭") }, text = {
        Column {
            Row { listOf(15, 30, 45, 60).forEach { value -> TextButton(onClick = { minutes = value.toString() }) { Text("$value") } } }
            OutlinedTextField(minutes, { minutes = it }, label = { Text("分钟") }, singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(waitForCompletion, { waitForCompletion = it }); Text("等待当前音频播放结束") }
            TextButton(onClick = { stopAt = 0; timerWaiting = false; timerDialog = false }) { Text("取消定时") }
        }
    }, confirmButton = { TextButton(onClick = { stopAt = System.currentTimeMillis() + requireNotNull(minutes.toIntOrNull()) * 60_000L; timerWaiting = false; timerDialog = false }, enabled = minutes.toIntOrNull()?.let { it > 0 } == true) { Text("确定") } },
        dismissButton = { TextButton(onClick = { timerDialog = false }) { Text("取消") } })
}
