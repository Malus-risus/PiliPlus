package com.example.piliplus.feature.player

import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.episodeId
import kotlinx.serialization.json.JsonObject

internal data class VideoPlaylistItem(val bvid: String, val cid: Long, val title: String, val episodeId: Long? = null)

internal fun JsonObject.pgcEpisodes(): List<JsonObject> =
    objects("episodes") + objects("section").flatMap { it.objects("episodes") }

internal fun JsonObject.playbackEpisodeId(pugv: Boolean): Long? = try {
    episodeId(pugv)
} catch (_: ApiException) {
    null
}

internal fun JsonObject.pgcVideoPlaylist(fallbackBvid: String, pugv: Boolean = false): List<VideoPlaylistItem> =
    pgcEpisodes().mapNotNull {
        val cid = it.number("cid")
        if (cid <= 0) return@mapNotNull null
        val id = it.playbackEpisodeId(pugv) ?: return@mapNotNull null
        VideoPlaylistItem(it.text("bvid", fallbackBvid), cid, it.text("long_title").ifBlank { it.text("title") }, id)
    }.distinctBy(VideoPlaylistItem::episodeId)

internal fun videoPlaylist(detail: JsonObject?, source: PlaybackSource?): List<VideoPlaylistItem> {
    if (detail == null || source == null) return emptyList()
    if (source.episodeId != null) {
        return detail.pgcVideoPlaylist(source.bvid, source.pugvAid != null)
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
