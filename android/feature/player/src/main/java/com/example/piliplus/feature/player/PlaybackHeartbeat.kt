package com.example.piliplus.feature.player

/** One clock per configured video, shared by all its progressive windows. */
internal class PlaybackHeartbeat {
    private var lastSeconds = 0L
    private var ended = false

    fun seek(positionMs: Long) {
        lastSeconds = positionMs / 1_000
        ended = false
    }

    fun playing(positionMs: Long, resumed: Boolean = false): Long? {
        val seconds = positionMs / 1_000
        val interval = if (resumed) 2 else 5
        if (ended || seconds - lastSeconds < interval) return null
        lastSeconds = seconds
        return seconds
    }

    fun complete(): Long? {
        if (ended) return null
        ended = true
        return -1L
    }

    fun leave(positionMs: Long, durationMs: Long, continuePlaying: Boolean = false): Long? {
        if (ended) return null
        ended = !continuePlaying
        if (durationMs > 0 && kotlin.math.abs(durationMs - positionMs) <= 1_000) return -1L
        return (positionMs / 1_000).takeIf { it > 0 }
    }
}
