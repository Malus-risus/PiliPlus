package com.example.piliplus.feature.player

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

data class VideoDynamicShare(
    val rid: Long,
    val dynType: Int,
    val picture: String?,
    val title: String,
    val author: String?,
    val authorMid: Long?,
    val commentAid: Long?,
)

internal data class VideoShare(
    val url: String,
    val text: String,
    val count: Long,
    val message: JsonObject?,
    val dynamic: VideoDynamicShare?,
    val bvid: String,
    val cid: Long,
    val episodeId: Long? = null,
) {
    fun matches(source: PlaybackSource): Boolean =
        source.episodeId == episodeId && source.cid == cid &&
            (episodeId != null || source.bvid == bvid)
}

internal fun videoShareTime(url: String, positionMs: Long?): String =
    if (positionMs != null && positionMs > 0) url + (if ('?' in url) "&" else "?") + "t=" + (positionMs / 1000.0)
    else url

internal fun ugcVideoShare(detail: JsonObject, activeBvid: String, aid: Long?, cid: Long, page: Int?): VideoShare? {
    val bvid = detail.text("bvid").takeIf(String::isNotBlank) ?: return null
    if (activeBvid.isNotBlank()) {
        if (bvid != activeBvid) return null
    } else if (aid == null || detail.number("aid") != aid) return null
    val selected = selectVideoCid(detail, cid, page)
    val part = detail.objects("pages").indexOfFirst { it.number("cid") == selected }
    val url = "https://www.bilibili.com/video/$bvid/" + if (part > 0) "?p=${part + 1}" else ""
    val title = detail.text("title")
    val owner = detail.obj("owner")
    val author = (owner["name"] as? JsonPrimitive)?.contentOrNull
    val dynamic = detail.number("aid").takeIf { it > 0 }?.let { videoAid ->
        VideoDynamicShare(videoAid, 8, (detail["pic"] as? JsonPrimitive)?.contentOrNull,
            title, author, owner.number("mid").takeIf { it > 0 }, videoAid)
    }
    return VideoShare(url, "$title UP主: ${author.orEmpty()} - $url",
        detail.obj("stat").number("share"), ugcMessageShareContent(detail), dynamic, bvid, selected)
}

internal fun pgcVideoShare(detail: JsonObject, activeEpisodeId: Long?, selectedCid: Long): VideoShare? {
    val episode = detail.findPgcEpisode(activeEpisodeId, pugv = false) ?: return null
    val episodeId = episode.playbackEpisodeId(false) ?: return null
    val cid = episode.number("cid").takeIf { it > 0 && (selectedCid <= 0 || selectedCid == it) } ?: return null
    val title = (detail["title"] as? JsonPrimitive)?.contentOrNull
    val showTitle = (episode["show_title"] as? JsonPrimitive)?.contentOrNull
    val messageTitle = (episode["share_copy"] as? JsonPrimitive)?.contentOrNull
        ?: "$title ${showTitle ?: (episode["long_title"] as? JsonPrimitive)?.contentOrNull}"
    val url = "https://www.bilibili.com/bangumi/play/ep$episodeId"
    val message = buildJsonObject {
        put("id", episodeId.toString())
        put("title", messageTitle)
        put("url", (episode["share_url"] as? JsonPrimitive)?.contentOrNull)
        put("headline", messageTitle)
        put("source", 16)
        put("thumb", (episode["cover"] as? JsonPrimitive)?.contentOrNull)
        put("source_desc", when (detail.number("type")) {
            -1L -> "课程"
            1L -> "番剧"
            2L -> "电影"
            3L -> "纪录片"
            4L -> "国创"
            5L -> "电视剧"
            6L -> "漫画"
            7L -> "综艺"
            else -> null
        })
    }
    val dynamic = episode.number("aid").takeIf { it > 0 }?.let { episodeAid ->
        val dynType = when (detail.number("type")) {
            1L -> 4097
            2L -> 4098
            3L -> 4101
            4L -> 4100
            5L, 7L -> 4099
            else -> -1
        }
        VideoDynamicShare(episodeId, dynType, (detail["cover"] as? JsonPrimitive)?.contentOrNull,
            "$title\n$showTitle", null, null, episodeAid)
    }
    return VideoShare(url, "$title $showTitle", detail.obj("stat").number("share"), message,
        dynamic, episode.text("bvid"), cid, episodeId)
}
