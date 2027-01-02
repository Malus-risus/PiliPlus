package com.example.piliplus.feature.player

import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.avToBv
import com.example.piliplus.core.network.episodeId
import kotlinx.serialization.json.JsonObject

internal data class VideoPlaylistItem(
    val bvid: String, val cid: Long, val title: String, val episodeId: Long? = null,
    val downloadDurationMs: Long? = null,
    val downloadBvid: String = bvid,
    val downloadEpisodeId: Long? = episodeId,
    val downloadPugvAid: Long? = null,
    val downloadIsPugv: Boolean = false,
    val downloadCover: String? = null,
    val downloadTitle: String? = null,
    val downloadOwner: String? = null,
)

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
        val aid = it.number("aid").takeIf { value -> value in 1 until (1L shl 51) }
        val downloadBvid = it.text("bvid").ifBlank { aid?.let(::avToBv).orEmpty() }
        val downloadIsPugv = it.text("from") == "pugv"
        val duration = it.number("duration", -1).takeIf { value -> value >= 0 }
        VideoPlaylistItem(it.text("bvid", fallbackBvid), cid, it.text("long_title").ifBlank { it.text("title") }, id,
            downloadDurationMs = duration?.let { value -> value * if (downloadIsPugv) 1000 else 1 },
            downloadBvid = downloadBvid, downloadEpisodeId = it.playbackEpisodeId(true),
            downloadPugvAid = aid.takeIf { downloadIsPugv }, downloadIsPugv = downloadIsPugv,
            downloadCover = it.text("cover"))
    }.distinctBy(VideoPlaylistItem::episodeId)

internal fun videoPlaylist(detail: JsonObject?, source: PlaybackSource?): List<VideoPlaylistItem> {
    if (detail == null || source == null) return emptyList()
    if (source.episodeId != null) {
        return detail.pgcVideoPlaylist(source.bvid, source.pugvAid != null)
    }
    val pages = detail.objects("pages")
    if (pages.size > 1) return pages.filter { it.number("cid") > 0 }.map {
        VideoPlaylistItem(source.bvid, it.number("cid"), it.text("part", source.title), downloadDurationMs = it.number("duration") * 1000)
    }
    val episodes = detail.obj("ugc_season").objects("sections").flatMap { it.objects("episodes") }
    if (episodes.isNotEmpty()) return episodes.filter { it.number("cid") > 0 && it.text("bvid").isNotBlank() }.map {
        val cid = it.number("cid")
        val page = it.objects("pages").firstOrNull { page -> page.number("cid") == cid }
            ?: it.obj("page").takeIf { page -> page.number("cid") == cid }
            ?: if (it.text("bvid") == source.bvid) pages.firstOrNull { page -> page.number("cid") == cid } else null
        val arc = it.obj("arc")
        VideoPlaylistItem(it.text("bvid"), cid, it.text("title"), downloadDurationMs = page?.let { page -> page.number("duration") * 1000 },
            downloadCover = arc.text("pic"), downloadTitle = it.text("title"), downloadOwner = arc.obj("author").text("name"))
    }
    return listOf(VideoPlaylistItem(source.bvid, source.cid, source.pageTitle, downloadDurationMs = detail.pageDurationMs(source.cid)))
}

internal fun JsonObject.pageDurationMs(cid: Long): Long = objects("pages")
    .firstOrNull { it.number("cid") == cid }?.number("duration")?.times(1000) ?: 0

internal fun parseSubtitleCues(response: JsonObject): List<SubtitleCue> = response.objects("body").mapNotNull {
    val from = it.decimal("from", Double.NaN)
    val to = it.decimal("to", Double.NaN)
    if (!from.isFinite() || !to.isFinite()) return@mapNotNull null
    val start = (from * 1000).toLong()
    val end = (to * 1000).toLong()
    it.text("content").takeIf { content -> content.isNotBlank() && start >= 0 && end > start }?.let { text -> SubtitleCue(start, end, text) }
}
