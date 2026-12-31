package com.example.piliplus.feature.player

/** One clock per configured video, shared by all its progressive windows. */
internal class PlaybackHeartbeat {
    private enum class State { ACTIVE, LEFT, COMPLETED }

    private var lastSeconds = 0L
    private var state = State.ACTIVE

    fun seek(positionMs: Long) {
        lastSeconds = positionMs / 1_000
        state = State.ACTIVE
    }

    fun playing(positionMs: Long, resumed: Boolean = false): Long? {
        // If a part switch fails, the same media can resume without a seek.
        if (resumed && state == State.LEFT) state = State.ACTIVE
        val seconds = positionMs / 1_000
        val interval = if (resumed) 2 else 5
        if (state != State.ACTIVE || seconds - lastSeconds < interval) return null
        lastSeconds = seconds
        return seconds
    }

    fun complete(): Long? {
        if (state != State.ACTIVE) return null
        state = State.COMPLETED
        return -1L
    }

    fun leave(positionMs: Long, durationMs: Long, continuePlaying: Boolean = false): Long? {
        if (state != State.ACTIVE) return null
        if (durationMs > 0 && kotlin.math.abs(durationMs - positionMs) <= 1_000) return complete()
        if (!continuePlaying) state = State.LEFT
        return (positionMs / 1_000).takeIf { it > 0 }
    }
}
