package com.example.piliplus.feature.player

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal fun runOnMain(block: () -> Unit) {
    val main = android.os.Looper.getMainLooper()
    if (android.os.Looper.myLooper() == main) block() else android.os.Handler(main).post { block() }
}

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun LiveRoomScreen(repository: BiliRepository, roomId: Long, onBack: () -> Unit = {}, onUploader: (Long) -> Unit = {}, preferences: PlayerPreferences = PlayerPreferences(), modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val settings: PlayerSettingsViewModel = viewModel(key = "player-settings", factory = PlayerSettingsViewModel.factory(context))
    val saved by settings.state.collectAsStateWithLifecycle()
    val settingsError by settings.error.collectAsStateWithLifecycle()
    val resolvedPreferences = preferences.withSettings(saved, live = true)
    val wifi = remember(context) { context.playerOnWifi() }
    val defaultQuality = saved.int(if (wifi) "liveQuality" else "liveQualityCellular", if (wifi) 10000 else 400)
    val preferredStream = (saved.value("liveStream") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    val model: LivePlaybackViewModel = viewModel(key = "live-$roomId", factory = LivePlaybackViewModel.factory(repository))
    val ui by model.state.collectAsStateWithLifecycle()
    val ownershipToken = remember(model) { java.util.UUID.randomUUID().toString() }
    val activeOwner by PlaybackTransport.owners.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val backgroundPlayback = remember(model) { BackgroundPlayback() }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var controller by remember(model) { mutableStateOf<MediaController?>(null) }
    var configuredMediaId by remember(model) { mutableStateOf<String?>(null) }
    var quality by rememberSaveable(roomId) { mutableIntStateOf(defaultQuality) }
    var cdn by rememberSaveable(roomId) { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }
    var appliedReload by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var background by remember { mutableStateOf(resolvedPreferences.backgroundPlay) }
    var showDanmaku by remember { mutableStateOf(resolvedPreferences.showDanmaku) }
    var onlyAudio by rememberSaveable(roomId) { mutableStateOf(false) }
    var qualityMenu by remember { mutableStateOf(false) }
    var streamMenu by remember { mutableStateOf(false) }
    var cdnMenu by remember { mutableStateOf(false) }
    var danmakuSettings by remember { mutableStateOf(false) }
    var composeMessage by remember { mutableStateOf(false) }
    var showErrorDialog by remember { mutableStateOf(true) }
    val available = ui.streams
    val stream = available.getOrNull(cdn)
    val realRoomId = ui.roomId.takeIf { it > 0 } ?: roomId
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val pip = context.activity()?.isInPictureInPictureMode == true
    var expanded by remember { mutableStateOf(false) }
    var landscapeExited by remember { mutableStateOf(false) }
    val fullPlayer = pip || expanded || landscape && !landscapeExited
    LaunchedEffect(landscape) { if (!landscape) landscapeExited = false }
    val chatScroll = rememberLazyListState()

    fun ownsPlayer(): Boolean = android.os.Looper.myLooper() == android.os.Looper.getMainLooper() &&
        PlaybackTransport.ownerToken == ownershipToken && configuredMediaId != null &&
        controller?.currentMediaItem?.mediaId == configuredMediaId

    DisposableEffect(ownershipToken) {
        PlaybackTransport.ownerToken = ownershipToken
        onDispose {
            runOnMain {
                if (!background && context.activity()?.isInPictureInPictureMode != true && ownsPlayer()) controller?.pause()
                controller?.release()
            }
        }
    }
    LaunchedEffect(reload) {
        if (controller != null || PlaybackTransport.ownerToken != ownershipToken) return@LaunchedEffect
        withContext(Dispatchers.Main.immediate) {
            try {
                val connected = mediaController(context)
                if (PlaybackTransport.ownerToken == ownershipToken) controller = connected else connected.release()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "播放器连接失败" }
        }
    }
    DisposableEffect(controller, lifecycle, background, available) {
        val player = controller
        val observer = LifecycleEventObserver { _, event ->
            runOnMain {
                val owner = ownsPlayer()
                if (event == Lifecycle.Event.ON_STOP && backgroundPlayback.stop(player?.isPlaying == true, background, context.activity()?.isInPictureInPictureMode == true, owner)) player?.pause()
                if (event == Lifecycle.Event.ON_START && backgroundPlayback.start(owner)) player?.play()
            }
        }
        val listener = object : Player.Listener {
            override fun onPlayerError(exception: PlaybackException) {
                runOnMain {
                    if (!ownsPlayer()) return@runOnMain
                    error = "直播播放失败 ${exception.errorCodeName}"
                    val current = available.getOrNull(cdn)
                    val next = available.indices.firstOrNull { it > cdn && available[it].key == current?.key }
                    if (next != null) cdn = next
                }
            }
        }
        lifecycle.addObserver(observer); runOnMain { player?.addListener(listener) }
        onDispose { runOnMain { lifecycle.removeObserver(observer); player?.removeListener(listener) } }
    }
    LaunchedEffect(roomId, quality, reload, preferredStream, onlyAudio) {
        error = null; showErrorDialog = true
        model.load(roomId, quality, force = reload != appliedReload, preferredStream = preferredStream, onlyAudio = onlyAudio)
        appliedReload = reload
    }
    LaunchedEffect(defaultQuality) { quality = defaultQuality }
    LaunchedEffect(available) { cdn = 0 }
    LaunchedEffect(resolvedPreferences.backgroundPlay) { background = resolvedPreferences.backgroundPlay }
    LaunchedEffect(resolvedPreferences.showDanmaku) { showDanmaku = resolvedPreferences.showDanmaku }
    LaunchedEffect(controller, stream, ui.loading) {
        val player = controller ?: return@LaunchedEffect
        val selected = stream ?: return@LaunchedEffect
        if (ui.loading || ui.error != null || PlaybackTransport.ownerToken != ownershipToken) return@LaunchedEffect
        withContext(Dispatchers.Main.immediate) {
            error = null
            try {
                PlaybackTransport.headers = repository.api.mediaHeaders(selected.uri, "https://live.bilibili.com/$realRoomId")
                PlaybackTransport.offlineOnly = false; PlaybackTransport.repository = null; PlaybackTransport.progressStore = null; PlaybackTransport.stopAtMs = 0
                val item = MediaItem.Builder().setMediaId("live-$realRoomId").setUri(selected.uri)
                    .setMimeType(if (selected.format == "flv") "video/x-flv" else MimeTypes.APPLICATION_M3U8)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(ui.title.ifBlank { "直播间 $realRoomId" }).build()).build()
                check(player.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM)) { "播放器不支持设置直播流" }
                player.setPlaybackSpeed(1f); player.repeatMode = Player.REPEAT_MODE_OFF
                player.setMediaItem(item); configuredMediaId = item.mediaId
                player.prepare(); player.play()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "直播播放失败" }
        }
    }
    LaunchedEffect(ui.notice) { ui.notice?.let { snackbar.showSnackbar(it); model.clearNotice() } }
    LaunchedEffect(settingsError) { settingsError?.let { snackbar.showSnackbar(it); settings.clearError() } }
    fun changeFullscreen(value: Boolean) { expanded = value; landscapeExited = !value && landscape }
    BackHandler(fullPlayer && !pip) {
        changeFullscreen(false)
        fullscreenExitOrientation(resolvedPreferences.fullscreenMode)?.let { context.activity()?.requestedOrientation = it }
    }

    @Composable
    fun streamControls() {
        TextButton(onClick = { reload++ }) { Text("刷新") }
        Box {
            TextButton(onClick = { qualityMenu = true }, enabled = stream != null) { Text(ui.qualityNames[stream?.quality ?: quality] ?: liveQualityLabel(stream?.quality ?: quality)) }
            DropdownMenu(qualityMenu, { qualityMenu = false }) {
                stream?.qualities.orEmpty().forEach { qn ->
                    DropdownMenuItem(text = { Text(ui.qualityNames[qn] ?: liveQualityLabel(qn)) }, onClick = { if (qn != stream?.quality) quality = qn; qualityMenu = false })
                }
            }
        }
        Box {
            TextButton(onClick = { streamMenu = true }, enabled = available.isNotEmpty()) { Text("直播流") }
            DropdownMenu(streamMenu, { streamMenu = false }) {
                available.distinctBy(LiveStream::key).forEach { item ->
                    DropdownMenuItem(text = { Text("${item.protocol} / ${item.format} / ${item.codec}") }, onClick = {
                        cdn = available.indexOf(item); streamMenu = false
                        settings.set("liveStream", JsonArray(listOf(item.protocol, item.format, item.codec).map(::JsonPrimitive)))
                    })
                }
            }
        }
        Box {
            TextButton(onClick = { cdnMenu = true }, enabled = stream != null) { Text("线路") }
            DropdownMenu(cdnMenu, { cdnMenu = false }) {
                available.withIndex().filter { it.value.key == stream?.key }.forEach { (index, item) ->
                    DropdownMenuItem(text = { Text(android.net.Uri.parse(item.uri).host.orEmpty()) }, onClick = { cdn = index; cdnMenu = false })
                }
            }
        }
        FilterChip(showDanmaku, { showDanmaku = !showDanmaku; settings.set("enableShowLiveDanmaku", JsonPrimitive(showDanmaku)) }, label = { Text("弹幕") })
        TextButton(onClick = { danmakuSettings = true }) { Text("弹幕设置") }
        FilterChip(background, { background = !background; settings.set("continuePlayInBackground", JsonPrimitive(background)) }, label = { Text("后台") })
        FilterChip(onlyAudio, { onlyAudio = !onlyAudio }, label = { Text("仅播放音频") })
        if (fullPlayer) TextButton(onClick = { composeMessage = true }) { Text("发弹幕") }
    }

    Scaffold(modifier = modifier, snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        if (!fullPlayer) TopAppBar(title = { Text("直播") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            val player = controller
            if (player != null && activeOwner == ownershipToken && ownsPlayer()) PlayerSurface(player,
                modifier = if (fullPlayer) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                live = true, danmaku = ui.danmaku, showDanmaku = showDanmaku, onPosition = model::onPosition,
                fullscreen = fullPlayer && !pip, onFullscreen = ::changeFullscreen, error = error ?: ui.error, onRetry = { reload++ }, ownershipToken = ownershipToken,
                onPip = { if (enterPlayerPip(context)) background = true else scope.launch { snackbar.showSnackbar("此设备无法进入画中画") } },
                preferences = resolvedPreferences.copy(danmakuWeight = 0), extraControls = { if (fullPlayer) streamControls() })
            else Box((if (fullPlayer) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f)).background(Color.Black), contentAlignment = Alignment.Center) {
                val failure = error ?: ui.error
                if (failure == null) CircularProgressIndicator(color = Color.White)
                else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(failure, color = Color.White)
                    TextButton(onClick = { reload++ }) { Text("重试", color = Color.White) }
                }
            }
            if (!fullPlayer) {
                if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                (error ?: ui.error)?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)); TextButton(onClick = { reload++ }) { Text("重新获取直播地址") } }
                Text(ui.title.ifBlank { "直播间 $realRoomId" }, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 12.dp))
                val uid = ui.info?.obj("room_info")?.number("uid") ?: 0
                TextButton(onClick = { onUploader(uid) }, enabled = uid > 0) { Text(ui.info?.obj("anchor_info")?.obj("base_info")?.text("uname") ?: "主播") }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) { streamControls() }
                Text(ui.status + if (ui.watched.isBlank()) "" else " · " + ui.watched, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                if (chatScroll.firstVisibleItemIndex > 0) TextButton(onClick = { scope.launch { chatScroll.animateScrollToItem(0) } }) { Text("回到底部") }
                LazyColumn(Modifier.fillMaxWidth().weight(1f), state = chatScroll, reverseLayout = true, contentPadding = PaddingValues(12.dp)) {
                    items(ui.chats.asReversed()) { chat -> Text("${chat.name}：${chat.text}", modifier = Modifier.padding(vertical = 4.dp)) }
                }
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(ui.message, model::setMessage, placeholder = { Text("发送直播弹幕") }, singleLine = true, modifier = Modifier.weight(1f))
                    TextButton(enabled = ui.message.isNotBlank() && !ui.sending, onClick = model::sendDanmaku) { Text("发送") }
                }
            }
        }
    }
    if (danmakuSettings) DanmakuSettingsDialog(resolvedPreferences, { danmakuSettings = false }, settings::saveDanmaku, live = true)
    if (composeMessage) AlertDialog(onDismissRequest = { composeMessage = false }, title = { Text("发送直播弹幕") },
        text = { OutlinedTextField(ui.message, model::setMessage, singleLine = true) },
        confirmButton = { TextButton(onClick = model::sendDanmaku, enabled = ui.message.isNotBlank() && !ui.sending) { Text("发送") } },
        dismissButton = { TextButton(onClick = { composeMessage = false }) { Text("关闭") } })
    if (showErrorDialog) ui.error?.let { message -> AlertDialog(onDismissRequest = { showErrorDialog = false }, title = { Text(message) },
        confirmButton = { TextButton(onClick = onBack) { Text("退出") } }, dismissButton = { TextButton(onClick = { showErrorDialog = false }) { Text("关闭") } }) }
}
