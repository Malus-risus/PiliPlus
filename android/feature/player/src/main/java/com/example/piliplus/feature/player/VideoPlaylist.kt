package com.example.piliplus.feature.player

import kotlinx.serialization.json.JsonObject

internal data class VideoPlaylistItem(val bvid: String, val cid: Long, val title: String, val episodeId: Long? = null)

internal fun videoPlaylist(detail: JsonObject?, source: PlaybackSource?): List<VideoPlaylistItem> {
    if (detail == null || source == null) return emptyList()
    if (source.episodeId != null) {
        val episodes = detail.objects("episodes") + detail.objects("section").flatMap { it.objects("episodes") }
        return episodes.filter { it.number("cid") > 0 && it.number("id") > 0 }.distinctBy { it.number("id") }.map {
            VideoPlaylistItem(it.text("bvid", source.bvid), it.number("cid"), it.text("long_title").ifBlank { it.text("title") }, it.number("id"))
        }
    }
    val pages = detail.objects("pages")
    if (pages.size > 1) return pages.filter { it.number("cid") > 0 }.map {
        VideoPlaylistItem(source.bvid, it.number("cid"), it.text("part", source.title))
    }
    val episodes = detail.obj("ugc_season").objects("sections").flatMap { it.objects("episodes") }
    if (episodes.isNotEmpty()) return episodes.filter { it.number("cid") > 0 && it.text("bvid").isNotBlank() }.map {
        VideoPlaylistItem(it.text("bvid"), it.number("cid"), it.text("title"))
    }
    return listOf(VideoPlaylistItem(source.bvid, source.cid, source.pageTitle))
}

internal fun parseSubtitleCues(response: JsonObject): List<SubtitleCue> = response.objects("body").mapNotNull {
    val from = it.decimal("from", Double.NaN)
    val to = it.decimal("to", Double.NaN)
    if (!from.isFinite() || !to.isFinite()) return@mapNotNull null
    val start = (from * 1000).toLong()
    val end = (to * 1000).toLong()
    it.text("content").takeIf { content -> content.isNotBlank() && start >= 0 && end > start }?.let { text -> SubtitleCue(start, end, text) }
}
