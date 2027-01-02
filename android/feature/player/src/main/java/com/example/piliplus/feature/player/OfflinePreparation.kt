package com.example.piliplus.feature.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import com.example.piliplus.core.network.BiliRepository
import java.io.File
import kotlinx.serialization.json.*

@UnstableApi
enum class PreparationStatus(val label: String, val state: Int) {
    WAITING("等待中", Download.STATE_QUEUED),
    DANMAKU("获取弹幕", Download.STATE_DOWNLOADING),
    URL("获取播放地址", Download.STATE_DOWNLOADING),
    FAILED_DANMAKU("获取弹幕失败", Download.STATE_FAILED),
    FAILED_URL("获取播放地址失败", Download.STATE_FAILED),
    PAUSED("暂停中", Download.STATE_STOPPED),
    SUBMITTED("等待中", Download.STATE_QUEUED),
    CANCELLING("正在删除", Download.STATE_REMOVING),
}

// Persist the selection, never the signed URL or a transient error. Flutter reopens unfinished entries as waiting.
internal fun preparationData(
    selection: PlaybackSource, quality: Int, audioQuality: Int, codecs: List<String>, cachePlayInfo: Boolean, created: Long,
): JsonObject = buildJsonObject {
    put("bvid", selection.bvid)
    put("cid", selection.cid)
    put("totalTimeMilli", selection.durationMs)
    putJsonObject("preparation") {
        offlineDownloadMetadata(selection, quality, audioQuality, codecs, 0, 1).forEach { (key, value) -> put(key, value) }
        put("cachePlayInfo", cachePlayInfo)
        put("created", created)
    }
}

@UnstableApi
internal fun readPreparation(directory: File): OfflineDownload? {
    val data = readOfflineSidecar(directory) ?: return null
    val selection = data["preparation"] as? JsonObject ?: return null
    val bvid = selection.text("bvid")
    val cid = selection.number("cid")
    val created = selection.number("created")
    require(cid > 0 && bvid.isNotBlank() && directory.name == "$bvid-$cid" && selection.text("group") == directory.name)
    require(cid == data.number("cid") && bvid == data.text("bvid") && created > 0)
    require(selection.number("quality") > 0 && selection.number("audioQuality") > 0)
    val episode = selection.number("episodeId").takeIf { it > 0 }
    val aid = selection.number("pugvAid").takeIf { it > 0 }
    require(("episodeId" !in selection || episode != null) && ("pugvAid" !in selection || aid != null && episode != null))
    val status = if (data["preparationCancelled"] == JsonPrimitive(true)) PreparationStatus.CANCELLING else PreparationStatus.WAITING
    return OfflineDownload(
        directory.name, selection.text("title"), bvid, cid, status.state, 0f, 0, -1, Download.FAILURE_REASON_NONE,
        cover = selection.text("cover"), durationMs = data.number("totalTimeMilli"),
        videoTitle = selection.text("videoTitle"), pageTitle = selection.text("pageTitle"),
        sortKey = selection.number("sortKey").toInt(), ownerName = selection.text("ownerName"),
        seasonId = selection.number("seasonId").takeIf { it > 0 },
        collectionId = selection.number("collectionId").takeIf { it > 0 },
        collectionTitle = selection.text("collectionTitle"), collectionCover = selection.text("collectionCover"),
        videoQuality = selection.number("quality").toInt(), episodeId = episode, pugvAid = aid,
        startTimeMs = created, updateTimeMs = created, entryPath = directory.absolutePath, sidecar = data,
        preparationStatus = status,
    )
}

internal suspend fun BiliRepository.downloadUrl(metadata: JsonObject): JsonObject {
    val bvid = metadata.text("bvid")
    val cid = metadata.number("cid")
    val episode = metadata.number("episodeId").takeIf { it > 0 }
    val quality = metadata.number("quality", 80).toInt()
    require(cid > 0 && (bvid.isNotBlank() || episode != null)) { "下载记录缺少视频信息，请在播放器中重新添加下载" }
    return if (episode == null) playUrl(bvid, cid, quality, voiceBalance = true)
    else pgcPlayUrl(episode, cid, quality, bvid = bvid, seasonId = metadata.number("seasonId").takeIf { it > 0 },
        pugv = metadata.number("pugvAid") > 0, voiceBalance = true)
}

internal fun downloadSource(metadata: JsonObject, response: JsonObject): PlaybackSource {
    val title = metadata.text("baseTitle", metadata.text("title"))
    return PlaybackSource.parse(metadata.text("bvid"), metadata.number("cid"), title, metadata.text("cover"),
        response, buildJsonObject {}, metadata.number("episodeId").takeIf { it > 0 }, metadata.number("seasonId").takeIf { it > 0 }).copy(
        pugvAid = metadata.number("pugvAid").takeIf { it > 0 },
        videoTitle = metadata.text("videoTitle", title), pageTitle = metadata.text("pageTitle", title),
        sortKey = metadata.number("sortKey").toInt(), ownerName = metadata.text("ownerName"),
        collectionId = metadata.number("collectionId").takeIf { it > 0 },
        collectionTitle = metadata.text("collectionTitle"), collectionCover = metadata.text("collectionCover"),
    )
}
