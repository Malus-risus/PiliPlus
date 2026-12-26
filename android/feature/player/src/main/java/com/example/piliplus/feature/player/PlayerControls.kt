package com.example.piliplus.feature.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal val DEFAULT_PLAYBACK_SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f)

internal enum class DoubleTapAction { NONE, TOGGLE, BACKWARD, FORWARD }

internal fun doubleTapAction(fraction: Float, live: Boolean, locked: Boolean, quick: Boolean): DoubleTapAction = when {
    live || locked -> DoubleTapAction.NONE
    !quick -> DoubleTapAction.TOGGLE
    fraction < 0.25f -> DoubleTapAction.BACKWARD
    fraction < 0.75f -> DoubleTapAction.TOGGLE
    else -> DoubleTapAction.FORWARD
}

internal fun horizontalSeekPosition(
    startMs: Long, delta: Float, width: Float, durationMs: Long,
    relative: Boolean = false, slideDuration: Int = 90,
): Long {
    if (width <= 0 || !delta.isFinite() || durationMs <= 0) return startMs.coerceAtLeast(0)
    val range = if (relative) durationMs * (slideDuration / 100.0) else slideDuration * 1000.0
    return (startMs + delta / width * range).roundToLong().coerceIn(0, durationMs)
}

internal fun cancelsHorizontalSeek(x: Float, y: Float, width: Float, height: Float): Boolean =
    y <= height * 0.125f && (x <= width * 0.125f || x >= width * 0.875f)

internal enum class VerticalGesture { BRIGHTNESS, FULLSCREEN, VOLUME }
internal fun verticalGesture(fraction: Float): VerticalGesture = when {
    fraction < 1f / 3 -> VerticalGesture.BRIGHTNESS
    fraction < 2f / 3 -> VerticalGesture.FULLSCREEN
    else -> VerticalGesture.VOLUME
}

internal fun gestureBrightness(current: Float, delta: Float, height: Float): Float =
    (current - delta / height.coerceAtLeast(1f) / 3f).coerceIn(0f, 1f)

internal fun gestureVolume(current: Float, delta: Float, height: Float): Float =
    (current - delta / (height.coerceAtLeast(1f) * 0.5f)).coerceIn(0f, 1f)

internal fun gestureFullscreen(delta: Float, reverse: Boolean): Boolean? =
    if (delta > 2.5f) reverse else if (delta < -2.5f) !reverse else null

internal fun longPressPlaybackSpeed(current: Float, playing: Boolean, live: Boolean, locked: Boolean, preferences: PlayerPreferences): Float? =
    if (!playing || live || locked) null else if (preferences.autoLongPressSpeed) current * 2 else preferences.longPressSpeed

internal enum class PlaybackRepeatMode(val label: String) {
    PAUSE("播完暂停"), ORDER("顺序播放"), SINGLE("单个循环"), CYCLE("列表循环"), RELATED("自动连播");
    companion object {
        fun from(value: Int): PlaybackRepeatMode = entries.getOrElse(value) { PAUSE }
    }
}

internal data class PlaybackCompletion(val index: Int? = null, val replay: Boolean = false, val related: Boolean = false)

/** Media3 windows may be URL segments; repeat applies to the whole CID or episode. */
internal fun playbackCompletion(mode: Int, index: Int, count: Int, allowRelated: Boolean): PlaybackCompletion {
    if (index !in 0 until count) return PlaybackCompletion()
    val repeat = PlaybackRepeatMode.from(mode)
    if (repeat == PlaybackRepeatMode.PAUSE || (repeat == PlaybackRepeatMode.RELATED && !allowRelated)) return PlaybackCompletion()
    if (repeat == PlaybackRepeatMode.SINGLE) return PlaybackCompletion(replay = true)
    if (index in 0 until count - 1) return PlaybackCompletion(index = index + 1)
    return when (repeat) {
        PlaybackRepeatMode.CYCLE -> if (count > 1) PlaybackCompletion(index = 0) else PlaybackCompletion(replay = true)
        PlaybackRepeatMode.RELATED -> PlaybackCompletion(related = true)
        else -> PlaybackCompletion()
    }
}

internal fun adjacentPlaybackIndex(index: Int, count: Int, direction: Int, cycle: Boolean): Int? {
    if (index !in 0 until count || count <= 1) return null
    val next = index + direction
    return if (next in 0 until count) next else if (cycle) Math.floorMod(next, count) else null
}

internal fun videoUsesHorizontalLayout(enabled: Boolean, widthDp: Int, heightDp: Int): Boolean =
    enabled && widthDp >= 600 && widthDp > heightDp

internal fun portraitVideoHeight(shortSide: Float, longSide: Float, ratio: Float): Float =
    if (ratio < 16f / 9f) minOf(longSide * .65f, shortSide / ratio) else shortSide / (16f / 9f)

internal fun collapsedVideoOverlaps(expandedHeight: Float, pinnedHeight: Float, collapsedHeight: Float): Boolean =
    ((expandedHeight - collapsedHeight) * 100).roundToInt() < (pinnedHeight * 100).roundToInt()

internal class VideoHeaderScroll(private var limit: Float, private var ratio: Float = 16f / 9f) : NestedScrollConnection {
    fun updateRatio(ratio: Float, fullscreen: Boolean) {
        if (this.ratio != ratio && !fullscreen) expand()
        this.ratio = ratio
    }

    fun updateLimit(limit: Float, shouldExpand: Boolean) {
        this.limit = limit
        if (shouldExpand) expand() else if (collapsed > limit) collapsed = limit
    }

    var collapsed by mutableFloatStateOf(0f)
        private set

    fun expand() { collapsed = 0f }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        if (available.y < 0f) consume(available.y) else Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (available.y > 0f) consume(available.y) else Offset.Zero

    private fun consume(delta: Float): Offset {
        val before = collapsed
        collapsed = (before - delta).coerceIn(0f, limit)
        return Offset(0f, before - collapsed)
    }
}

internal fun videoLeftPanelWidth(widthDp: Float, heightDp: Float): Float {
    val leftWidth = (heightDp / widthDp * 1.08f).coerceIn(0.5f, 0.7f) * widthDp
    return if (widthDp >= 720f) widthDp - (widthDp - leftWidth).coerceIn(360f, 425f) else leftWidth
}

internal fun fullscreenExitOrientation(mode: Int): Int? = if (mode == 1) null else 1 // Portrait, except no-rotation mode.

internal fun fullscreenOrientation(mode: Int, isVertical: Boolean, screenRatio: Float): Int? = when (mode) {
    1 -> null
    2 -> 1 // ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    3 -> 0 // ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    4 -> if (isVertical || screenRatio < 1.2f) 1 else 0
    5 -> null
    else -> if (isVertical) 1 else 0
}
