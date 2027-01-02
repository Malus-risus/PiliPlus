package com.example.piliplus.feature.player

import kotlinx.serialization.json.*

internal fun JsonObject.text(key: String, fallback: String = ""): String = (get(key) as? JsonPrimitive)?.contentOrNull ?: fallback
internal fun JsonObject.number(key: String, fallback: Long = 0): Long = (get(key) as? JsonPrimitive)?.longOrNull ?: fallback
internal fun JsonObject.decimal(key: String, fallback: Double = 0.0): Double = (get(key) as? JsonPrimitive)?.doubleOrNull ?: fallback
internal fun JsonObject.obj(key: String): JsonObject = get(key) as? JsonObject ?: buildJsonObject {}
internal fun JsonObject.objects(key: String): List<JsonObject> = (get(key) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
internal fun https(url: String): String = when { url.startsWith("//") -> "https:$url"; url.startsWith("http://") -> "https://" + url.removePrefix("http://"); else -> url }

internal fun videoReplyTarget(
    source: PlaybackSource?, aid: Long?, activeEpisodeId: Long?, activeBvid: String, selectedCid: Long,
): Pair<Long, Int>? {
    if (source == null || selectedCid > 0 && source.cid != selectedCid ||
        activeEpisodeId != null && source.episodeId != activeEpisodeId ||
        activeEpisodeId == null && activeBvid.isNotBlank() && source.bvid != activeBvid
    ) return null
    if (source.pugvAid != null) return source.episodeId?.takeIf { it > 0 }?.let { it to 33 }
    return aid?.takeIf { it > 0 }?.let { it to 1 }
}

data class PlaybackPosition(val bvid: String, val cid: Long, val positionMs: Long, val durationMs: Long, val title: String, val cover: String)

interface PlaybackProgressStore {
    fun bind(): PlaybackProgressStore = this
    suspend fun read(bvid: String, cid: Long): Long?
    suspend fun write(progress: PlaybackPosition)
}

internal data class DashTrack(
    val id: Int, val url: String, val backups: List<String>, val mime: String,
    val codecs: String, val bandwidth: Long, val width: Int, val height: Int,
    val frameRate: String, val initialization: String, val indexRange: String,
) {
    val urls: List<String> get() = (listOf(url) + backups).filter(String::isNotBlank).distinct()
    companion object {
        fun parse(value: JsonObject): DashTrack {
            val segment = (value["segment_base"] ?: value["SegmentBase"]) as? JsonObject ?: buildJsonObject {}
            return DashTrack(
                id = value.number("id").toInt(),
                url = https(value.text("base_url", value.text("baseUrl"))),
                backups = ((value["backup_url"] ?: value["backupUrl"]) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(::https) }.orEmpty(),
                mime = value.text("mime_type", value.text("mimeType", "video/mp4")),
                codecs = value.text("codecs"), bandwidth = value.number("bandwidth", 1),
                width = value.number("width").toInt(), height = value.number("height").toInt(),
                frameRate = value.text("frame_rate", value.text("frameRate", "30")),
                initialization = segment.text("initialization", segment.text("Initialization")),
                indexRange = segment.text("index_range", segment.text("indexRange")),
            )
        }
    }
}

internal data class SubtitleTrack(val name: String, val language: String, val url: String)
internal data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)
data class Danmaku(
    val id: Long, val timeMs: Long, val mode: Int, val color: Int, val text: String,
    val fontSize: Int = 25, val weight: Int = 0, val midHash: String = "",
    val isSelf: Boolean = false, val count: Int = 1,
)

internal data class PlaybackSource(
    val bvid: String, val cid: Long, val episodeId: Long? = null, val title: String,
    val cover: String = "", val durationMs: Long, val video: List<DashTrack>, val audio: List<DashTrack>,
    val progressive: List<String> = emptyList(), val qualityNames: Map<Int, String> = emptyMap(),
    val subtitles: List<SubtitleTrack> = emptyList(), val serverPositionMs: Long = 0,
    val seasonId: Long? = null,
    val progressiveDurationsMs: List<Long> = emptyList(),
    val videoTitle: String = title,
    val pageTitle: String = title,
    val sortKey: Int = 0,
    val ownerName: String = "",
    val collectionId: Long? = null,
    val collectionTitle: String = "",
    val collectionCover: String = "",
    val videoQuality: Int = 0,
    val pugvAid: Long? = null,
) {
    val downloadId: String get() = "${bvid.ifBlank { "ep$episodeId" }}-$cid"
    companion object {
        fun parse(bvid: String, cid: Long, title: String, cover: String, response: JsonObject, info: JsonObject, episodeId: Long? = null, seasonId: Long? = null): PlaybackSource {
            val data = if (response["video_info"] is JsonObject) response.obj("video_info") else response
            val dash = data.obj("dash")
            val qualityCodes = data["accept_quality"] as? JsonArray
            val qualityLabels = data["accept_description"] as? JsonArray
            val qualities = qualityCodes?.mapIndexedNotNull { i, e -> (e as? JsonPrimitive)?.intOrNull?.let { it to ((qualityLabels?.getOrNull(i) as? JsonPrimitive)?.contentOrNull ?: it.toString()) } }?.toMap().orEmpty()
            val subtitles = info.obj("subtitle").objects("subtitles").map { SubtitleTrack(it.text("lan_doc", it.text("lan")), it.text("lan"), https(it.text("subtitle_url"))) }.filter { it.url.isNotBlank() }
            val progressiveParts = data.objects("durl").filter { it.text("url").isNotBlank() }
            val progressiveDurations = progressiveParts.map { it.number("length").coerceAtLeast(0) }
            val declaredDuration = data.number("timelength").takeIf { it > 0 } ?: (dash.decimal("duration") * 1000).toLong()
            val duration = PlaybackTimeline(progressiveParts.size.coerceAtLeast(1), progressiveDurations, declaredDuration).durationMs
            return PlaybackSource(
                bvid = bvid, cid = cid, episodeId = episodeId, seasonId = seasonId, title = title, cover = cover,
                durationMs = duration,
                video = dash.objects("video").map(DashTrack::parse).filter { it.url.isNotBlank() },
                audio = (dash.objects("audio") + dash.obj("dolby").objects("audio") + listOfNotNull(dash.obj("flac")["audio"] as? JsonObject)).map(DashTrack::parse).filter { it.url.isNotBlank() },
                progressive = progressiveParts.map { https(it.text("url")) },
                progressiveDurationsMs = progressiveDurations,
                qualityNames = qualities, subtitles = subtitles, videoQuality = data.number("quality").toInt(),
                serverPositionMs = data.number("last_play_time",
                    if (info.number("last_play_cid") == cid) info.number("last_play_time") else 0).coerceAtLeast(0),
            )
        }
    }
}
