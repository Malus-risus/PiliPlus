package com.example.piliplus.feature.player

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

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun OfflinePlayerScreen(downloadId: String, onBack: () -> Unit = {}, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val ownershipToken = remember { java.util.UUID.randomUUID().toString() }
    val configuration = LocalConfiguration.current
    val pip = remember(configuration) { context.activity()?.isInPictureInPictureMode == true }
    var fullscreen by remember { mutableStateOf(false) }
    val downloads by OfflineDownloads.entries.collectAsState()
    val download = downloads.firstOrNull { it.id == downloadId }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(downloadId, reload) {
        error = null
        if (PlaybackTransport.ownerToken == ownershipToken) controller?.pause()
        controller?.release(); controller = null
        try {
            OfflineDownloads.manager(context); OfflineDownloads.refresh(context)
            val entry = requireNotNull(OfflineDownloads.entries.value.firstOrNull { it.id == downloadId }) { "未找到下载记录" }
            require(entry.complete) { "视频尚未下载完成" }
            val items = OfflineDownloads.playlist(entry)
            PlaybackTransport.offlineOnly = true
            PlaybackTransport.repository = null; PlaybackTransport.progressStore = null; PlaybackTransport.stopAtMs = 0
            val player = mediaController(context)
            PlaybackTransport.ownerToken = ownershipToken
            controller = player
            player.setMediaItems(items, items.indexOfFirst { it.mediaId == downloadId }.coerceAtLeast(0), 0)
            player.prepare(); player.play()
        } catch (exception: Exception) { if (exception is CancellationException) throw exception; error = exception.message ?: "离线播放失败" }
    }
    DisposableEffect(controller) {
        val player = controller
        val listener = object : Player.Listener { override fun onPlayerError(exception: PlaybackException) { if (PlaybackTransport.ownerToken == ownershipToken) error = "离线文件缺失或损坏：${exception.errorCodeName}" } }
        player?.addListener(listener)
        onDispose { player?.removeListener(listener) }
    }
    DisposableEffect(Unit) { onDispose { if (PlaybackTransport.ownerToken == ownershipToken) controller?.pause(); controller?.release() } }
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
