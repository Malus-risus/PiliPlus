package com.example.piliplus.feature.player

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

@OptIn(ExperimentalMaterial3Api::class)
@UnstableApi
@Composable
fun LiveRoomScreen(repository: BiliRepository, roomId: Long, onBack: () -> Unit = {}, onUploader: (Long) -> Unit = {}, preferences: PlayerPreferences = PlayerPreferences(), modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val ownershipToken = remember { java.util.UUID.randomUUID().toString() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    val model: LivePlaybackViewModel = viewModel(key = "live-$roomId", factory = LivePlaybackViewModel.factory(repository))
    val ui by model.state.collectAsStateWithLifecycle()
    val info = ui.info
    val realRoomId = ui.roomId.takeIf { it > 0 } ?: roomId
    var quality by remember(roomId) { mutableIntStateOf(10000) }
    val available = ui.streams
    var cdn by remember { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val loading = ui.loading
    var background by remember { mutableStateOf(preferences.backgroundPlay) }
    var showDanmaku by remember { mutableStateOf(preferences.showDanmaku) }
    var menu by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var position by remember { mutableLongStateOf(0) }
    var chats by remember(roomId) { mutableStateOf<List<LiveChat>>(emptyList()) }
    var danmaku by remember(roomId) { mutableStateOf<List<Danmaku>>(emptyList()) }
    var status by remember(roomId) { mutableStateOf("连接弹幕中") }
    val client = remember(repository, realRoomId, reload) { LiveDanmakuClient(repository, realRoomId, scope) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val pip = context.activity()?.isInPictureInPictureMode == true
    var expanded by remember { mutableStateOf(false) }
    val fullPlayer = landscape || pip || expanded
    DisposableEffect(client) { onDispose { client.close() } }
    LaunchedEffect(client, info != null) { if (info != null) try { client.connect() } catch (exception: Exception) { if (exception is CancellationException) throw exception; status = "弹幕连接失败：${exception.message.orEmpty()}" } }
    LaunchedEffect(client) { client.status.collect { status = it } }
    LaunchedEffect(client) { client.messages.collect { chat -> chats = (chats + chat).takeLast(200); danmaku = (danmaku + Danmaku(System.nanoTime(), position, 1, chat.color, chat.text)).takeLast(300) } }
    LaunchedEffect(reload) { if (controller == null) try { controller = mediaController(context) } catch (exception: Exception) { if (exception is CancellationException) throw exception; error = exception.message } }
    DisposableEffect(Unit) { onDispose { if (!background && context.activity()?.isInPictureInPictureMode != true && PlaybackTransport.ownerToken == ownershipToken) controller?.pause(); controller?.release() } }
    DisposableEffect(controller, lifecycle, background, available) {
        val player = controller
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP && !background && context.activity()?.isInPictureInPictureMode != true && PlaybackTransport.ownerToken == ownershipToken) player?.pause() }
        val listener = object : Player.Listener { override fun onPlayerError(exception: PlaybackException) { if (PlaybackTransport.ownerToken == ownershipToken) { error = "直播播放失败 ${exception.errorCodeName}"; if (cdn + 1 < available.size) cdn++ } } }
        lifecycle.addObserver(observer); player?.addListener(listener)
        onDispose { lifecycle.removeObserver(observer); player?.removeListener(listener) }
    }
    LaunchedEffect(roomId, quality, reload) {
        error = null
        model.load(roomId, quality, force = reload > 0)
    }
    LaunchedEffect(available) { cdn = 0 }
    LaunchedEffect(preferences.backgroundPlay) { background = preferences.backgroundPlay }
    LaunchedEffect(preferences.showDanmaku) { showDanmaku = preferences.showDanmaku }
    LaunchedEffect(controller, available, cdn, info) {
        val player = controller ?: return@LaunchedEffect
        val stream = available.getOrNull(cdn) ?: return@LaunchedEffect
        error = null
        try {
            PlaybackTransport.ownerToken = ownershipToken
            PlaybackTransport.headers = repository.api.mediaHeaders(stream.uri, "https://live.bilibili.com/$realRoomId"); PlaybackTransport.offlineOnly = false
            PlaybackTransport.repository = null; PlaybackTransport.progressStore = null; PlaybackTransport.stopAtMs = 0
            val item = MediaItem.Builder().setMediaId("live-$realRoomId").setUri(stream.uri)
                .setMimeType(if (stream.format == "flv") "video/x-flv" else MimeTypes.APPLICATION_M3U8)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(info?.obj("room_info")?.text("title") ?: "直播间 $realRoomId").build()).build()
            player.setMediaItem(item); player.prepare(); player.play()
        } catch (exception: Exception) { if (exception is CancellationException) throw exception; error = exception.message }
    }
    BackHandler(expanded && !pip) { expanded = false; context.activity()?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    Scaffold(modifier = modifier, snackbarHost = { SnackbarHost(snackbar) }, topBar = { if (!fullPlayer) TopAppBar(title = { Text("直播") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            controller?.let { player -> PlayerSurface(player, modifier = if (fullPlayer) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(16f / 9f), live = true, danmaku = danmaku, showDanmaku = showDanmaku,
                onPosition = { position = it }, fullscreen = expanded, onFullscreen = { expanded = it }, error = error ?: ui.error, onRetry = { reload++ }, ownershipToken = ownershipToken,
                onPip = { if (enterPlayerPip(context)) background = true else scope.launch { snackbar.showSnackbar("此设备无法进入画中画") } }, preferences = preferences) }
            if (!fullPlayer) {
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                (error ?: ui.error)?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)); TextButton(onClick = { reload++ }) { Text("重新获取直播地址") } }
                Text(info?.obj("room_info")?.text("title") ?: "直播间 $realRoomId", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 12.dp))
                TextButton(onClick = { info?.obj("room_info")?.number("uid")?.let(onUploader) }) { Text(info?.obj("anchor_info")?.obj("base_info")?.text("uname") ?: "主播") }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Box { TextButton(onClick = { menu = true }) { Text("清晰度 $quality") }; DropdownMenu(menu, { menu = false }) { available.flatMap(LiveStream::qualities).distinct().sortedDescending().forEach { qn -> DropdownMenuItem(text = { Text(when(qn) { 80 -> "流畅"; 150 -> "高清"; 400 -> "蓝光"; 10000 -> "原画"; 20000 -> "4K"; else -> qn.toString() }) }, onClick = { quality = qn; menu = false }) } } }
                    FilterChip(showDanmaku, { showDanmaku = !showDanmaku }, label = { Text("弹幕") }); Spacer(Modifier.width(8.dp))
                    FilterChip(background, { background = !background }, label = { Text("后台") })
                }
                Text(status, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                LazyColumn(Modifier.fillMaxWidth().weight(1f), reverseLayout = true, contentPadding = PaddingValues(12.dp)) { items(chats.asReversed()) { chat -> Text("${chat.name}：${chat.text}", modifier = Modifier.padding(vertical = 4.dp)) } }
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    OutlinedTextField(message, { message = it }, placeholder = { Text("发送直播弹幕") }, singleLine = true, modifier = Modifier.weight(1f))
                    TextButton(enabled = message.isNotBlank(), onClick = { scope.launch { try {
                        repository.api.post("https://api.live.bilibili.com/msg/send",
                            mapOf("roomid" to realRoomId, "msg" to message, "color" to 16777215, "mode" to 1, "fontsize" to 25, "rnd" to System.currentTimeMillis() / 1000,
                                "bubble" to 0, "room_type" to 0, "jumpfrom" to 0, "reply_mid" to 0, "reply_attr" to 0,
                                "replay_dmid" to "", "reply_type" to 0, "reply_uname" to "", "statistics" to "{\"appId\":100,\"platform\":5}"),
                            query = repository.api.signWbi(mapOf("web_location" to 444.8)))
                        message = ""
                    } catch (exception: Exception) { if (exception is CancellationException) throw exception; snackbar.showSnackbar(exception.message ?: "发送失败") } } }) { Text("发送") }
                }
            }
        }
    }
}
