package com.example.piliplus.feature.player

import android.app.Notification
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.PlatformScheduler
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.scheduler.Scheduler
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.util.concurrent.Executors

internal fun offlinePlaybackTimeline(partCount: Int, partDurationsMs: List<Long>, durationMs: Long): PlaybackTimeline {
    val reliable = partCount == 1 || (0 until partCount).all { (partDurationsMs.getOrNull(it) ?: 0) > 0 }
    // Legacy multi-part requests lack segment lengths, so even part zero must not overwrite global progress.
    return PlaybackTimeline(partCount, partDurationsMs, if (reliable) durationMs else 0)
}

internal fun offlineStartPosition(timeline: PlaybackTimeline, savedPositionMs: Long?, selectedPartIndex: Int): PlaybackSeekPosition {
    if (savedPositionMs != null) {
        val duration = timeline.durationMs
        val resume = if (duration > 0 && savedPositionMs >= duration - 400) 0L else clampStartPosition(savedPositionMs, duration)
        timeline.seekPosition(resume)?.let { return it }
    }
    return PlaybackSeekPosition(selectedPartIndex.coerceIn(0, timeline.partCount - 1), 0)
}

internal fun completeOfflineParts(indexes: List<Int>, count: Int): Boolean =
    count > 0 && indexes.size == count && indexes.sorted().withIndex().all { (index, part) -> index == part }

internal fun offlinePageId(bvid: String, seasonId: Long?, groupId: String): String =
    seasonId?.takeIf { it > 0 }?.let { "ss$it" } ?: bvid.ifBlank { groupId }

internal fun offlineDownloadMetadata(source: PlaybackSource, quality: Int, audioQuality: Int, preferredCodecs: List<String>, part: Int, parts: Int, actualQuality: Int = quality): JsonObject = buildJsonObject {
    put("title", source.title + if (parts > 1) " · 分段${part + 1}/$parts" else "")
    put("baseTitle", source.title); put("parts", parts); put("durationMs", source.durationMs)
    put("bvid", source.bvid); put("cid", source.cid); put("cover", source.cover)
    put("quality", quality); put("group", source.downloadId); put("part", part)
    put("audioQuality", audioQuality); put("videoQuality", actualQuality)
    put("qualityName", source.qualityNames[actualQuality].orEmpty())
    put("preferredCodecs", JsonArray(preferredCodecs.map(::JsonPrimitive)))
    put("progressiveDurationsMs", JsonArray(if (source.video.isEmpty()) source.progressiveDurationsMs.map(::JsonPrimitive) else emptyList()))
    put("videoTitle", source.videoTitle); put("pageTitle", source.pageTitle); put("sortKey", source.sortKey)
    put("ownerName", source.ownerName); put("collectionTitle", source.collectionTitle); put("collectionCover", source.collectionCover)
    source.collectionId?.let { put("collectionId", it) }
    source.episodeId?.let { put("episodeId", it) }
    source.seasonId?.let { put("seasonId", it) }
}

@UnstableApi
data class OfflineDownload(
    val id: String, val title: String, val bvid: String, val cid: Long,
    val state: Int, val percent: Float, val bytes: Long, val totalBytes: Long,
    val failureReason: Int, val uri: Uri, val mimeType: String?,
    val groupId: String = id, val partIndex: Int = 0, val partCount: Int = 1,
    val groupTitle: String = title,
    val cover: String = "", val durationMs: Long = 0,
    val progressiveDurationsMs: List<Long> = emptyList(),
    val videoTitle: String = groupTitle, val pageTitle: String = groupTitle,
    val sortKey: Int = 0, val ownerName: String = "", val seasonId: Long? = null,
    val collectionId: Long? = null, val collectionTitle: String = "", val collectionCover: String = "",
    val videoQuality: Int? = null, val qualityName: String = "", val globallyPaused: Boolean = false,
) {
    val complete: Boolean get() = state == Download.STATE_COMPLETED
    val failed: Boolean get() = state == Download.STATE_FAILED
    val paused: Boolean get() = state == Download.STATE_STOPPED || globallyPaused &&
        (state == Download.STATE_QUEUED || state == Download.STATE_DOWNLOADING || state == Download.STATE_RESTARTING)
    val pageId: String get() = offlinePageId(bvid, seasonId, groupId)
    val mediaId: String get() = collectionId?.takeIf { it > 0 }?.let { "ugc$it" } ?: pageId
}

/** One process owns the cache and persistent Media3 download index, including service restarts. */
@UnstableApi
object OfflineDownloads {
    private var mediaCache: SimpleCache? = null
    private var streamingCache: SimpleCache? = null
    private var downloadManager: DownloadManager? = null
    private val mutableEntries = MutableStateFlow<List<OfflineDownload>>(emptyList())
    val entries: StateFlow<List<OfflineDownload>> = mutableEntries

    fun watchProgress(context: Context, cid: Long): Long? {
        if (cid <= 0) return null
        val preferences = context.applicationContext.getSharedPreferences("playback-progress", Context.MODE_PRIVATE)
        val key = cid.toString()
        return if (preferences.contains(key)) preferences.getLong(key, 0) else null
    }

    fun saveWatchProgress(context: Context, cid: Long, positionMs: Long) {
        if (cid > 0) context.applicationContext.getSharedPreferences("playback-progress", Context.MODE_PRIVATE)
            .edit().putLong(cid.toString(), positionMs).apply()
    }

    fun clearWatchProgress(context: Context, cid: Long) {
        if (cid > 0) context.applicationContext.getSharedPreferences("playback-progress", Context.MODE_PRIVATE)
            .edit().remove(cid.toString()).apply()
    }

    @Synchronized
    fun cache(context: Context): SimpleCache = mediaCache ?: SimpleCache(
        File(context.applicationContext.filesDir, "offline-media"), NoOpCacheEvictor(), StandaloneDatabaseProvider(context.applicationContext),
    ).also { mediaCache = it }

    @Synchronized
    internal fun streamCache(context: Context): SimpleCache = streamingCache ?: SimpleCache(
        File(context.applicationContext.cacheDir, "streaming-media"), LeastRecentlyUsedCacheEvictor(256L * 1024 * 1024), StandaloneDatabaseProvider(context.applicationContext),
    ).also { streamingCache = it }

    @Synchronized
    fun manager(context: Context): DownloadManager {
        downloadManager?.let { return it }
        val app = context.applicationContext
        val preferences = app.getSharedPreferences("download-transport", Context.MODE_PRIVATE)
        val httpFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(mapOf(
                "User-Agent" to preferences.getString("user-agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36").orEmpty(),
                "Referer" to preferences.getString("referer", "https://www.bilibili.com/").orEmpty(),
            )).setConnectTimeoutMs(15_000).setReadTimeoutMs(30_000)
        val manager = DownloadManager(app, StandaloneDatabaseProvider(app), cache(app), DefaultDataSource.Factory(app, httpFactory), Executors.newFixedThreadPool(3))
        manager.maxParallelDownloads = 2
        manager.minRetryCount = 3
        manager.setRequirements(Requirements(Requirements.NETWORK))
        downloadManager = manager
        manager.addListener(object : DownloadManager.Listener {
            override fun onInitialized(downloadManager: DownloadManager) { refresh(app) }
            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) { refresh(app) }
            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) { refresh(app) }
            override fun onDownloadsPausedChanged(downloadManager: DownloadManager, downloadsPaused: Boolean) { refresh(app) }
        })
        refresh(app)
        return manager
    }

    fun refresh(context: Context) {
        val manager = downloadManager ?: return
        val values = ArrayList<OfflineDownload>()
        manager.downloadIndex.getDownloads().use { cursor ->
            while (cursor.moveToNext()) {
                val download = cursor.download
                val metadata = runCatching { Json.parseToJsonElement(download.request.data.decodeToString()).jsonObject }.getOrDefault(buildJsonObject {})
                values += OfflineDownload(download.request.id, metadata.text("title", download.request.id), metadata.text("bvid"), metadata.number("cid"),
                    download.state, download.percentDownloaded, download.bytesDownloaded, download.contentLength, download.failureReason, download.request.uri, download.request.mimeType,
                    metadata.text("group", download.request.id), metadata.number("part").toInt(), metadata.number("parts", 1).toInt().coerceAtLeast(1),
                    metadata.text("baseTitle", metadata.text("title", download.request.id)),
                    metadata.text("cover"), metadata.number("durationMs"),
                    (metadata["progressiveDurationsMs"] as? JsonArray)?.map { (it as? JsonPrimitive)?.longOrNull ?: 0 }.orEmpty(),
                    videoTitle = metadata.text("videoTitle", metadata.text("baseTitle", download.request.id)),
                    pageTitle = metadata.text("pageTitle", metadata.text("baseTitle", metadata.text("title", download.request.id))),
                    sortKey = metadata.number("sortKey").toInt(), ownerName = metadata.text("ownerName"),
                    seasonId = metadata.number("seasonId").takeIf { it > 0 }, collectionId = metadata.number("collectionId").takeIf { it > 0 },
                    collectionTitle = metadata.text("collectionTitle"), collectionCover = metadata.text("collectionCover"),
                    videoQuality = metadata.number("videoQuality", metadata.number("quality")).toInt().takeIf { it > 0 },
                    qualityName = metadata.text("qualityName"), globallyPaused = manager.downloadsPaused)
            }
        }
        mutableEntries.value = values
    }

    internal suspend fun enqueue(context: Context, repository: BiliRepository, source: PlaybackSource, quality: Int, audioQuality: Int = 30280, preferredCodecs: List<String> = emptyList()) {
        val pending = withContext(Dispatchers.IO) { requests(context, repository, source, quality, audioQuality, preferredCodecs) }
        withContext(Dispatchers.Main.immediate) {
            manager(context)
            pending.forEach { DownloadService.sendAddDownload(context, BiliDownloadService::class.java, it, true) }
        }
    }

    private suspend fun requests(context: Context, repository: BiliRepository, source: PlaybackSource, quality: Int, audioQuality: Int, preferredCodecs: List<String>): List<DownloadRequest> {
        val (item, headers) = BiliMediaSources.mediaItem(context, repository, source, quality, audioQuality, preferredCodecs)
        context.getSharedPreferences("download-transport", Context.MODE_PRIVATE).edit()
            .putString("user-agent", headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value)
            .putString("referer", "https://www.bilibili.com/").apply()
        // Each legacy progressive part is downloaded; DASH has one request containing both audio and video.
        val urls = if (source.video.isEmpty()) source.progressive else listOf(item.localConfiguration!!.uri.toString())
        require(urls.isNotEmpty()) { "没有可下载地址" }
        return urls.mapIndexed { index, url ->
            val id = if (urls.size == 1) source.downloadId else "${source.downloadId}-part$index"
            val actualQuality = if (source.video.isEmpty()) source.videoQuality.takeIf { it > 0 } ?: quality else BiliMediaSources.videoTracks(source, quality, preferredCodecs).first().id
            val data = offlineDownloadMetadata(source, quality, audioQuality, preferredCodecs, index, urls.size, actualQuality)
            DownloadRequest.Builder(id, Uri.parse(url))
                .setMimeType(if (source.video.isEmpty()) MimeTypes.VIDEO_MP4 else MimeTypes.APPLICATION_MPD)
                .setData(data.toString().encodeToByteArray()).build()
        }
    }

    /** Refresh signed media URLs before retrying; other completed parts remain in the download index. */
    suspend fun retry(context: Context, repository: BiliRepository, id: String) {
        val activeManager = withContext(Dispatchers.Main.immediate) { manager(context) }
        val replacement = withContext(Dispatchers.IO) {
            val previous = requireNotNull(activeManager.downloadIndex.getDownload(id)) { "下载记录不存在" }
            val metadata = Json.parseToJsonElement(previous.request.data.decodeToString()).jsonObject
            val bvid = metadata.text("bvid")
            val cid = metadata.number("cid")
            val episodeId = metadata.number("episodeId").takeIf { it > 0 }
            require(cid > 0 && (bvid.isNotBlank() || episodeId != null)) { "下载记录缺少视频信息，请在播放器中重新添加下载" }
            val quality = metadata.number("quality", 80).toInt()
            val audioQuality = metadata.number("audioQuality", 30251).toInt()
            val codecs = (metadata["preferredCodecs"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val response = if (episodeId == null) repository.playUrl(bvid, cid, quality) else repository.pgcPlayUrl(episodeId, cid, quality)
            val source = PlaybackSource.parse(bvid, cid, metadata.text("baseTitle", metadata.text("title")),
                metadata.text("cover"), response, buildJsonObject {}, episodeId, metadata.number("seasonId").takeIf { it > 0 }).copy(
                videoTitle = metadata.text("videoTitle", metadata.text("baseTitle", metadata.text("title"))),
                pageTitle = metadata.text("pageTitle", metadata.text("baseTitle", metadata.text("title"))),
                sortKey = metadata.number("sortKey").toInt(), ownerName = metadata.text("ownerName"),
                collectionId = metadata.number("collectionId").takeIf { it > 0 },
                collectionTitle = metadata.text("collectionTitle"), collectionCover = metadata.text("collectionCover"),
            )
            requireNotNull(requests(context, repository, source, quality, audioQuality, codecs).firstOrNull { it.id == id }) {
                "播放地址的分段结构已变化，请在播放器中重新添加此视频"
            }
        }
        withContext(Dispatchers.Main.immediate) {
            if (activeManager.downloadsPaused) DownloadService.sendResumeDownloads(context, BiliDownloadService::class.java, true)
            DownloadService.sendAddDownload(context, BiliDownloadService::class.java, replacement, true)
        }
    }

    fun pause(context: Context, id: String) { DownloadService.sendSetStopReason(context, BiliDownloadService::class.java, id, 1, false) }
    fun resume(context: Context, id: String) {
        val manager = manager(context)
        if (manager.downloadsPaused) DownloadService.sendResumeDownloads(context, BiliDownloadService::class.java, true)
        val previous = manager.downloadIndex.getDownload(id)
        if (previous?.state == Download.STATE_FAILED) DownloadService.sendAddDownload(context, BiliDownloadService::class.java, previous.request, true)
        else DownloadService.sendSetStopReason(context, BiliDownloadService::class.java, id, Download.STOP_REASON_NONE, true)
    }
    fun remove(context: Context, id: String) { DownloadService.sendRemoveDownload(context, BiliDownloadService::class.java, id, false) }
    fun pauseAll(context: Context) { DownloadService.sendPauseDownloads(context, BiliDownloadService::class.java, false) }
    fun resumeAll(context: Context) { DownloadService.sendResumeDownloads(context, BiliDownloadService::class.java, true) }

    fun offlineFactory(context: Context): DefaultMediaSourceFactory {
        val dataSource = CacheDataSource.Factory().setCache(cache(context))
            .setUpstreamDataSourceFactory(null).setCacheWriteDataSinkFactory(null)
        return DefaultMediaSourceFactory(dataSource)
    }

    fun item(download: OfflineDownload): MediaItem {
        val extras = Bundle().apply {
            putString("bvid", download.bvid); putLong("cid", download.cid); putString("cover", download.cover)
        }
        return MediaItem.Builder().setMediaId(download.id).setUri(download.uri).setMimeType(download.mimeType)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(download.groupTitle).setExtras(extras).build()).build()
            .withPlaybackTimeline(offlinePlaybackTimeline(download.partCount, download.progressiveDurationsMs, download.durationMs), download.partIndex)
    }

    fun playlist(download: OfflineDownload): List<MediaItem> {
        val parts = entries.value.filter { it.groupId == download.groupId }.sortedBy(OfflineDownload::partIndex)
        require(completeOfflineParts(parts.map(OfflineDownload::partIndex), download.partCount) &&
            parts.all { it.complete && it.cid == download.cid && it.bvid == download.bvid && it.partCount == download.partCount }) { "此视频的全部分段尚未下载完成" }
        return parts.map(::item)
    }
}

@UnstableApi
class BiliDownloadService : DownloadService(7201, DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL, "piliplus-downloads", R.string.download_channel, 0) {
    private val notifications by lazy { DownloadNotificationHelper(this, "piliplus-downloads") }
    override fun getDownloadManager(): DownloadManager = OfflineDownloads.manager(this)
    override fun getScheduler(): Scheduler = PlatformScheduler(this, 7202)
    override fun getForegroundNotification(downloads: List<Download>, notMetRequirements: Int): Notification =
        notifications.buildProgressNotification(this, applicationInfo.icon, null, "PiliPlus 离线下载", downloads, notMetRequirements)
}
