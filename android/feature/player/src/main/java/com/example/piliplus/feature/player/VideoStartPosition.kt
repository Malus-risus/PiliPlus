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

/** Retain an entry's explicit start across failed attempts, then consume it after playback starts. */
internal class VideoStartPosition {
    private var captured = false
    private var pendingStartMs: Long? = null

    fun capture(startMs: Long?) {
        if (captured) return
        captured = true
        pendingStartMs = startMs?.takeIf { it >= 0 }
    }

    fun resolve(previousPositionMs: Long?, localPositionMs: Long?, serverPositionMs: Long, durationMs: Long): Long {
        pendingStartMs?.let { requested ->
            return if (durationMs > 0) requested.coerceAtMost(durationMs - 1) else requested
        }
        val resume = previousPositionMs ?: localPositionMs ?: serverPositionMs
        return resume.takeIf { durationMs <= 0 || it < durationMs - 3000 } ?: 0
    }

    fun consume() {
        pendingStartMs = null
    }
}
