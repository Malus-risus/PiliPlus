package com.example.piliplus.feature.player

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@UnstableApi
private fun saveOfflineProgress(context: Context, player: MediaController, ownershipToken: String, progressStore: PlaybackProgressStore?): PlaybackPosition? {
    if (PlaybackTransport.ownerToken != ownershipToken) return null
    val item = player.currentMediaItem ?: return null
    val metadata = item.mediaMetadata
    val extras = metadata.extras ?: return null
    val bvid = extras.getString("bvid").orEmpty()
    val cid = extras.getLong("cid")
    if (bvid.isBlank() || cid <= 0) return null
    val progress = item.progressForPersistence(player.currentPosition, player.duration) ?: return null
    val value = PlaybackPosition(bvid, cid, progress.positionMs, progress.durationMs, metadata.title?.toString().orEmpty(), extras.getString("cover").orEmpty())
    context.getSharedPreferences("playback-progress", Context.MODE_PRIVATE).edit().putLong("$bvid-$cid", value.positionMs).apply()
    progressStore?.let { store -> PlaybackProgressSaves.save(store, value) }
    return value
}

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun OfflinePlayerScreen(downloadId: String, onBack: () -> Unit = {}, modifier: Modifier = Modifier, progressStore: PlaybackProgressStore? = null) {
    val context = LocalContext.current
    val ownershipToken = remember { java.util.UUID.randomUUID().toString() }
    val currentProgressStore by rememberUpdatedState(progressStore)
    val configuration = LocalConfiguration.current
    val pip = remember(configuration) { context.activity()?.isInPictureInPictureMode == true }
    var fullscreen by remember { mutableStateOf(false) }
    val downloads by OfflineDownloads.entries.collectAsState()
    val download = downloads.firstOrNull { it.id == downloadId }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(downloadId, reload, progressStore) {
        error = null
        val previousProgress = controller?.let { saveOfflineProgress(context, it, ownershipToken, currentProgressStore) }
        if (PlaybackTransport.ownerToken == ownershipToken) controller?.pause()
        controller?.release(); controller = null
        var pendingController: MediaController? = null
        try {
            OfflineDownloads.manager(context); OfflineDownloads.refresh(context)
            val entry = requireNotNull(OfflineDownloads.entries.value.firstOrNull { it.id == downloadId }) { "未找到下载记录" }
            require(entry.complete) { "视频尚未下载完成" }
            val items = OfflineDownloads.playlist(entry)
            val savedPosition = previousProgress?.takeIf { it.bvid == entry.bvid && it.cid == entry.cid }?.positionMs
                ?: if (entry.bvid.isBlank() || entry.cid <= 0) null
                    else if (progressStore != null) PlaybackProgressSaves.read(progressStore, entry.bvid, entry.cid)
                    else withContext(Dispatchers.IO) {
                        val preferences = context.getSharedPreferences("playback-progress", Context.MODE_PRIVATE)
                        val key = "${entry.bvid}-${entry.cid}"
                        if (preferences.contains(key)) preferences.getLong(key, 0) else null
                    }
            val initial = offlineStartPosition(offlinePlaybackTimeline(entry.partCount, entry.progressiveDurationsMs, entry.durationMs),
                savedPosition, items.indexOfFirst { it.mediaId == downloadId }.coerceAtLeast(0))
            val player = mediaController(context)
            pendingController = player
            PlaybackTransport.ownerToken = ownershipToken
            PlaybackTransport.offlineOnly = true
            PlaybackTransport.repository = null; PlaybackTransport.progressStore = progressStore; PlaybackTransport.stopAtMs = 0
            player.setMediaItems(items, initial.mediaItemIndex, initial.positionMs)
            player.prepare(); player.play()
            controller = player
            pendingController = null
        } catch (exception: Exception) { if (exception is CancellationException) throw exception; error = exception.message ?: "离线播放失败" }
        finally {
            pendingController?.let { player -> if (PlaybackTransport.ownerToken == ownershipToken) player.pause(); player.release() }
        }
    }
    DisposableEffect(controller) {
        val player = controller
        val listener = object : Player.Listener { override fun onPlayerError(exception: PlaybackException) { if (PlaybackTransport.ownerToken == ownershipToken) error = "离线文件缺失或损坏：${exception.errorCodeName}" } }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    DisposableEffect(Unit) {
        onDispose {
            controller?.let { saveOfflineProgress(context, it, ownershipToken, currentProgressStore) }
            if (PlaybackTransport.ownerToken == ownershipToken) controller?.pause()
            controller?.release()
        }
    }
    BackHandler(fullscreen && !pip) { fullscreen = false; context.activity()?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    Scaffold(modifier = modifier, topBar = { if (!fullscreen && !pip) TopAppBar(title = { Text(download?.groupTitle ?: "离线播放") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            controller?.let { PlayerSurface(it, modifier = Modifier.fillMaxWidth().weight(1f), showDanmaku = false,
                fullscreen = fullscreen, onFullscreen = { expanded -> fullscreen = expanded }, onPip = { enterPlayerPip(context) },
                error = error, onRetry = { reload++ }, ownershipToken = ownershipToken) }
                ?: if (error == null) CircularProgressIndicator() else Unit
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
