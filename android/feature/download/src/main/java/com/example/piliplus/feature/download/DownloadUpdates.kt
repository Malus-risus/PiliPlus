package com.example.piliplus.feature.download

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.array
import com.example.piliplus.core.network.long
import com.example.piliplus.core.network.obj
import com.example.piliplus.core.network.string
import com.example.piliplus.feature.player.OfflineDownloads
import com.example.piliplus.feature.player.offlineClipMetadata
import com.example.piliplus.feature.tools.SponsorBlockClient
import com.example.piliplus.feature.tools.SponsorSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*

internal enum class DownloadUpdate(val label: String) {
    DANMAKU("更新弹幕"), SEGMENTS("更新片段"), SEASON("更新合集信息"), VOLUME("更新音量均衡"), PLAY_INFO("更新字幕、分段信息"),
}

internal fun seasonChanges(detail: JsonObject, bvid: String): JsonObject = buildJsonObject {
    val season = detail.obj("ugc_season")
    val owner = detail.obj("owner")
    val episodes = season.array("sections").filterIsInstance<JsonObject>()
        .flatMap { it.array("episodes").filterIsInstance<JsonObject>() }
    val index = episodes.indexOfFirst { it.string("bvid") == bvid }
    if (index >= 0 && season.long("id") > 0) {
        putJsonObject("season_info") {
            put("index", index)
            put("id", season.long("id"))
            put("title", season.string("title"))
            put("cover", season.string("cover"))
            put("mid", owner.long("mid"))
            put("uname", owner.string("name"))
        }
        put("avid", detail.long("aid"))
        put("owner_id", owner.long("mid"))
    }
}

internal fun segmentChanges(segments: List<SponsorSegment>): JsonObject = buildJsonObject {
    if (segments.isNotEmpty()) putJsonArray("segments") {
        for (segment in segments) addJsonObject {
            put("category", segment.category)
            put("actionType", segment.actionType)
            putJsonArray("segment") { add(segment.startMs); add(segment.endMs) }
            put("UUID", segment.uuid)
            put("votes", segment.votes)
            segment.cid?.let { put("cid", it) }
            segment.videoDurationMs?.let { put("videoDuration", it) }
        }
    }
}

@UnstableApi
internal suspend fun updateDownloads(
    groups: List<DownloadGroup>, action: DownloadUpdate, context: Context, repository: BiliRepository, sponsorServer: String,
): Boolean = coroutineScope {
    var success = true
    for (chunk in groups.chunked(10)) {
        val results = chunk.map { group ->
            async {
                val entry = group.first
                val episode = entry.episodeId
                val quality = entry.videoQuality ?: 80
                try {
                    when (action) {
                        DownloadUpdate.DANMAKU -> OfflineDownloads.updateSidecar(context, repository, entry, updateDanmaku = true)
                        DownloadUpdate.PLAY_INFO -> if (episode == null) {
                            val info = repository.playerInfo(entry.bvid, entry.cid)
                            OfflineDownloads.updateSidecar(context, repository, entry, playInfo = info)
                        }
                        DownloadUpdate.SEASON -> if (episode == null) {
                            val changes = seasonChanges(repository.video(entry.bvid), entry.bvid)
                            OfflineDownloads.updateSidecar(context, repository, entry, changes)
                        }
                        DownloadUpdate.SEGMENTS, DownloadUpdate.VOLUME -> {
                            val changes = when {
                                episode != null -> offlineClipMetadata(repository.pgcPlayUrl(
                                    episode, entry.cid, quality, bvid = entry.bvid, seasonId = entry.seasonId,
                                    pugv = entry.pugvAid != null, voiceBalance = true,
                                ))
                                action == DownloadUpdate.SEGMENTS -> segmentChanges(
                                    SponsorBlockClient(sponsorServer).getSkipSegments(entry.bvid, entry.cid),
                                )
                                else -> offlineClipMetadata(repository.playUrl(entry.bvid, entry.cid, quality, voiceBalance = true))
                            }
                            OfflineDownloads.updateSidecar(context, repository, entry, changes)
                        }
                    }
                    true
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { false }
            }
        }.awaitAll()
        if (false in results) success = false
    }
    success
}
