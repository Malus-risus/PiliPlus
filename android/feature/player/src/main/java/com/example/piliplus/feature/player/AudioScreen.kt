package com.example.piliplus.feature.player

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.*

/** Native counterpart of the original listener page: plays a video's audio track without decoding video. */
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
    val ownershipToken = remember { java.util.UUID.randomUUID().toString() }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    val model: AudioPlaybackViewModel = viewModel(key = "audio-$bvid", factory = AudioPlaybackViewModel.factory(repository))
    val ui by model.state.collectAsStateWithLifecycle()
    val detail = ui.detail
    var selectedCid by remember(bvid, cid) { mutableLongStateOf(cid ?: 0) }
    var pendingStartMs by rememberSaveable(bvid, cid, startMs) { mutableStateOf(startMs?.takeIf { it >= 0 }) }
    var initialCid by rememberSaveable(bvid, cid, startMs) { mutableStateOf(cid?.takeIf { it > 0 }) }
    var configuredMediaId by rememberSaveable(bvid, cid, startMs) { mutableStateOf<String?>(null) }
    var source by remember(bvid) { mutableStateOf<PlaybackSource?>(null) }
    var artwork by remember(bvid) { mutableStateOf<ImageBitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var repeat by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var stopAfter by remember { mutableIntStateOf(0) }
    val progressPreferences = remember(context) { context.getSharedPreferences("playback-progress", Context.MODE_PRIVATE) }
    LaunchedEffect(reload) { if (controller == null) try { controller = mediaController(context) } catch (exception: Exception) { if (exception is CancellationException) throw exception; error = exception.message } }
    // Releasing this UI controller retains the media session and background audio notification.
    DisposableEffect(Unit) { onDispose { controller?.release() } }
    DisposableEffect(controller) {
        val player = controller
        val listener = object : Player.Listener { override fun onPlayerError(exception: PlaybackException) { if (PlaybackTransport.ownerToken == ownershipToken) error = "音频播放失败 ${exception.errorCodeName} · ${exception.message.orEmpty()}" } }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    LaunchedEffect(bvid, selectedCid, preferences.videoQuality, reload) {
        model.load(bvid, selectedCid, preferences.videoQuality, force = reload > 0)
    }
    LaunchedEffect(ui.artworkBytes) {
        artwork = ui.artworkBytes?.let { bytes -> withContext(Dispatchers.IO) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() } }
    }
    LaunchedEffect(controller, preferences.speed) { controller?.setPlaybackSpeed(preferences.speed) }
    LaunchedEffect(controller, preferences.repeatMode) {
        repeat = if (preferences.repeatMode == 2) Player.REPEAT_MODE_ONE else if (preferences.repeatMode == 3) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
        controller?.repeatMode = repeat
    }
    LaunchedEffect(controller, ui.source, preferences.audioQuality, reload, startMs) {
        val player = controller ?: return@LaunchedEffect
        val metadata = detail ?: return@LaunchedEffect
        val media = ui.source ?: return@LaunchedEffect
        loading = true; error = null
        try {
            val track = requireNotNull(media.audio.filter { it.id == preferences.audioQuality }.ifEmpty { media.audio.filter { it.codecs.startsWith("mp4a") }.ifEmpty { media.audio } }.maxByOrNull(DashTrack::bandwidth)) { "该视频没有独立音频轨道" }
            val old = source
            if (old != null && player.currentMediaItem?.mediaId == old.downloadId) {
                val progress = PlaybackPosition(old.bvid, old.cid, player.currentPosition.coerceAtLeast(0), old.durationMs, old.title, old.cover)
                progressPreferences.edit().putLong("${old.bvid}-${old.cid}", progress.positionMs).apply()
                progressStore?.let { PlaybackProgressSaves.write(it, progress) }
            }
            PlaybackTransport.ownerToken = ownershipToken
            PlaybackTransport.headers = repository.api.mediaHeaders(track.url, "https://www.bilibili.com/video/$bvid"); PlaybackTransport.offlineOnly = false; PlaybackTransport.repository = repository; PlaybackTransport.progressStore = progressStore
            val item = MediaItem.Builder().setMediaId(media.downloadId).setUri(track.url).setMimeType(MimeTypes.AUDIO_MP4)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(media.title).setArtist(metadata.obj("owner").text("name"))
                    .setArtworkUri(media.cover.takeIf(String::isNotBlank)?.let(android.net.Uri::parse))
                    .setExtras(android.os.Bundle().apply { putString("bvid", bvid); putLong("cid", media.cid); putLong("durationMs", media.durationMs); putString("cover", media.cover) }).build()).build()
            if (initialCid == null) initialCid = media.cid
            val previousPosition = player.currentPosition.takeIf { configuredMediaId == media.downloadId && player.currentMediaItem?.mediaId == media.downloadId }
            val resume = pendingStartMs?.takeIf { initialCid == media.cid } ?: previousPosition ?: 0L
            player.setPlaybackSpeed(preferences.speed)
            check(player.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM)) { "播放器不支持设置播放流" }
            player.setMediaItem(item, clampStartPosition(resume, media.durationMs)); player.prepare(); player.play()
            configuredMediaId = media.downloadId
            if (initialCid == media.cid) pendingStartMs = null
            source = media
        } catch (exception: Exception) { if (exception is CancellationException) throw exception; error = exception.message }
        finally { loading = false }
    }
    LaunchedEffect(stopAfter) { PlaybackTransport.stopAtMs = if (stopAfter > 0) System.currentTimeMillis() + stopAfter * 60_000L else 0; if (stopAfter > 0) { delay(stopAfter * 60_000L); controller?.pause(); stopAfter = 0 } }
    Scaffold(modifier = modifier, topBar = { TopAppBar(title = { Text("听视频") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (loading || ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            artwork?.let { Image(it, contentDescription = "视频封面", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().weight(1f)) } ?: Spacer(Modifier.weight(1f))
            Text(detail?.text("title") ?: bvid, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(vertical = 12.dp))
            Text(detail?.obj("owner")?.text("name").orEmpty())
            (error ?: ui.error)?.let { Text(it, color = MaterialTheme.colorScheme.error); TextButton(onClick = { reload++ }) { Text("重试") } }
            controller?.let { PlayerSurface(it, modifier = Modifier.fillMaxWidth().height(128.dp), showDanmaku = false, video = false, preferences = preferences, ownershipToken = ownershipToken) }
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { repeat = if (repeat == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE; controller?.repeatMode = repeat }) { Text(if (repeat == Player.REPEAT_MODE_ONE) "单曲循环" else "顺序播放") }
                TextButton(onClick = { stopAfter = when (stopAfter) { 0 -> 15; 15 -> 30; 30 -> 60; else -> 0 } }) { Text(if (stopAfter > 0) "$stopAfter 分钟后停止" else "定时停止") }
                TextButton(onClick = { controller?.pause() }) { Text("停止后台播放") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                detail?.objects("pages")?.forEach { page -> TextButton(onClick = { selectedCid = page.number("cid") }) { Text("P${page.number("page")} ${page.text("part")}") } }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
