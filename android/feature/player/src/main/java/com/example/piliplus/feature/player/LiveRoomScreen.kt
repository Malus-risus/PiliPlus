package com.example.piliplus.feature.player

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
fun LiveRoomScreen(repository: BiliRepository, roomId: Long, onBack: () -> Unit = {}, onUploader: (Long) -> Unit = {}, preferences: PlayerPreferences = PlayerPreferences(), modifier: Modifier = Modifier, onNotice: (String) -> Unit = {}) {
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
                var chatMenu by remember(roomId) { mutableStateOf<Pair<LiveChat, List<LiveChat>>?>(null) }
                // Keep the selected row anchored while new messages arrive.
                val visibleChats = chatMenu?.second ?: ui.chats
                val showMedal = saved.bool("showMedal", true)
                fun dismissChatMenu() {
                    val frozen = chatMenu?.second ?: return
                    val index = chatScroll.firstVisibleItemIndex
                    val offset = chatScroll.firstVisibleItemScrollOffset
                    if (frozen !== ui.chats && (index != 0 || offset != 0)) {
                        val anchor = frozen.getOrNull(frozen.lastIndex - index)
                        val newIndex = ui.chats.indexOfLast { it === anchor }
                        if (newIndex >= 0) chatScroll.requestScrollToItem(ui.chats.lastIndex - newIndex, offset)
                    }
                    chatMenu = null
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f), state = chatScroll, reverseLayout = true,
                    contentPadding = PaddingValues(12.dp), userScrollEnabled = chatMenu == null) {
                    items(visibleChats.asReversed()) { chat ->
                        LiveChatRow(chat, chatMenu?.first === chat, showMedal,
                            onOpenMenu = { chatMenu = chat to visibleChats },
                            onDismissMenu = ::dismissChatMenu, onUploader = onUploader, onNotice = onNotice)
                    }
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

@Composable
private fun LiveChatRow(
    chat: LiveChat,
    menuOpen: Boolean,
    showMedal: Boolean,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onUploader: (Long) -> Unit,
    onNotice: (String) -> Unit,
) {
    val context = LocalContext.current
    val senderId = chat.menuUserId
    val replyId = chat.replyMid
    val sender = "${chat.name}: "
    val senderStyle = SpanStyle(color = LocalContentColor.current.copy(alpha = 0.6f))
    val replyStyle = SpanStyle(color = MaterialTheme.colorScheme.primary)
    val openMenu by rememberUpdatedState(onOpenMenu)
    val openUploader by rememberUpdatedState(onUploader)
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var releaseX by remember { mutableFloatStateOf(0f) }
    var menuX by remember { mutableFloatStateOf(0f) }
    val label = remember(chat, senderStyle, replyStyle) {
        buildAnnotatedString {
            if (senderId != 0L) {
                withLink(LinkAnnotation.Clickable("sender", TextLinkStyles(senderStyle)) {
                    menuX = releaseX
                    openMenu()
                }) { append(sender) }
            } else {
                withStyle(senderStyle) { append(sender) }
            }
            if (replyId != null) {
                withLink(LinkAnnotation.Clickable("reply", TextLinkStyles(replyStyle)) { openUploader(replyId) }) {
                    append("@${chat.replyName} ")
                }
            }
            append(chat.text)
        }
    }
    fun copy(value: String) {
        onDismissMenu()
        context.copyPlayerText(value)
        onNotice("已复制")
    }
    Box {
        Text(label, fontSize = 14.sp, modifier = Modifier.padding(vertical = 4.dp).then(
            if (senderId == 0L && replyId == null) Modifier else Modifier.pointerInput(label) {
                // Keep native link activation and reject touches in its expanded touch target.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val pressedLayout = layout
                    val link = pressedLayout?.linkAt(down.position)
                    if (awaitPointerEvent(PointerEventPass.Final).changes.none { it.id == down.id && it.isConsumed }) {
                        return@awaitEachGesture
                    }
                    var valid = link != null
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        valid = valid && event.changes.size == 1 &&
                            (change.position - down.position).getDistance() <= viewConfiguration.touchSlop
                        if (change.changedToUp()) {
                            if (valid && layout === pressedLayout && pressedLayout?.linkAt(change.position) == link) {
                                releaseX = change.position.x
                            } else {
                                change.consume()
                            }
                            awaitPointerEvent(PointerEventPass.Final)
                            releaseX = 0f
                            break
                        }
                        if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed } || !change.pressed) break
                    }
                }
            }
        ), onTextLayout = { layout = it })
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = onDismissMenu,
            offset = DpOffset(with(LocalDensity.current) { menuX.toDp() }, (-4).dp),
        ) {
            Box(Modifier.height(38.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                Text(chat.name, fontSize = 13.sp)
            }
            HorizontalDivider(thickness = 1.dp)
            DropdownMenuItem(text = { Text("复制弹幕文本", fontSize = 13.sp) }, onClick = { copy(chat.text) }, modifier = Modifier.height(38.dp))
            DropdownMenuItem(text = { Text("复制弹幕信息", fontSize = 13.sp) }, onClick = { copy(chat.copyJson(showMedal)) }, modifier = Modifier.height(38.dp))
            DropdownMenuItem(text = { Text("去TA的个人空间", fontSize = 13.sp) }, onClick = {
                onDismissMenu()
                onUploader(senderId)
            }, modifier = Modifier.height(38.dp))
        }
    }
}

private fun TextLayoutResult.linkAt(position: Offset): LinkAnnotation? {
    if (position.x < 0f || position.x >= size.width || position.y < 0f || position.y >= size.height) return null
    val line = getLineForVerticalPosition(position.y)
    val lineStart = getLineStart(line)
    val lineEnd = getLineEnd(line)
    return layoutInput.text.getLinkAnnotations(lineStart, lineEnd).firstOrNull { link ->
        (maxOf(link.start, lineStart) until minOf(link.end, lineEnd)).any { position in getBoundingBox(it) }
    }?.item
}
