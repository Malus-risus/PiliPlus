package com.example.piliplus.feature.player

import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import kotlinx.coroutines.delay

internal fun formatPlaybackTime(milliseconds: Long): String {
    val seconds = (milliseconds.coerceAtLeast(0) / 1000)
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(seconds / 60, seconds % 60)
}

@UnstableApi
@Composable
internal fun PlayerSurface(
    player: Player,
    modifier: Modifier = Modifier,
    danmaku: List<Danmaku> = emptyList(),
    showDanmaku: Boolean = true,
    blockedWords: List<String> = emptyList(),
    subtitles: List<SubtitleCue> = emptyList(),
    onPip: () -> Unit = {},
    onPosition: (Long) -> Unit = {},
    live: Boolean = false,
    video: Boolean = true,
    preferences: PlayerPreferences = PlayerPreferences(),
    onFullscreen: (Boolean) -> Unit = {},
    fullscreen: Boolean = false,
    error: String? = null,
    onRetry: () -> Unit = {},
    ownershipToken: String? = null,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val pip = remember(configuration) { context.activity()?.isInPictureInPictureMode == true }
    val view = LocalView.current
    val owner by PlaybackTransport.owners.collectAsState()
    val ownsPlayback = ownershipToken == null || owner == ownershipToken
    var position by remember(player) { mutableStateOf(player.currentPlaybackPositionMs()) }
    var duration by remember(player) { mutableLongStateOf(player.completePlaybackDurationMs()) }
    var playing by remember(player) { mutableStateOf(player.isPlaying) }
    var buffering by remember(player) { mutableStateOf(player.playbackState == Player.STATE_BUFFERING) }
    var controls by remember { mutableStateOf(true) }
    var gestureMessage by remember { mutableStateOf("") }
    var speedMenu by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragPosition by remember { mutableLongStateOf(0) }
    val currentFullscreen by rememberUpdatedState(fullscreen)
    val currentOnPosition by rememberUpdatedState(onPosition)
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val activity = context.activity()
    val previousBrightness = remember(activity) { PlaybackTransport.baselineBrightness
        ?: (activity?.window?.attributes?.screenBrightness ?: -1f).also { PlaybackTransport.baselineBrightness = it } }
    PlayerPipEffect(player, video && preferences.autoPip, playing, ownershipToken, ownsPlayback)
    DisposableEffect(view, playing, video, ownsPlayback) {
        if (ownsPlayback) view.keepScreenOn = playing && video
        onDispose { if (ownershipToken == null || PlaybackTransport.ownerToken == ownershipToken) view.keepScreenOn = false }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(playbackState: Int) { buffering = playbackState == Player.STATE_BUFFERING }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            if (ownershipToken == null || PlaybackTransport.ownerToken == ownershipToken) {
                activity?.window?.attributes = activity?.window?.attributes?.apply { screenBrightness = previousBrightness }
                PlaybackTransport.baselineBrightness = null
                if (currentFullscreen) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPlaybackPositionMs()
            duration = player.completePlaybackDurationMs()
            position?.let { currentOnPosition(it) }
            delay(100)
        }
    }
    LaunchedEffect(controls, playing) { if (controls && playing) { delay(5000); controls = false } }
    LaunchedEffect(gestureMessage) { if (gestureMessage.isNotEmpty()) { delay(1000); gestureMessage = "" } }
    Box(modifier.background(Color.Black)
        .pointerInput(player, live, preferences.longPressSpeed) {
            var previousSpeed = player.playbackParameters.speed
            var fast = false
            detectTapGestures(onPress = { previousSpeed = player.playbackParameters.speed; tryAwaitRelease(); if (fast) { player.setPlaybackSpeed(previousSpeed); fast = false } },
                onLongPress = { if (!live) { fast = true; player.setPlaybackSpeed(preferences.longPressSpeed); gestureMessage = "${preferences.longPressSpeed}× 快进" } },
                onTap = { controls = !controls }, onDoubleTap = { offset ->
                if (!live) {
                    val change = if (offset.x < size.width / 2) -10_000 else 10_000
                    val current = player.currentPlaybackPositionMs()
                    if (current == null) gestureMessage = "进度暂不可用"
                    else {
                        val target = (current + change).coerceIn(0, player.completePlaybackDurationMs().takeIf { it > 0 } ?: Long.MAX_VALUE)
                        gestureMessage = if (player.seekPlaybackPosition(target)) {
                            if (change > 0) "快进 10 秒" else "后退 10 秒"
                        } else "暂时无法定位到指定时间"
                    }
                } else if (player.isPlaying) player.pause() else player.play()
            })
        }
        .pointerInput(player, live) {
            var target: Double? = null
            var seekDuration = 0L
            detectHorizontalDragGestures(onDragStart = {
                seekDuration = player.completePlaybackDurationMs()
                target = if (!live && seekDuration > 0) player.currentPlaybackPositionMs()?.toDouble() else null
                if (!live && target == null) gestureMessage = "进度或时长暂不可用"
            }, onDragEnd = {
                target?.let { if (!player.seekPlaybackPosition(it.toLong().coerceAtLeast(0))) gestureMessage = "暂时无法定位到指定时间" }
                target = null
            }, onDragCancel = { target = null }) { change, amount ->
                if (!live) {
                    change.consume()
                    target?.let { current ->
                        val next = (current + amount / size.width.coerceAtLeast(1) * seekDuration).coerceIn(0.0, seekDuration.toDouble())
                        target = next
                        gestureMessage = "跳转 ${formatPlaybackTime(next.toLong())}"
                    }
                }
            }
        }
        .pointerInput(player) {
            var left = false; var brightness = 0.5f; var volume = 0f
            val maximumVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            detectVerticalDragGestures(onDragStart = { offset ->
                left = offset.x < size.width / 2
                brightness = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0 } ?: 0.5f
                volume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
            }) { change, amount ->
                change.consume()
                if (left) {
                    brightness = (brightness - amount / size.height).coerceIn(0.05f, 1f)
                    activity?.window?.attributes = activity?.window?.attributes?.apply { screenBrightness = brightness }
                    gestureMessage = "亮度 ${(brightness * 100).toInt()}%"
                } else {
                    volume = (volume - amount / size.height * maximumVolume).coerceIn(0f, maximumVolume.toFloat())
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume.toInt(), 0)
                    gestureMessage = "音量 ${(volume * 100 / maximumVolume.coerceAtLeast(1)).toInt()}%"
                }
            }
        }) {
        if (video) ContentFrame(player = player, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Fit)
        position?.let { DanmakuOverlay(danmaku, it, showDanmaku && !pip, blockedWords, Modifier.matchParentSize(), preferences) }
        val cue = position?.let { current -> subtitles.lastOrNull { current in it.startMs until it.endMs } }
        cue?.let { Text(it.text, color = Color.White, style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (controls) 88.dp else 24.dp).background(Color.Black.copy(alpha = 0.7f)).padding(6.dp)) }
        if (buffering) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
        error?.let { message ->
            Column(Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.8f)).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(message, color = Color.White)
                TextButton(onClick = onRetry) { Text("重试", color = Color.White) }
            }
        }
        if (gestureMessage.isNotBlank()) Text(gestureMessage, color = Color.White, modifier = Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.7f)).padding(12.dp))
        if (controls && !pip) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 8.dp)) {
            if (!live) Slider(value = (if (dragging) dragPosition else position ?: 0).toFloat().coerceIn(0f, duration.coerceAtLeast(1).toFloat()),
                onValueChange = { dragging = true; dragPosition = it.toLong() }, onValueChangeFinished = {
                    if (!player.seekPlaybackPosition(dragPosition)) gestureMessage = "暂时无法定位到指定时间"
                    dragging = false
                }, valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
                enabled = position != null && duration > 0 && player.currentMediaItem?.playbackTimeline(duration)?.seekPosition(duration) != null,
                modifier = Modifier.height(28.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = { if (playing) player.pause() else player.play() }) { Text(if (playing) "暂停" else "播放", color = Color.White) }
                val positionText = position?.let(::formatPlaybackTime) ?: "进度暂不可用"
                val durationText = duration.takeIf { it > 0 }?.let(::formatPlaybackTime) ?: "未知"
                Text(if (live) "直播" else "$positionText / $durationText", color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                if (!live) Box {
                    TextButton(onClick = { speedMenu = true }) { Text("${player.playbackParameters.speed}×", color = Color.White) }
                    DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                        listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f).forEach { speed -> DropdownMenuItem(text = { Text("${speed}×") }, onClick = { player.setPlaybackSpeed(speed); speedMenu = false }) }
                    }
                }
                if (video) {
                    TextButton(onClick = onPip) { Text("小窗", color = Color.White) }
                    TextButton(onClick = { val expanded = !fullscreen; onFullscreen(expanded); activity?.requestedOrientation = if (expanded) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }) { Text(if (fullscreen) "退出" else "全屏", color = Color.White) }
                }
            }
        }
    }
}
