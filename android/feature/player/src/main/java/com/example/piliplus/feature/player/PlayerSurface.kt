package com.example.piliplus.feature.player

import android.content.Context
import android.media.AudioManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.delay

internal fun formatPlaybackTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) "%02d:%02d:%02d".format(Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60)
        else "%02d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlayerSurface(
    player: Player,
    modifier: Modifier = Modifier,
    danmaku: List<Danmaku> = emptyList(),
    showDanmaku: Boolean = true,
    subtitles: List<SubtitleCue> = emptyList(),
    onPip: () -> Unit = {},
    onPosition: (Long) -> Unit = {},
    live: Boolean = false,
    video: Boolean = true,
    preferences: PlayerPreferences = PlayerPreferences(),
    onFullscreen: (Boolean) -> Unit = {},
    fullscreen: Boolean = false,
    fullscreenVideoIsVertical: Boolean? = null,
    error: String? = null,
    onRetry: () -> Unit = {},
    ownershipToken: String? = null,
    seekPreview: SeekPreviewData? = null,
    onSpeed: (Float) -> Unit = {},
    onPrevious: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
    interactionActive: Boolean = false,
    onBack: (() -> Unit)? = null,
    onHome: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    danmakuControls: @Composable () -> Unit = {},
    extraControls: @Composable RowScope.() -> Unit = {},
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val activity = context.activity()
    val pip = activity?.isInPictureInPictureMode == true
    val view = LocalView.current
    val owner by PlaybackTransport.owners.collectAsStateWithLifecycle()
    val ownsPlayback = ownershipToken == null || owner == ownershipToken
    var position by remember(player) { mutableStateOf(player.currentPlaybackPositionMs()) }
    var duration by remember(player) { mutableLongStateOf(player.completePlaybackDurationMs()) }
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    var buffering by remember(player) { mutableStateOf(player.playbackState == Player.STATE_BUFFERING) }
    var playbackSpeed by remember(player) { mutableFloatStateOf(player.playbackParameters.speed) }
    var controls by remember { mutableStateOf(false) }
    var locked by remember { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }
    var gestureMessage by remember { mutableStateOf("") }
    var temporarySpeed by remember(player) { mutableStateOf<Float?>(null) }
    var speedMenu by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var seekPosition by remember { mutableStateOf<Long?>(null) }
    var quickSeek by remember { mutableIntStateOf(0) }
    val currentOnPosition by rememberUpdatedState(onPosition)
    val currentOnFullscreen by rememberUpdatedState(onFullscreen)
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val previousBrightness = remember(activity) { PlaybackTransport.baselineBrightness
        ?: (activity?.window?.attributes?.screenBrightness ?: -1f).also { PlaybackTransport.baselineBrightness = it } }
    val previousOrientation = remember(activity) { activity?.requestedOrientation }
    val screenRatio by rememberUpdatedState(
        maxOf(configuration.screenWidthDp, configuration.screenHeightDp).toFloat() /
            minOf(configuration.screenWidthDp, configuration.screenHeightDp).coerceAtLeast(1),
    )

    fun ownsPlayer(): Boolean = ownershipToken == null || PlaybackTransport.ownerToken == ownershipToken
    fun showControls() { controls = true; interaction++ }
    fun setFullscreen(expanded: Boolean) {
        if (!ownsPlayer()) return
        currentOnFullscreen(expanded)
        if (expanded) {
            if (fullscreenVideoIsVertical == null) {
                fullscreenOrientation(preferences.fullscreenMode, player.videoSize.height > player.videoSize.width, screenRatio)
                    ?.let { activity?.requestedOrientation = it }
            }
        } else fullscreenExitOrientation(preferences.fullscreenMode)?.let { activity?.requestedOrientation = it }
    }
    LaunchedEffect(activity, fullscreen, ownsPlayback, preferences.fullscreenMode, fullscreenVideoIsVertical) {
        if (fullscreen && !pip && ownsPlayer() && fullscreenVideoIsVertical != null) {
            fullscreenOrientation(preferences.fullscreenMode, fullscreenVideoIsVertical, screenRatio)
                ?.let { if (activity?.requestedOrientation != it) activity?.requestedOrientation = it }
        }
    }
    fun togglePlayback() {
        if (!ownsPlayer()) return
        if (player.isPlaying) player.pause() else {
            val current = player.currentPlaybackPositionMs()
            if (!live && (player.playbackState == Player.STATE_ENDED || duration > 0 && current != null && duration - current <= 50)) {
                if (!player.seekPlaybackPosition(0)) player.seekTo(0, 0)
            }
            player.play()
        }
    }
    PlayerPipEffect(player, video && preferences.autoPip, playing, ownershipToken, ownsPlayback)
    DisposableEffect(view, playing, video, ownsPlayback) {
        if (ownsPlayback) view.keepScreenOn = playing && video
        onDispose { if (ownsPlayer()) view.keepScreenOn = false }
    }
    DisposableEffect(activity, fullscreen, ownsPlayback) {
        val insets = activity?.window?.let { WindowCompat.getInsetsController(it, view) }
        if (fullscreen && ownsPlayback && !pip) {
            insets?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (fullscreen && ownsPlayer()) insets?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(playbackState: Int) { buffering = playbackState == Player.STATE_BUFFERING }
            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) { playbackSpeed = playbackParameters.speed }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            if (ownsPlayer()) {
                temporarySpeed?.let(player::setPlaybackSpeed)
                activity?.window?.attributes = activity?.window?.attributes?.apply { screenBrightness = previousBrightness }
                PlaybackTransport.baselineBrightness = null
                previousOrientation?.let { activity?.requestedOrientation = it }
            }
        }
    }
    LaunchedEffect(player, ownsPlayback) {
        if (!ownsPlayback) return@LaunchedEffect
        while (true) {
            position = player.currentPlaybackPositionMs()
            duration = player.completePlaybackDurationMs()
            position?.let { currentOnPosition(it) }
            delay(100)
        }
    }
    LaunchedEffect(controls, interaction, dragging, speedMenu, quickSeek, interactionActive, preferences.controlsDurationMs) {
        if (controls && !dragging && !speedMenu && quickSeek == 0 && !interactionActive) {
            delay(preferences.controlsDurationMs)
            controls = false
        }
    }
    LaunchedEffect(quickSeek) {
        if (quickSeek == 0) return@LaunchedEffect
        delay(400)
        if (ownsPlayer()) {
            val current = player.currentPlaybackPositionMs()
            val limit = player.completePlaybackDurationMs().takeIf { it > 0 } ?: Long.MAX_VALUE
            if (current != null && player.seekPlaybackPosition((current + quickSeek * 1000L).coerceIn(0, limit))) {
                player.play()
                controls = false
            } else gestureMessage = "暂时无法定位到指定时间"
        }
        quickSeek = 0
    }
    LaunchedEffect(gestureMessage, dragging, temporarySpeed) {
        if (gestureMessage.isNotEmpty() && !dragging && temporarySpeed == null) { delay(200); gestureMessage = "" }
    }

    Box(modifier.testTag("player-surface").background(Color.Black)
        .pointerInput(player, live, locked, preferences) {
            detectTapGestures(
                onPress = {
                    val before = player.playbackParameters.speed
                    try { tryAwaitRelease() } finally {
                        if (temporarySpeed != null) {
                            if (ownsPlayer()) player.setPlaybackSpeed(before)
                            temporarySpeed = null
                            gestureMessage = ""
                        }
                    }
                },
                onLongPress = {
                    if (ownsPlayer()) longPressPlaybackSpeed(player.playbackParameters.speed, player.isPlaying, live, locked, preferences)?.let {
                        temporarySpeed = player.playbackParameters.speed
                        player.setPlaybackSpeed(it)
                        gestureMessage = it.toString() + "倍速中"
                    }
                },
                onTap = { controls = !controls; interaction++ },
                onDoubleTap = { offset ->
                    if (ownsPlayer()) when (doubleTapAction(offset.x / size.width.coerceAtLeast(1), live, locked, preferences.quickDoubleTap)) {
                        DoubleTapAction.TOGGLE -> { togglePlayback(); interaction++ }
                        DoubleTapAction.BACKWARD -> quickSeek = -preferences.seekStepSeconds
                        DoubleTapAction.FORWARD -> quickSeek = preferences.seekStepSeconds
                        DoubleTapAction.NONE -> Unit
                    }
                },
            )
        }
        .pointerInput(player, live, locked, preferences) {
            var total = Offset.Zero
            var horizontal = false
            var vertical: VerticalGesture? = null
            var start: Long? = null
            var brightness = 0.5f
            var volume = 0f
            var fullscreenChanged = false
            val maximumVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            detectDragGestures(
                onDragStart = { offset ->
                    total = Offset.Zero; horizontal = false; vertical = null; fullscreenChanged = false
                    start = player.currentPlaybackPositionMs()
                    seekPosition = null
                    brightness = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0 } ?: runCatching {
                        android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
                    }.getOrDefault(0.5f)
                    volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maximumVolume
                    vertical = verticalGesture(offset.x / size.width.coerceAtLeast(1))
                },
                onDragEnd = {
                    if (ownsPlayer() && !locked) seekPosition?.let { if (!player.seekPlaybackPosition(it)) gestureMessage = "暂时无法定位到指定时间" }
                    seekPosition = null; dragging = false; interaction++
                },
                onDragCancel = { seekPosition = null; dragging = false; interaction++ },
            ) { change, amount ->
                if (locked || !ownsPlayer()) return@detectDragGestures
                total += amount
                if (!dragging) {
                    horizontal = abs(total.x) > 3 * abs(total.y)
                    if (!horizontal && abs(total.y) <= 3 * abs(total.x)) return@detectDragGestures
                    dragging = true
                }
                change.consume()
                if (horizontal) {
                    if (!live) {
                        if (cancelsHorizontalSeek(change.position.x, change.position.y, size.width.toFloat(), size.height.toFloat())) {
                            seekPosition = null; gestureMessage = "松开手指，取消进退"
                        } else {
                            seekPosition = start?.let { horizontalSeekPosition(it, total.x, size.width.toFloat(), duration, preferences.relativeSlide, preferences.slideDuration) }
                            gestureMessage = if (seekPosition == null || duration <= 0) "进度或时长暂不可用" else ""
                        }
                    }
                } else when (vertical) {
                    VerticalGesture.BRIGHTNESS -> if (preferences.slideVolumeBrightness) {
                        brightness = gestureBrightness(brightness, amount.y, size.height.toFloat())
                        activity?.window?.attributes = activity?.window?.attributes?.apply { screenBrightness = brightness }
                        gestureMessage = "亮度 " + (brightness * 100).toInt() + "%"
                    }
                    VerticalGesture.VOLUME -> if (preferences.slideVolumeBrightness) {
                        volume = gestureVolume(volume, amount.y, size.height.toFloat())
                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (volume * maximumVolume).toInt(), 0)
                        gestureMessage = "音量 " + (volume * 100).toInt() + "%"
                    }
                    VerticalGesture.FULLSCREEN -> if (preferences.slideFullscreen && !fullscreenChanged) {
                        gestureFullscreen(total.y, preferences.fullscreenGestureReverse)?.let { setFullscreen(it); fullscreenChanged = true }
                    }
                    null -> Unit
                }
            }
        }) {
        if (video) ContentFrame(player = player, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Fit)
        position?.let { DanmakuOverlay(danmaku, it, showDanmaku && !pip, Modifier.matchParentSize(), preferences, fullscreen) }
        val cue = position?.let { current -> subtitles.lastOrNull { current in it.startMs until it.endMs } }
        cue?.let { Text(it.text, color = Color.White, style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (controls && !locked) 88.dp else 24.dp).background(Color.Black.copy(alpha = 0.7f)).padding(6.dp)) }
        if (buffering) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
        error?.let { message ->
            Column(Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.8f)).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(message, color = Color.White)
                TextButton(onClick = onRetry) { Text("重试", color = Color.White) }
            }
        }
        if (!playing && !buffering && !controls && !pip && !locked && error == null) IconButton(onClick = { togglePlayback() }, modifier = Modifier.align(Alignment.Center)) { Icon(Icons.Default.PlayArrow, "播放", tint = Color.White) }
        if (gestureMessage.isNotBlank()) Text(gestureMessage, color = Color.White, modifier = Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.7f)).padding(12.dp))
        seekPosition?.takeIf { dragging && duration > 0 }?.let { target ->
            Column(Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.7f)).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (preferences.showSeekPreview) seekPreview?.at(target)?.let { SeekPreviewImage(it) }
                Text(formatPlaybackTime(target) + " / " + formatPlaybackTime(duration), color = Color.White)
            }
        }
        if (quickSeek != 0) {
            val forward = quickSeek > 0
            TextButton(onClick = { quickSeek += if (forward) preferences.seekStepSeconds else -preferences.seekStepSeconds },
                modifier = Modifier.align(if (forward) Alignment.CenterEnd else Alignment.CenterStart).fillMaxHeight().fillMaxWidth(0.25f)) {
                Text((if (forward) "快进" else "快退") + abs(quickSeek) + "秒", color = Color.White)
            }
        }
        if (controls && !pip && fullscreen) TextButton(onClick = { locked = !locked; showControls() }, modifier = Modifier.align(Alignment.CenterStart)) { Text(if (locked) "解锁" else "锁定", color = Color.White) }
        if (onBack != null && !pip && !locked && (controls || !playing)) {
            Row(Modifier.align(Alignment.TopStart)) {
                IconButton(onClick = { if (fullscreen) setFullscreen(false) else onBack() }, modifier = Modifier.size(42.dp, 34.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", Modifier.size(15.dp), tint = Color.White)
                }
                if (onHome != null && (!fullscreen || configuration.screenWidthDp > configuration.screenHeightDp)) {
                    IconButton(onClick = {
                        if (ownsPlayer()) player.pause()
                        onHome()
                    }, modifier = Modifier.size(42.dp, 34.dp)) {
                        Icon(Icons.Filled.Home, "返回主页", Modifier.size(15.dp), tint = Color.White)
                    }
                }
            }
        }
        if (controls && fullscreen && !pip && !locked && onShare != null) {
            IconButton(onClick = onShare, modifier = Modifier.align(Alignment.TopEnd).offset(y = 46.dp).size(42.dp, 34.dp)) {
                Icon(Icons.Outlined.IosShare, "分享", Modifier.size(19.dp), tint = Color.White)
            }
        }
        if (controls && !pip && !locked) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 8.dp)) {
            if (!live) Slider(
                value = (seekPosition ?: position ?: 0).toFloat().coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
                onValueChange = { dragging = true; seekPosition = it.toLong() },
                onValueChangeFinished = { seekPosition?.let { if (!player.seekPlaybackPosition(it)) gestureMessage = "暂时无法定位到指定时间" }; seekPosition = null; dragging = false; showControls() },
                valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                enabled = ownsPlayback && position != null && duration > 0 && player.currentMediaItem?.playbackTimeline(duration)?.seekPosition(duration) != null,
                modifier = Modifier.height(28.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                IconButton(onClick = { togglePlayback(); if (player.playWhenReady) controls = false else showControls() }, modifier = Modifier.size(36.dp)) { Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "暂停" else "播放", tint = Color.White) }
                onPrevious?.let { IconButton(onClick = { it(); showControls() }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.SkipPrevious, "上一集", tint = Color.White) } }
                onNext?.let { IconButton(onClick = { it(); showControls() }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.SkipNext, "下一集", tint = Color.White) } }
                val positionText = position?.let(::formatPlaybackTime) ?: "进度暂不可用"
                val durationText = duration.takeIf { it > 0 }?.let(::formatPlaybackTime) ?: "未知"
                Text(if (live) "直播" else "$positionText / $durationText", color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                if (!live) Box {
                    TextButton(onClick = { speedMenu = true; showControls() }, contentPadding = PaddingValues(4.dp)) { Text(playbackSpeed.toString() + "x", color = Color.White) }
                    DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                        preferences.speeds.forEach { speed -> DropdownMenuItem(text = { Text(speed.toString() + "x") }, onClick = { player.setPlaybackSpeed(speed); onSpeed(speed); speedMenu = false; showControls() }) }
                    }
                }
                if (video) {
                    danmakuControls()
                    IconButton(onClick = onPip, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.PictureInPictureAlt, "画中画", tint = Color.White) }
                    IconButton(onClick = { setFullscreen(!fullscreen); showControls() }, modifier = Modifier.size(36.dp)) { Icon(if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen, if (fullscreen) "退出全屏" else "全屏", tint = Color.White) }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, content = extraControls)
        }
    }
}

@Composable
internal fun PlayerDanmakuControls(
    enabled: Boolean,
    onToggle: (() -> Unit)?,
    onSettings: () -> Unit,
    live: Boolean = false,
) {
    val icons = remember { FontFamily(Font(com.example.piliplus.core.designsystem.R.font.custom_icon)) }
    val size = if (live) Modifier.size(34.dp, 30.dp) else Modifier.size(42.dp, 34.dp)
    val fontSize = if (live) 18.sp else 20.sp
    if (onToggle != null) {
        IconButton(onToggle, size.semantics { contentDescription = if (enabled) "关闭弹幕" else "开启弹幕" }) {
            Text(if (enabled) "\ue802" else "\ue801", fontFamily = icons, fontSize = fontSize, color = Color.White)
        }
    }
    IconButton(onSettings, size.semantics { contentDescription = "弹幕设置" }) {
        Text("\ue803", fontFamily = icons, fontSize = fontSize, color = Color.White)
    }
}
