package com.example.piliplus.feature.player

import kotlinx.serialization.json.JsonObject

/** A link's part number is the server's one-based page field, not its array offset. */
internal fun selectVideoCid(metadata: JsonObject, cid: Long, page: Int?, episodeCid: Long? = null): Long {
    val pages = metadata.objects("pages")
    val requestedPageCid = page?.takeIf { it > 0 }?.let { requested ->
        pages.firstOrNull { it.number("page") == requested.toLong() }?.number("cid")?.takeIf { it > 0 }
    }
    return cid.takeIf { it > 0 } ?: requestedPageCid ?: metadata.number("cid").takeIf { it > 0 }
        ?: pages.firstOrNull()?.number("cid")?.takeIf { it > 0 } ?: episodeCid?.takeIf { it > 0 } ?: 0
}

/** A valid start remains unchanged, including the final seconds of media. */
internal fun clampStartPosition(positionMs: Long, durationMs: Long): Long {
    val position = positionMs.coerceAtLeast(0)
    return if (durationMs > 0) position.coerceAtMost(durationMs - 1) else position
}

/** Retain an explicit start for its original CID until media and initial position are configured. */
internal class VideoStartPosition {
    private var captured = false
    private var pendingStartMs: Long? = null
    private var targetCid: Long? = null

    fun capture(startMs: Long?) {
        if (captured) return
        captured = true
        pendingStartMs = startMs?.takeIf { it >= 0 }
    }

    fun bindTarget(cid: Long) {
        if (targetCid == null && cid > 0) targetCid = cid
    }

    fun resolve(cid: Long, previousPositionMs: Long?, serverPositionMs: Long, durationMs: Long): Long {
        pendingStartMs?.takeIf { cid == targetCid }?.let { requested ->
            return clampStartPosition(requested, durationMs)
        }
        val resume = previousPositionMs ?: serverPositionMs
        return clampStartPosition(resume, durationMs)
    }

    fun consumeIfConfigured(cid: Long, positionAccepted: Boolean) {
        if (cid == targetCid && positionAccepted) pendingStartMs = null
    }
}

internal data class PlaybackSeekPosition(val mediaItemIndex: Int, val positionMs: Long)

internal data class PlaybackProgressSnapshot(val positionMs: Long, val durationMs: Long)

/** The same timeline drives foreground controls, saved progress and background heartbeat. */
internal data class PlaybackTimeline(
    val partCount: Int = 1,
    val partDurationsMs: List<Long> = emptyList(),
    val declaredDurationMs: Long = 0,
) {
    init { require(partCount > 0) }

    val durationMs: Long
        get() {
            if (declaredDurationMs > 0) return declaredDurationMs
            var total = 0L
            for (index in 0 until partCount) {
                val length = partDurationsMs.getOrNull(index)?.takeIf { it > 0 } ?: return 0
                total = addPositions(total, length)
            }
            return total
        }

    /** Null means an unknown segment length prevents a reliable global-to-window conversion. */
    fun seekPosition(globalPositionMs: Long): PlaybackSeekPosition? {
        var remaining = globalPositionMs.coerceAtLeast(0)
        if (partCount == 1) return PlaybackSeekPosition(0, remaining)
        for (index in 0 until partCount) {
            if (remaining == 0L) return PlaybackSeekPosition(index, 0)
            val length = partDurationsMs.getOrNull(index)?.takeIf { it > 0 } ?: return null
            if (remaining < length) return PlaybackSeekPosition(index, remaining)
            if (index == partCount - 1) return PlaybackSeekPosition(index, length - 1)
            remaining -= length
        }
        return null
    }

    fun globalPositionMs(mediaItemIndex: Int, windowPositionMs: Long): Long? {
        val position = windowPositionMs.coerceAtLeast(0)
        if (partCount == 1) return position
        if (mediaItemIndex !in 0 until partCount) return null
        var offset = 0L
        for (index in 0 until mediaItemIndex) {
            val length = partDurationsMs.getOrNull(index)?.takeIf { it > 0 } ?: return null
            offset = addPositions(offset, length)
        }
        return addPositions(offset, position)
    }

    fun progressForPersistence(mediaItemIndex: Int, windowPositionMs: Long, ended: Boolean = false): PlaybackProgressSnapshot? {
        val position = globalPositionMs(mediaItemIndex, windowPositionMs) ?: return null
        val duration = durationMs
        if (partCount > 1 && duration <= 0) return null
        // Media3 controllers can sample slightly different positions past the end of the last window.
        val complete = ended && mediaItemIndex == partCount - 1 && duration > 0
        return PlaybackProgressSnapshot(if (complete) duration else position, duration)
    }
}

internal fun PlaybackSource.playbackTimeline(): PlaybackTimeline = PlaybackTimeline(
    partCount = if (video.isEmpty()) progressive.size.coerceAtLeast(1) else 1,
    partDurationsMs = if (video.isEmpty()) progressiveDurationsMs else emptyList(),
    declaredDurationMs = durationMs,
)

internal fun PlaybackSource.seekPosition(globalPositionMs: Long): PlaybackSeekPosition? =
    playbackTimeline().seekPosition(globalPositionMs)

internal fun PlaybackSource.globalPositionMs(mediaItemIndex: Int, windowPositionMs: Long): Long? =
    playbackTimeline().globalPositionMs(mediaItemIndex, windowPositionMs)

private fun addPositions(left: Long, right: Long): Long =
    if (left > Long.MAX_VALUE - right) Long.MAX_VALUE else left + right
