package com.example.piliplus.feature.player

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

private const val PART_COUNT = "progressivePartCount"
private const val PART_INDEX = "progressivePartIndex"
private const val PART_DURATIONS = "progressiveDurationsMs"

@UnstableApi
internal fun MediaItem.withPlaybackTimeline(timeline: PlaybackTimeline, partIndex: Int = 0): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle()).apply {
        putInt(PART_COUNT, timeline.partCount)
        putInt(PART_INDEX, partIndex)
        putLongArray(PART_DURATIONS, timeline.partDurationsMs.toLongArray())
        putLong("durationMs", timeline.durationMs)
    }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

@UnstableApi
internal fun MediaItem.playbackTimeline(fallbackDurationMs: Long = 0): PlaybackTimeline {
    val extras = mediaMetadata.extras
    val count = (extras?.getInt(PART_COUNT, 1) ?: 1).coerceAtLeast(1)
    val declared = extras?.getLong("durationMs")?.takeIf { it > 0 }
        ?: if (count == 1) fallbackDurationMs.coerceAtLeast(0) else 0
    return PlaybackTimeline(count, extras?.getLongArray(PART_DURATIONS)?.toList().orEmpty(), declared)
}

@UnstableApi
internal fun MediaItem.globalPlaybackPositionMs(windowPositionMs: Long): Long? =
    playbackTimeline().globalPositionMs(mediaMetadata.extras?.getInt(PART_INDEX, 0) ?: 0, windowPositionMs)

@UnstableApi
internal fun Player.progressForPersistence(): PlaybackProgressSnapshot? {
    val item = currentMediaItem ?: return null
    val index = item.mediaMetadata.extras?.getInt(PART_INDEX, 0) ?: 0
    return item.playbackTimeline(duration).progressForPersistence(index, currentPosition, playbackState == Player.STATE_ENDED)
}

@UnstableApi
internal fun Player.currentPlaybackPositionMs(): Long? = currentMediaItem?.globalPlaybackPositionMs(currentPosition)

@UnstableApi
internal fun Player.completePlaybackDurationMs(): Long =
    currentMediaItem?.playbackTimeline(duration)?.durationMs ?: duration.coerceAtLeast(0)

@UnstableApi
internal fun Player.seekPlaybackPosition(globalPositionMs: Long): Boolean {
    val item = currentMediaItem ?: return false
    val timeline = item.playbackTimeline(duration)
    val target = timeline.seekPosition(globalPositionMs) ?: return false
    if (timeline.partCount == 1) {
        if (!isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) return false
        seekTo(target.positionMs)
    } else {
        val currentPart = item.mediaMetadata.extras?.getInt(PART_INDEX, 0) ?: 0
        if (currentPart !in 0 until timeline.partCount) return false
        val startIndex = currentMediaItemIndex - currentPart
        if (startIndex < 0) return false
        val targetIndex = startIndex + target.mediaItemIndex
        if (targetIndex !in 0 until mediaItemCount || !isCommandAvailable(Player.COMMAND_SEEK_TO_MEDIA_ITEM)) return false
        seekTo(targetIndex, target.positionMs)
    }
    return true
}
