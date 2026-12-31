package com.example.piliplus.feature.player

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ForwardToInbox
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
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
import coil3.compose.AsyncImage
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.BindModalSheetFeedback
import com.example.piliplus.core.designsystem.PiliDarkColors
import com.example.piliplus.core.designsystem.ReportDialog
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
fun LiveRoomScreen(
    repository: BiliRepository, roomId: Long, settingsRepository: SettingsRepository,
    onBack: () -> Unit = {}, onUploader: (Long) -> Unit = {},
    preferences: PlayerPreferences = PlayerPreferences(), modifier: Modifier = Modifier, onNotice: (String) -> Unit = {},
    mainAccountId: String? = null, mainMid: Long = 0, heartbeatAccountId: String? = null,
    apiForAccount: (String?) -> BiliApiClient = { repository.api },
    onRemoteLoading: (Boolean) -> Unit = {},
    onSaveImage: (String, suspend () -> ImageBitmap) -> Unit,
    navigate: (String, Map<String, String>) -> Unit,
    shareToMessage: @Composable (JsonObject, () -> Unit) -> Unit,
    medalPicker: @Composable (BiliRepository, (Long?) -> Unit, () -> Unit, () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val settings: PlayerSettingsViewModel = viewModel(key = "player-settings", factory = PlayerSettingsViewModel.factory(settingsRepository))
    val saved by settings.state.collectAsStateWithLifecycle()
    val ready by settings.ready.collectAsStateWithLifecycle()
    val settingsError by settings.error.collectAsStateWithLifecycle()
    val savedPreferences = preferences.withSettings(saved, live = true)
    val panel by settings.panel.collectAsStateWithLifecycle()
    val resolvedPreferences = remember(savedPreferences, panel) { panel?.preview(savedPreferences) ?: savedPreferences }
    val wifi = remember(context) { context.playerOnWifi() }
    val defaultQuality = saved.int(if (wifi) "liveQuality" else "liveQualityCellular", if (wifi) 10000 else 400)
    val preferredStream = (saved.value("liveStream") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    val model: LivePlaybackViewModel = viewModel(key = "live-$roomId", factory = LivePlaybackViewModel.factory(repository))
    val ui by model.state.collectAsStateWithLifecycle()
    var exporting by remember(roomId) { mutableStateOf<LiveSuperChat?>(null) }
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
    val visibility by settings.danmakuVisibility.collectAsStateWithLifecycle()
    val showDanmaku = visibility ?: resolvedPreferences.showDanmaku
    var onlyAudio by rememberSaveable(roomId) { mutableStateOf(false) }
    var qualityMenu by remember { mutableStateOf(false) }
    var streamMenu by remember { mutableStateOf(false) }
    var cdnMenu by remember { mutableStateOf(false) }
    var showErrorDialog by remember { mutableStateOf(true) }
    val available = ui.streams
    val stream = available.getOrNull(cdn)
    val realRoomId = ui.roomId.takeIf { it > 0 } ?: roomId
    var ranking by remember(realRoomId, ui.anchorId, mainAccountId) { mutableStateOf(false) }
    var share by remember(realRoomId, mainAccountId) { mutableStateOf<JsonObject?>(null) }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val pip = context.activity()?.isInPictureInPictureMode == true
    var expanded by remember { mutableStateOf(false) }
    var landscapeExited by remember { mutableStateOf(false) }
    val fullPlayer = pip || expanded || landscape && !landscapeExited
    LaunchedEffect(landscape) { if (!landscape) landscapeExited = false }
    var foreground by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    val pager = rememberPagerState { 2 }
    val chatScroll = rememberLazyListState()
    val superChatScroll = rememberLazyListState()
    LaunchedEffect(saved, ready, fullPlayer, pip, foreground) {
        if (ready) model.configure(saved, fullPlayer && !pip, foreground)
    }
    LaunchedEffect(chatScroll) {
        snapshotFlow { chatScroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect(model::onChatViewport)
    }

    fun ownsPlayer(): Boolean = android.os.Looper.myLooper() == android.os.Looper.getMainLooper() &&
        PlaybackTransport.ownerToken == ownershipToken && configuredMediaId != null &&
        controller?.currentMediaItem?.mediaId == configuredMediaId

    DisposableEffect(ownershipToken) {
        PlaybackTransport.ownerToken = ownershipToken
        onDispose {
            model.onRoomCovered()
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
            if (event == Lifecycle.Event.ON_RESUME) {
                foreground = true
                model.onResume()
            }
            if (event == Lifecycle.Event.ON_STOP) foreground = false
            runOnMain {
                val owner = ownsPlayer()
                if (event == Lifecycle.Event.ON_STOP && backgroundPlayback.stop(player?.isPlaying == true, background, context.activity()?.isInPictureInPictureMode == true, owner)) player?.pause()
                if (event == Lifecycle.Event.ON_START && backgroundPlayback.start(owner)) player?.play()
            }
        }
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (ownsPlayer()) model.onStreamPlaybackChanged(playWhenReady)
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && ownsPlayer()) model.onStreamPlaybackChanged(false)
            }
            override fun onPlayerError(exception: PlaybackException) {
                runOnMain {
                    if (!ownsPlayer()) return@runOnMain
                    model.onStreamPlaybackChanged(false)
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
    LaunchedEffect(mainAccountId, mainMid, heartbeatAccountId) {
        model.bindMain(mainAccountId, apiForAccount, mainMid, heartbeatAccountId)
    }
    LaunchedEffect(roomId, quality, reload, preferredStream, onlyAudio, ready) {
        if (!ready) return@LaunchedEffect
        error = null; showErrorDialog = true
        model.load(roomId, quality, force = reload != appliedReload, preferredStream = preferredStream, onlyAudio = onlyAudio)
        appliedReload = reload
    }
    LaunchedEffect(defaultQuality) { quality = defaultQuality }
    LaunchedEffect(available) { cdn = 0 }
    LaunchedEffect(resolvedPreferences.backgroundPlay) { background = resolvedPreferences.backgroundPlay }
    LaunchedEffect(controller, stream, ui.loading) {
        val player = controller ?: return@LaunchedEffect
        val selected = stream ?: return@LaunchedEffect
        if (ui.loading || ui.error != null || PlaybackTransport.ownerToken != ownershipToken) return@LaunchedEffect
        withContext(Dispatchers.Main.immediate) {
            error = null
            try {
                PlaybackTransport.headers = repository.api.mediaHeaders(selected.uri, "https://live.bilibili.com/$realRoomId")
                PlaybackTransport.offlineOnly = false; PlaybackTransport.history = null; PlaybackTransport.stopAtMs = 0
                val item = MediaItem.Builder().setMediaId("live-$realRoomId").setUri(selected.uri)
                    .setMimeType(if (selected.format == "flv") "video/x-flv" else MimeTypes.APPLICATION_M3U8)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(ui.title.ifBlank { "直播间 $realRoomId" }).build()).build()
                check(player.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM)) { "播放器不支持设置直播流" }
                player.setPlaybackSpeed(1f); player.repeatMode = Player.REPEAT_MODE_OFF
                player.setMediaItem(item); configuredMediaId = item.mediaId
                player.prepare(); player.play()
                model.onStreamPlaybackChanged(player.playWhenReady)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "直播播放失败" }
        }
    }
    LaunchedEffect(ui.notice) { ui.notice?.let { onNotice(it); model.clearNotice() } }
    val remoteLoading by rememberUpdatedState(onRemoteLoading)
    if (ui.reporting) DisposableEffect(Unit) {
        remoteLoading(true)
        onDispose { remoteLoading(false) }
    }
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
        FilterChip(background, { background = !background; settings.set("continuePlayInBackground", JsonPrimitive(background)) }, label = { Text("后台") })
        FilterChip(onlyAudio, { onlyAudio = !onlyAudio }, label = { Text("仅播放音频") })
        if (fullPlayer) TextButton(onClick = { model.openEditor() }) { Text("发弹幕") }
    }

    PiliDarkColors(saved.dynamicColor, saved.customColor, saved.int("schemeVariant", 10).takeIf { it in 0..20 } ?: 10, saved.pureBlack) {
        CompositionLocalProvider(LocalLiveEmotePreferences provides saved) {
            BoxWithConstraints(modifier.fillMaxSize().background(Color.Black)) {
                val portrait = maxHeight >= maxWidth
                val portraitStream = portrait && ui.vertical && !fullPlayer
                val density = LocalDensity.current
                val bars = WindowInsets.safeDrawing
                val top = with(density) { bars.getTop(density).toDp() }
                val bottom = with(density) { bars.getBottom(density).toDp() }
                val left = with(density) { bars.getLeft(density, androidx.compose.ui.unit.LayoutDirection.Ltr).toDp() }
                val right = with(density) { bars.getRight(density, androidx.compose.ui.unit.LayoutDirection.Ltr).toDp() }
                val header = if (fullPlayer) { if (portrait && !pip) top else 0.dp } else top + 56.dp
                val inputHeight = if (fullPlayer) 0.dp else 70.dp + bottom
                val panelWidth = if (fullPlayer) 0.dp else if (portrait) maxWidth else
                    (liveSidePanelWidth(maxWidth.value, maxHeight.value).dp - right).coerceAtLeast(0.dp)
                val playerWidth = if (portrait || fullPlayer) maxWidth else (maxWidth - panelWidth - left - right).coerceAtLeast(0.dp)
                val playerHeight = when {
                    fullPlayer -> maxHeight - header
                    !portrait -> maxHeight - header - bottom
                    portraitStream -> maxHeight - header - inputHeight
                    else -> maxWidth * (9f / 16f)
                }.coerceAtLeast(0.dp)
                if (!fullPlayer) {
                    val image = ui.info?.obj("room_info")?.text("app_background").orEmpty()
                    if (image.isEmpty()) Image(painterResource(R.drawable.live_default_bg), null,
                        Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                    else AsyncImage(liveEmoteImageUrl(image, 60, saved.int("defaultPicQa", 10)), null,
                        Modifier.matchParentSize(), contentScale = ContentScale.Crop, alpha = 0.6f)
                    LiveRoomHeader(ui, realRoomId, onUploader, onBack, onNotice,
                        onRank = { if (ui.anchorId > 0) ranking = true }, onShare = { share = it })
                }
                Box(Modifier.align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset(x = if (!portrait && !fullPlayer) left else 0.dp, y = header)
                    .size(playerWidth, playerHeight).background(Color.Black), contentAlignment = Alignment.Center) {
                    val player = controller
                    if (player != null && activeOwner == ownershipToken && ownsPlayer()) PlayerSurface(player,
                        modifier = Modifier.fillMaxSize(), live = true, danmaku = ui.danmaku,
                        showDanmaku = showDanmaku && !portraitStream, onPosition = model::onPosition,
                        fullscreen = fullPlayer && !pip, onFullscreen = ::changeFullscreen, error = error ?: ui.error,
                        onRetry = { reload++ }, ownershipToken = ownershipToken,
                        onPip = { if (enterPlayerPip(context)) background = true else scope.launch { snackbar.showSnackbar("此设备无法进入画中画") } },
                        preferences = resolvedPreferences.copy(danmakuWeight = 0),
                        danmakuControls = {
                            PlayerDanmakuControls(showDanmaku, { settings.setDanmakuVisibility(!showDanmaku, live = true) },
                                settings::openDanmaku, live = true)
                        },
                        extraControls = { streamControls() })
                    else {
                        val failure = error ?: ui.error
                        if (failure == null) CircularProgressIndicator(color = Color.White)
                        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(failure, color = Color.White)
                            TextButton(onClick = { reload++ }) { Text("重试", color = Color.White) }
                        }
                    }
                    if (fullPlayer && !pip) ui.fullscreenChat?.let { item ->
                        val scale = saved.double("fullScreenSCScale", 1.0).coerceIn(0.1, 1.0).toFloat()
                        val opacity = saved.double("fullScreenSCOpacity", 1.0).coerceIn(0.1, 1.0).toFloat()
                        Box(Modifier.align(AbsoluteAlignment.BottomLeft).absoluteOffset(left + 25.dp, (-25).dp)
                            .width(saved.double("fullScreenSCWidth", 255.0).coerceAtLeast(25.0).dp)
                            .graphicsLayer {
                                transformOrigin = TransformOrigin(0f, 1f)
                                scaleX = scale
                                scaleY = scale
                                alpha = opacity
                            }) {
                            LiveSuperChatCard(item, false, { model.dismissFullscreenChat(item) },
                                { model.openReport(item) }, onUploader, onNotice, { exporting = it }, navigate)
                            IconButton({ model.dismissFullscreenChat(item) },
                                Modifier.align(AbsoluteAlignment.TopRight).absoluteOffset(6.dp, (-6).dp)
                                    .size(24.dp).background(Color(0xeeffffff), CircleShape)) {
                                Icon(Icons.Default.Clear, "关闭", Modifier.size(14.dp), tint = Color(0x8a000000))
                            }
                        }
                    }
                }
                if (!fullPlayer) {
                    val panelX = if (portrait) 0.dp else maxWidth - right - panelWidth
                    val chatHeight = when {
                        portraitStream -> maxHeight * 0.32f
                        portrait -> maxHeight - header - playerHeight - inputHeight - 24.dp
                        else -> maxHeight - header - inputHeight - 12.dp
                    }.coerceAtLeast(0.dp)
                    val chatY = maxHeight - inputHeight - chatHeight - if (portraitStream) 55.dp else 12.dp
                    LivePager(pager, saved, Modifier.align(AbsoluteAlignment.TopLeft)
                        .absoluteOffset(panelX, chatY).size(panelWidth, chatHeight)) { page ->
                        if (page == 1) {
                            val persistent = saved.int("superChatType") == 1
                            val keys = remember(ui.superChats) { liveSuperChatKeys(ui.superChats) }
                            LazyColumn(Modifier.fillMaxSize(), state = superChatScroll,
                                contentPadding = PaddingValues(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(ui.superChats.size, key = { keys[it] }) { index ->
                                    val item = ui.superChats[index]
                                    LiveSuperChatCard(item, persistent, { model.expireSuperChat(item) },
                                        { model.openReport(item) }, onUploader, onNotice, { exporting = it }, navigate)
                                }
                            }
                        } else {
                            var chatMenu by remember(roomId, mainAccountId, heartbeatAccountId) {
                                mutableStateOf<Pair<LiveChat, List<LiveRoomMessage>>?>(null)
                            }
                            val visibleChats = chatMenu?.second ?: ui.chats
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
                            Box(Modifier.fillMaxSize()) {
                                LazyColumn(Modifier.fillMaxSize(), state = chatScroll, reverseLayout = true,
                                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
                                    contentPadding = PaddingValues(horizontal = 12.dp), userScrollEnabled = chatMenu == null) {
                                    items(visibleChats.asReversed()) { chat ->
                                        when (chat) {
                                            is LiveChat -> LiveChatRow(chat, chatMenu?.first === chat, saved.bool("showMedal", true),
                                                anchor = chat.uid == ui.anchorId && ui.anchorId > 0, portraitStream = portraitStream,
                                                onOpenMenu = { chatMenu = chat to visibleChats },
                                                onDismissMenu = ::dismissChatMenu, onUploader = onUploader, onNotice = onNotice,
                                                signedIn = ui.signedIn, onReply = { model.replyTo(chat) },
                                                onShield = { model.shieldSender(chat) }, onReport = { model.openReport(chat) })
                                            is LiveSuperChat -> LiveSuperChatCard(chat, true, {}, { model.openReport(chat) },
                                                onUploader, onNotice, { exporting = it }, navigate)
                                        }
                                    }
                                }
                                val count = ui.superChats.size
                                val opacity by androidx.compose.animation.core.animateFloatAsState(
                                    if (count > 0) 1f else 0f, tween(120, easing = LinearEasing), label = "SC")
                                if (count > 0 || opacity > 0f) {
                                    Row(Modifier.align(AbsoluteAlignment.TopRight).padding(12.dp)
                                        .graphicsLayer { alpha = opacity }.clip(RoundedCornerShape(8.dp))
                                        .background(Color(0x2fffffff)).border(0.7.dp, Color(0x3dffffff), RoundedCornerShape(8.dp))
                                        .clickable(enabled = count != 0) { scope.launch {
                                            pager.animateScrollToPage(1, animationSpec = tween(200,
                                                easing = androidx.compose.animation.core.CubicBezierEasing(0.42f, 0f, 0.58f, 1f)))
                                        } }.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text("SC($count)", color = Color.White, lineHeight = 1.em)
                                        Icon(Icons.Default.KeyboardArrowRight, null, Modifier.size(18.dp), tint = Color.White)
                                    }
                                }
                                if (chatScroll.firstVisibleItemIndex > 0 || chatScroll.firstVisibleItemScrollOffset > 0) {
                                    ElevatedButton({ scope.launch { chatScroll.scrollToItem(0) } },
                                        Modifier.align(AbsoluteAlignment.BottomRight).padding(end = 12.dp)) {
                                        Icon(Icons.Default.ArrowDownward, null, Modifier.size(20.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("回到底部")
                                    }
                                }
                            }
                        }
                    }
                    LiveInputBar(ui, model, showDanmaku,
                        { settings.setDanmakuVisibility(!showDanmaku, live = true, fromLiveInput = true) }, pager.currentPage == 0,
                        Modifier.align(AbsoluteAlignment.BottomLeft).absoluteOffset(x = panelX).size(panelWidth, inputHeight))
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
                exporting?.let { item ->
                    key(item) { SuperChatExport(item, onSaveImage, onNotice) { exporting = null } }
                }
            }
        }
        DanmakuSettingsDialog(
            panel?.visible == true, resolvedPreferences, saved.feedBackEnable,
            onPreview = { settings.previewDanmaku(savedPreferences, it) },
            onDismiss = settings::closeDanmaku,
        )
        if (ui.editorOpen && !pip) LiveMessageEditor(ui, model, saved)
        if (ranking && !pip) {
            CompositionLocalProvider(LocalLiveEmotePreferences provides saved) {
                LiveRankSheet(repository, ui.anchorId, realRoomId, onUploader) { ranking = false }
            }
        }
        if (!pip) share?.let { content -> shareToMessage(content) { share = null } }
        if (ui.pickingMedal && !pip) model.mainRepository?.let { bound ->
            key(bound) { medalPicker(bound, model::refreshMedal, model::closeMedals, model::manageMedals) }
        }
        ui.report?.let { chat -> key(chat) {
            ReportDialog(mapOf("" to liveReportReasons), model::closeReport, onSubmit = { code, _, _ -> model.report(code) })
        } }
        if (showErrorDialog) ui.error?.let { message -> AlertDialog(onDismissRequest = { showErrorDialog = false }, title = { Text(message) },
            confirmButton = { TextButton(onClick = onBack) { Text("退出") } }, dismissButton = { TextButton(onClick = { showErrorDialog = false }) { Text("关闭") } }) }
    }
}

internal fun liveSidePanelWidth(width: Float, height: Float): Float {
    if (width <= 0f) return 0f
    val fraction = (height / width * 1.08f).coerceIn(0.56f, 0.7f)
    return minOf(400f, width * (1f - fraction))
}

internal fun liveSuperChatKeys(items: List<LiveSuperChat>): List<String> {
    // The stream may deliver the same ID as a late history response.
    val seen = mutableMapOf<Long, Int>()
    return items.map { item ->
        val count = seen.getOrDefault(item.id, 0)
        seen[item.id] = count + 1
        "${item.id}:$count"
    }
}

internal fun liveElapsed(seconds: Long): String {
    val minutes = seconds.coerceAtLeast(0L) / 60
    if (minutes == 0L) return "刚刚开播"
    val days = minutes / 1440
    return buildString {
        append("开播")
        if (days >= 365) append("${days / 365}年")
        if (days % 365 >= 30) append("${days % 365 / 30}月")
        if (days % 365 % 30 > 0) append("${days % 365 % 30}天")
        if (minutes / 60 % 24 > 0) append("${minutes / 60 % 24}小时")
        if (minutes % 60 > 0) append("${minutes % 60}分钟")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiveRankSheet(
    repository: BiliRepository, anchorId: Long, roomId: Long, onUploader: (Long) -> Unit, dismiss: () -> Unit,
) {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val insets = WindowInsets.safeDrawing
    val width = with(density) {
        (size.width - insets.getLeft(this, androidx.compose.ui.unit.LayoutDirection.Ltr) -
            insets.getRight(this, androidx.compose.ui.unit.LayoutDirection.Ltr)).coerceAtLeast(0).toDp()
    }
    val height = with(density) { (size.height - insets.getTop(this)).coerceAtLeast(0).toDp() }
    val shortSide = minOf(width, height)
    ModalBottomSheet(
        onDismissRequest = dismiss, dragHandle = null, sheetMaxWidth = minOf(shortSide, 640.dp),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        BindModalSheetFeedback()
        val panelHeight = if (shortSide < 640.dp && width > height) height else height * 0.7f
        Box(Modifier.fillMaxWidth().height(panelHeight).windowInsetsPadding(insets.only(WindowInsetsSides.Bottom))) {
            LiveContributionRankPanel(repository, anchorId, roomId, onUploader)
        }
    }
}

internal fun liveShareContent(info: JsonObject, roomId: Long): JsonObject {
    val room = info.obj("room_info")
    val author = info.obj("anchor_info").obj("base_info")
    return buildJsonObject {
        put("cover", room.text("cover"))
        put("sourceID", roomId.toString())
        put("title", room.text("title"))
        put("url", "https://live.bilibili.com/$roomId")
        put("authorID", room.text("uid"))
        put("source", "直播")
        put("desc", room.text("title"))
        put("author", author.text("uname"))
    }
}

@Composable
private fun LiveRoomHeader(
    ui: LivePlaybackState, roomId: Long, onUploader: (Long) -> Unit, onBack: () -> Unit, onNotice: (String) -> Unit,
    onRank: () -> Unit, onShare: (JsonObject) -> Unit,
) {
    val context = LocalContext.current
    val link = "https://live.bilibili.com/$roomId"
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().statusBarsPadding().displayCutoutPadding().height(56.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack, Modifier.width(40.dp)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", Modifier.size(22.dp), tint = Color.White)
        }
        Box(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            ui.info?.let { info ->
                val anchor = info.obj("anchor_info").obj("base_info")
                val uid = info.obj("room_info").number("uid")
                Row(Modifier.clickable(enabled = uid > 0) { onUploader(uid) },
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    AsyncImage(https(anchor.text("face")), null, Modifier.size(34.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                            Text(anchor.text("uname"), Modifier.weight(1f, fill = false), color = Color.White,
                                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            ui.onlineCount?.let {
                                Text("高能观众(${mediaCount(it)})", Modifier.clickable(onClick = onRank),
                                    color = Color.White, fontSize = 12.sp)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (ui.watched.isNotBlank()) Text(ui.watched, fontSize = 12.sp, color = Color.White)
                            ui.liveTime?.let { start ->
                                var elapsed by remember(start) { mutableLongStateOf(System.currentTimeMillis() / 1000 - start) }
                                LaunchedEffect(start) {
                                    while (true) {
                                        delay(300_000)
                                        elapsed = System.currentTimeMillis() / 1000 - start
                                    }
                                }
                                Text(liveElapsed(elapsed), fontSize = 12.sp, color = Color.White)
                            }
                        }
                    }
                }
            }
        }
        Box {
            IconButton({ menu = true }, Modifier.size(34.dp)) {
                Icon(Icons.Default.MoreVert, "更多", Modifier.size(22.dp), tint = Color.White)
            }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("复制链接") }, { menu = false; context.copyPlayerText(link); onNotice("已复制") },
                    Modifier.height(40.dp), leadingIcon = { Icon(Icons.Default.ContentCopy, null, Modifier.size(19.dp)) })
                DropdownMenuItem({ Text("分享直播间") }, { menu = false; context.sharePlayerText(link) },
                    Modifier.height(40.dp), leadingIcon = { Icon(Icons.Default.Share, null, Modifier.size(19.dp)) })
                ui.info?.let { info ->
                    DropdownMenuItem({ Text("分享至消息") }, { menu = false; onShare(liveShareContent(info, roomId)) },
                        Modifier.height(40.dp), leadingIcon = { Icon(Icons.Default.ForwardToInbox, null, Modifier.size(19.dp)) })
                }
            }
        }
    }
}

@Composable
internal fun LiveMedalButton(ui: LivePlaybackState, onClick: () -> Unit) {
    if (!ui.signedIn || ui.medal == null && !ui.hasMedal) return
    Box(Modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 5.dp)) {
        if (ui.medal != null) LiveMedalBadge(ui.medal)
        else Text("未佩戴", Modifier.border(1.dp, Color(0xb3ffffff), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 4.dp), color = Color(0xb3ffffff), fontSize = 12.sp, lineHeight = 1.em)
    }
}

@Composable
private fun LiveInputBar(
    ui: LivePlaybackState, model: LivePlaybackViewModel, showDanmaku: Boolean, toggleDanmaku: () -> Unit,
    firstPage: Boolean, modifier: Modifier,
) {
    val foreground = Color(0xffeeeeee)
    Box(modifier.clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
        .background(Color.White.copy(alpha = 0.1f)).drawBehind {
            val half = size.width / 2f
            drawLine(Color.White.copy(alpha = 0.10f), Offset.Zero, Offset(size.width, 0f), 2.dp.toPx())
            val x = if (firstPage) 0f else half
            drawLine(Color.White.copy(alpha = 0.38f), Offset(x, 0.5f), Offset(x + half, 0.5f))
        }.padding(start = 10.dp, top = 5.dp, end = 10.dp)) {
        Row(Modifier.fillMaxSize().clickable { model.openEditor() }.padding(top = 5.dp, bottom = 10.dp)
            .wrapContentHeight(Alignment.Top), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(toggleDanmaku, Modifier.size(34.dp).semantics {
                contentDescription = if (showDanmaku) "关闭弹幕" else "开启弹幕"
            }) {
                val icons = remember { FontFamily(Font(com.example.piliplus.core.designsystem.R.font.custom_icon)) }
                Text(if (showDanmaku) "\ue802" else "\ue801", fontFamily = icons, fontSize = 22.sp, color = foreground)
            }
            LiveMedalButton(ui, model::openMedals)
            Text("发送弹幕", Modifier.weight(1f), color = foreground)
            LiveLikeButton(ui.likeClicks, model, foreground)
            IconButton({ model.openEditor(emotes = true) }, Modifier.size(34.dp)) {
                Icon(Icons.Outlined.EmojiEmotions, "表情", Modifier.size(22.dp), tint = foreground)
            }
        }
    }
}

@Composable
private fun LiveLikeButton(clicks: Int, model: LivePlaybackViewModel, foreground: Color) {
    Box(Modifier.size(34.dp)
        .pointerInput(model) {
            detectTapGestures(onPress = {
                if (model.likePress()) try { tryAwaitRelease() } finally { model.likeRelease() }
            })
        }
        .semantics {
            contentDescription = "点赞"
            role = Role.Button
            onClick {
                if (model.likePress()) model.likeRelease()
                true
            }
        }, contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.ThumbUp, null, Modifier.size(22.dp), tint = foreground)
        if (clicks > 0) {
            AnimatedContent(clicks,
                Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset(30.dp, (-12).dp).wrapContentWidth(unbounded = true),
                transitionSpec = {
                    (scaleIn(tween(160, easing = LinearEasing)) togetherWith
                        scaleOut(tween(160, easing = LinearEasing))).using(null)
                }, label = "点赞") { count ->
                Text("x$count", color = MaterialTheme.colorScheme.primary, fontSize = 16.sp, softWrap = false)
            }
        }
    }
}

@Composable
private fun LiveChatRow(
    chat: LiveChat,
    menuOpen: Boolean,
    showMedal: Boolean,
    anchor: Boolean,
    portraitStream: Boolean,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onUploader: (Long) -> Unit,
    onNotice: (String) -> Unit,
    signedIn: Boolean,
    onReply: () -> Unit,
    onShield: () -> Unit,
    onReport: () -> Unit,
) {
    val context = LocalContext.current
    val senderId = chat.menuUserId
    val replyId = chat.replyMid
    val sender = "${chat.name}: "
    val senderStyle = SpanStyle(color = Color.White.copy(alpha = if (portraitStream) 0.9f else 0.6f))
    val replyStyle = SpanStyle(color = MaterialTheme.colorScheme.primary)
    val openMenu by rememberUpdatedState(onOpenMenu)
    val openUploader by rememberUpdatedState(onUploader)
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var releaseX by remember { mutableFloatStateOf(0f) }
    var menuX by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val body = MaterialTheme.typography.bodyMedium
    val (label, inline) = remember(chat, senderStyle, replyStyle, showMedal, anchor, density, measurer, body) {
        val content = mutableMapOf<String, InlineTextContent>()
        val text = buildAnnotatedString {
            fun badge(id: String, name: String, fontSize: Int, padding: Int, draw: @Composable () -> Unit) {
                val size = measurer.measure(name, body.copy(fontSize = fontSize.sp, fontWeight = FontWeight.Bold,
                    lineHeight = 1.em), maxLines = 1).size
                val space = with(density) {
                    Placeholder((size.width.toDp() + (padding + 4).dp).toSp(), (size.height.toDp() + 6.dp).toSp(),
                        PlaceholderVerticalAlign.TextCenter)
                }
                content[id] = InlineTextContent(space) { Box(Modifier.padding(end = 4.dp)) { draw() } }
                appendInlineContent(id, name)
            }
            if (anchor) badge("anchor", "主播", 11, 8) {
                val primary = MaterialTheme.colorScheme.primary
                Text("主播", Modifier.border(1.dp, primary, RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 3.dp), color = primary, style = body, fontWeight = FontWeight.Bold,
                    fontSize = 11.sp, lineHeight = 1.em)
            }
            if (showMedal) chat.medal?.let { medal ->
                if (medal.text("name").isNotEmpty() && medal.number("level") > 0) {
                    badge("medal", "${medal.text("name")} ${medal.number("level")}", 10, 12) { LiveMedalBadge(medal) }
                }
            }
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
            fun emote(key: String, value: JsonObject, unique: Boolean) {
                val id = "emoji:$key"
                val (width, height) = liveChatEmoteSize(value, unique, density.density)
                val placeholder = with(density) { Placeholder(width.dp.toSp(), height.dp.toSp(), PlaceholderVerticalAlign.TextCenter) }
                content[id] = InlineTextContent(placeholder) {
                    LiveEmoteImage(value.text("url"), key, Modifier.fillMaxSize())
                }
                appendInlineContent(id, key.ifEmpty { "表情" })
            }
            val unique = chat.uniqueEmote
            val emotes = chat.emotes.orEmpty()
            val keys = emotes.keys.filter(String::isNotEmpty)
            if (unique != null) emote(chat.text, unique, true)
            else if (keys.isEmpty()) append(chat.text)
            else {
                var offset = 0
                for (match in Regex(keys.joinToString("|") { Regex.escape(it) }).findAll(chat.text)) {
                    append(chat.text.substring(offset, match.range.first))
                    emote(match.value, emotes.getValue(match.value).jsonObject, false)
                    offset = match.range.last + 1
                }
                append(chat.text.substring(offset))
            }
        }
        text to content
    }
    fun copy(value: String) {
        onDismissMenu()
        context.copyPlayerText(value)
        onNotice("已复制")
    }
    Box {
        Text(label, inlineContent = inline, style = body, fontSize = 14.sp, color = Color.White, modifier = Modifier
            .background(if (portraitStream) Color.Black.copy(alpha = 0.4f) else Color(0x15ffffff), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp).then(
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
                                releaseX = change.position.x + 10.dp.toPx()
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
            if (signedIn) {
                DropdownMenuItem(text = { Text("@TA", fontSize = 13.sp) }, onClick = { onDismissMenu(); onReply() },
                    modifier = Modifier.height(38.dp))
                DropdownMenuItem(text = { Text("屏蔽发送者", fontSize = 13.sp) }, onClick = { onDismissMenu(); onShield() },
                    modifier = Modifier.height(38.dp))
                DropdownMenuItem(text = { Text("举报选中弹幕", fontSize = 13.sp) }, onClick = { onDismissMenu(); onReport() },
                    modifier = Modifier.height(38.dp))
            }
        }
    }
}

internal fun liveChatEmoteSize(emote: JsonObject, unique: Boolean, density: Float): Pair<Float, Float> {
    val custom = unique && !emote.text("emoticon_unique").startsWith("official_")
    val width = if (custom) 162f else emote.decimal("width").toFloat()
    val height = if (custom) 162f else emote.decimal("height", width.toDouble()).toFloat()
    val scale = if (unique) density else 1f
    return (width / scale).coerceIn(1f, 2048f) to (height / scale).coerceIn(1f, 2048f)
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
