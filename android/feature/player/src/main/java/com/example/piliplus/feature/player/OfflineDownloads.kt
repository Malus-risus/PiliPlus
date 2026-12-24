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
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.asStateFlow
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
    source.pugvAid?.let { put("pugvAid", it) }
    source.seasonId?.let { put("seasonId", it) }
}

private fun File.regularFile() = Files.isRegularFile(toPath(), LinkOption.NOFOLLOW_LINKS)

internal fun offlineSidecarDirectory(root: File, id: String): File? {
    if (!Regex("""(?:BV[A-Za-z0-9]+|ep[0-9]+)-[1-9][0-9]*""").matches(id)) return null
    val directory = File(root, id)
    return directory.takeUnless { Files.isSymbolicLink(root.toPath()) || Files.isSymbolicLink(it.toPath()) }
}

internal fun offlineManifest(root: File, path: String, id: String, quality: Int): File? {
    if (offlineSidecarDirectory(root, id) == null || quality <= 0) return null
    val file = File(path)
    if (file.parentFile != root || Files.isSymbolicLink(root.toPath()) || !file.regularFile()) return null
    val prefix = "$id-$quality-"
    return file.takeIf { it.name.startsWith(prefix) && it.extension == "mpd" &&
        it.nameWithoutExtension.removePrefix(prefix).toLongOrNull() != null }
}

internal fun offlineProgressKey(cid: Long, completed: Boolean, remaining: Collection<Long>): String? =
    cid.takeIf { completed && it > 0 && it !in remaining }?.toString()

fun offlineClipMetadata(response: JsonObject): JsonObject = buildJsonObject {
    val data = response["video_info"] as? JsonObject ?: response
    (data["volume"] as? JsonObject)?.takeIf { it.isNotEmpty() }?.let { put("volume", it) }
    val clips = data.objects("clip_info_list").mapNotNull { clip ->
        val start = clip.decimal("start", Double.NaN)
        val end = clip.decimal("end", Double.NaN)
        if (!start.isFinite() || !end.isFinite() || start < 0 || end < start) return@mapNotNull null
        buildJsonObject {
            put("category", when (clip.text("clipType")) {
                "CLIP_TYPE_OP" -> "intro"
                "CLIP_TYPE_ED" -> "outro"
                else -> "sponsor"
            })
            putJsonArray("segment") { add((start * 1000).roundToLong()); add((end * 1000).roundToLong()) }
            put("UUID", "")
            data["timelength"]?.let { put("videoDuration", it) }
        }
    }
    if (clips.isNotEmpty()) put("segments", JsonArray(clips))
}

private fun offlineFileName(name: String): Boolean =
    name == "cover.jpg" || name == "danmaku.pb" || Regex("""subtitles/[1-9][0-9]*\.subtitle""").matches(name)

private fun File.writeOfflineFile(bytes: ByteArray) {
    val temp = File.createTempFile("offline-", ".tmp", parentFile)
    try {
        temp.writeBytes(bytes)
        Files.move(temp.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally { temp.delete() }
}

internal fun readOfflineSidecar(directory: File): JsonObject? {
    require(!Files.isSymbolicLink(directory.toPath()))
    val file = File(directory, "entry.json")
    if (!file.regularFile()) return null
    return Json.parseToJsonElement(file.readText()).jsonObject.takeIf { it.text("group") == directory.name && it.text("format") == "piliplus-media3-v1" }
}

internal fun saveOfflineSidecar(directory: File, changes: JsonObject, files: Map<String, ByteArray> = emptyMap()) {
    val entry = File(directory, "entry.json")
    val previous = readOfflineSidecar(directory)
    if (previous == null) {
        check(directory.mkdir() || directory.list()?.isEmpty() == true) { "缓存目录已被占用" }
    }
    val owned = previous?.get("files") as? JsonArray
    val names = owned?.map { it.jsonPrimitive.content }.orEmpty().toSet()
    val targets = files.keys.associateWith { name ->
        require(offlineFileName(name))
        val target = File(directory, name)
        require(!Files.isSymbolicLink(target.parentFile!!.toPath()))
        check(!target.exists() || name in names && target.regularFile()) { "缓存文件已被占用" }
        target
    }
    val next = buildJsonObject {
        previous?.forEach { (key, value) -> put(key, value) }
        changes.forEach { (key, value) -> put(key, value) }
        put("format", "piliplus-media3-v1")
        put("group", directory.name)
        put("files", JsonArray((names + files.keys).map(::JsonPrimitive)))
    }
    for ((name, target) in targets) {
        target.parentFile!!.mkdirs()
        target.writeOfflineFile(files.getValue(name))
    }
    entry.writeOfflineFile(next.toString().encodeToByteArray())
}

internal fun deleteOfflineSidecar(directory: File) {
    val entry = readOfflineSidecar(directory) ?: return
    val subtitles = File(directory, "subtitles")
    val files = (entry["files"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.filter(::offlineFileName)
    for (name in files) {
        if (name.startsWith("subtitles/") && Files.isSymbolicLink(subtitles.toPath())) continue
        val file = File(directory, name)
        if (file.regularFile()) check(file.delete()) { "无法删除缓存文件" }
    }
    check(File(directory, "entry.json").delete()) { "无法删除缓存信息" }
    if (files.any { it.startsWith("subtitles/") } && Files.isDirectory(subtitles.toPath(), LinkOption.NOFOLLOW_LINKS)) subtitles.delete()
    directory.delete()
}

@UnstableApi
data class OfflineDownload(
    val id: String, val title: String, val bvid: String, val cid: Long,
    val state: Int, val percent: Float, val bytes: Long, val totalBytes: Long,
    val failureReason: Int, val uri: Uri? = null, val mimeType: String? = null,
    val groupId: String = id, val partIndex: Int = 0, val partCount: Int = 1,
    val groupTitle: String = title,
    val cover: String = "", val durationMs: Long = 0,
    val progressiveDurationsMs: List<Long> = emptyList(),
    val videoTitle: String = groupTitle, val pageTitle: String = groupTitle,
    val sortKey: Int = 0, val ownerName: String = "", val seasonId: Long? = null,
    val collectionId: Long? = null, val collectionTitle: String = "", val collectionCover: String = "",
    val videoQuality: Int? = null, val qualityName: String = "", val globallyPaused: Boolean = false,
    val episodeId: Long? = null, val pugvAid: Long? = null, val startTimeMs: Long = 0, val updateTimeMs: Long = 0,
    val localCover: String? = null, val entryPath: String? = null, val sidecar: JsonObject = JsonObject(emptyMap()),
) {
    fun sameRequest(other: OfflineDownload): Boolean = id == other.id && groupId == other.groupId && uri == other.uri &&
        startTimeMs == other.startTimeMs && cid == other.cid && bvid == other.bvid && partCount == other.partCount &&
        partIndex == other.partIndex && episodeId == other.episodeId && pugvAid == other.pugvAid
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
    val entries: StateFlow<List<OfflineDownload>> = mutableEntries.asStateFlow()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableError = MutableStateFlow<String?>(null)
    val storageError = mutableError.asStateFlow()
    fun clearStorageError() { mutableError.value = null }

    private val anonymous by lazy { BiliApiClient() }
    private val sidecars = mutableMapOf<String, JsonObject>()
    private val removingCompleted = mutableMapOf<String, Long>()
    private fun directory(context: Context, id: String) = offlineSidecarDirectory(File(context.filesDir, "offline-sidecars"), id)

    private fun sidecar(context: Context, id: String): JsonObject = sidecars.getOrPut(id) {
        try { directory(context, id)?.let(::readOfflineSidecar) ?: JsonObject(emptyMap()) }
        catch (_: Exception) { JsonObject(emptyMap()) }
    }

    private suspend fun downloadSubtitles(info: JsonObject, files: MutableMap<String, ByteArray>): JsonObject {
        val tracks = info.obj("subtitle").objects("subtitles").map { track ->
            val id = track.number("id")
            require(id > 0)
            val bytes = downloadAsset(track.text("subtitle_url"))
            require(Json.parseToJsonElement(bytes.decodeToString()).jsonObject["body"] is JsonArray)
            files["subtitles/$id.subtitle"] = bytes
            buildJsonObject {
                put("id", id)
                put("lan", track.text("lan"))
                put("type", track.number("type"))
                put("lan_doc", track.text("lan_doc") + if (track.number("type") == 1L) "（AI）" else "")
            }
        }
        return buildJsonObject {
            info["view_points"]?.takeIf { it is JsonArray && it.isNotEmpty() }?.let { put("view_points", it) }
            if (tracks.isNotEmpty()) put("subtitles", JsonArray(tracks))
        }
    }

    private suspend fun downloadAsset(url: String): ByteArray {
        val uri = URI(https(url))
        require(uri.scheme == "https" && uri.userInfo == null && uri.host?.let {
            it.endsWith(".hdslb.com") || it.endsWith(".bilibili.com") || it.endsWith(".bilivideo.com")
        } == true)
        return anonymous.raw(uri.toString()).also { require(it.isNotEmpty()) }
    }

    private suspend fun danmaku(repository: BiliRepository, cid: Long, durationMs: Long): ByteArray {
        require(cid > 0 && durationMs > 0) { "获取弹幕失败" }
        val bytes = ByteArrayOutputStream()
        val segments = (durationMs - 1) / 360_000 + 1
        for (index in 1L..segments) {
            val part = repository.api.raw("https://api.bilibili.com/x/v2/dm/web/seg.so",
                mapOf("type" to 1, "oid" to cid, "segment_index" to index))
            DanmakuCodec.protobuf(part)
            bytes.write(part)
        }
        return bytes.toByteArray()
    }

    @Synchronized
    private fun saveSidecar(context: Context, id: String, data: JsonObject, files: Map<String, ByteArray>) {
        val dir = requireNotNull(directory(context, id)) { "无效的缓存路径" }
        dir.parentFile!!.mkdirs()
        val old = readOfflineSidecar(dir)
        require(old == null || old.number("cid") == data.number("cid") && old.text("bvid") == data.text("bvid"))
        saveOfflineSidecar(dir, data, files)
        sidecars.remove(id)
    }

    suspend fun updateSidecar(
        context: Context, repository: BiliRepository, entry: OfflineDownload,
        changes: JsonObject = JsonObject(emptyMap()), playInfo: JsonObject? = null, updateDanmaku: Boolean = false,
    ) = withContext(Dispatchers.IO) {
        val files = mutableMapOf<String, ByteArray>()
        if (updateDanmaku) files["danmaku.pb"] = danmaku(repository, entry.cid, entry.durationMs)
        val data = if (playInfo == null) changes else JsonObject(changes + downloadSubtitles(playInfo, files))
        synchronized(this@OfflineDownloads) {
            check(entries.value.any { it.sameRequest(entry) && it.state != Download.STATE_REMOVING }) { "下载记录不存在" }
            if (data.isNotEmpty() || files.isNotEmpty()) {
                val identity = mapOf("cid" to JsonPrimitive(entry.cid), "bvid" to JsonPrimitive(entry.bvid))
                saveSidecar(context, entry.groupId, JsonObject(data + identity), files)
            }
        }
    }

    private suspend fun prepareSidecar(
        context: Context, repository: BiliRepository, source: PlaybackSource, playInfo: JsonObject?, playUrl: JsonObject?,
    ) {
        val files = mutableMapOf<String, ByteArray>()
        val changes = buildJsonObject {
            put("cid", source.cid)
            put("bvid", source.bvid)
            playUrl?.let { offlineClipMetadata(it).forEach { (key, value) -> put(key, value) } }
        }
        if (source.cover.isNotBlank()) {
            try { files["cover.jpg"] = downloadAsset(source.cover) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Network cover remains available. */ }
        }
        if (source.durationMs > 0) {
            try { files["danmaku.pb"] = danmaku(repository, source.cid, source.durationMs) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { throw IllegalStateException("获取弹幕失败", failure) }
        }
        val info = if (playInfo == null) null else try { downloadSubtitles(playInfo, files) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
        saveSidecar(context, source.downloadId, if (info == null) changes else JsonObject(changes + info), files)
    }

    @Synchronized
    fun removeGroup(context: Context, expected: List<OfflineDownload>) {
        val first = expected.first()
        refresh(context)
        val current = entries.value.filter { it.groupId == first.groupId }
        check(current.size == expected.size && current.all { part ->
            part.cid == first.cid && part.bvid == first.bvid && part.state != Download.STATE_REMOVING &&
                expected.any { it.sameRequest(part) && it.complete == part.complete }
        }) { "下载记录已变化，请重新选择" }
        val completed = current.all { it.complete } && completeOfflineParts(current.map { it.partIndex }, first.partCount)
        for (part in current) {
            remove(context, part.id)
            if (completed) removingCompleted[part.id] = part.cid
        }
    }

    @Synchronized
    private fun onRemoved(context: Context, download: Download) {
        val request = download.request
        val completedCid = removingCompleted.remove(request.id)
        val metadata = runCatching { Json.parseToJsonElement(request.data.decodeToString()).jsonObject }.getOrNull() ?: return
        val group = metadata.text("group", request.id)
        val cid = metadata.number("cid")
        val remaining = entries.value
        if (remaining.any { it.id == request.id || it.groupId == group }) return
        if (offlineProgressKey(cid, completedCid == cid, remaining.map { it.cid }) != null) clearWatchProgress(context, cid)
        if (request.id == group && request.mimeType == MimeTypes.APPLICATION_MPD && request.uri.scheme == "file" &&
            request.uri.authority.isNullOrEmpty() && remaining.none { it.uri?.path == request.uri.path }) {
            val root = File(context.filesDir, "playback-manifests")
            offlineManifest(root, request.uri.path.orEmpty(), group, metadata.number("quality").toInt())?.let {
                check(it.delete()) { "无法删除缓存清单" }
            }
        }
        sidecars.remove(group)
        val dir = directory(context, group) ?: return
        if (readOfflineSidecar(dir)?.number("cid") == cid) deleteOfflineSidecar(dir)
    }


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
        manager.maxParallelDownloads = 1
        manager.minRetryCount = 3
        manager.setRequirements(Requirements(Requirements.NETWORK))
        downloadManager = manager
        manager.addListener(object : DownloadManager.Listener {
            private fun reload(removed: Download? = null) {
                io.launch {
                    try {
                        refresh(app)
                        if (removed != null) onRemoved(app, removed)
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { mutableError.value = if (removed == null) "无法读取下载" else "无法清理缓存" }
                }
            }
            override fun onInitialized(downloadManager: DownloadManager) = reload()
            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) = reload()
            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) = reload(download)
            override fun onDownloadsPausedChanged(downloadManager: DownloadManager, downloadsPaused: Boolean) = reload()
        })
        return manager
    }

    @Synchronized
    fun refresh(context: Context) {
        val manager = downloadManager ?: return
        val values = ArrayList<OfflineDownload>()
        manager.downloadIndex.getDownloads().use { cursor ->
            while (cursor.moveToNext()) {
                val download = cursor.download
                val metadata = runCatching { Json.parseToJsonElement(download.request.data.decodeToString()).jsonObject }.getOrDefault(buildJsonObject {})
                val group = metadata.text("group").ifBlank { download.request.id }
                val dir = directory(context, group)
                val extra = sidecar(context, group).takeIf { it.number("cid") == metadata.number("cid") } ?: JsonObject(emptyMap())
                val collection = extra.obj("season_info")
                values += OfflineDownload(download.request.id, metadata.text("title", download.request.id), metadata.text("bvid"), metadata.number("cid"),
                    download.state, download.percentDownloaded, download.bytesDownloaded, download.contentLength, download.failureReason, download.request.uri, download.request.mimeType,
                    group, metadata.number("part").toInt(), metadata.number("parts", 1).toInt().coerceAtLeast(1),
                    metadata.text("baseTitle", metadata.text("title", download.request.id)),
                    metadata.text("cover"), metadata.number("durationMs"),
                    (metadata["progressiveDurationsMs"] as? JsonArray)?.map { (it as? JsonPrimitive)?.longOrNull ?: 0 }.orEmpty(),
                    videoTitle = metadata.text("videoTitle", metadata.text("baseTitle", metadata.text("title", download.request.id))),
                    pageTitle = metadata.text("pageTitle", metadata.text("baseTitle", metadata.text("title", download.request.id))),
                    sortKey = metadata.number("sortKey").toInt(), ownerName = metadata.text("ownerName"),
                    seasonId = metadata.number("seasonId").takeIf { it > 0 }, collectionId = collection.number("id", metadata.number("collectionId")).takeIf { it > 0 },
                    collectionTitle = collection.text("title", metadata.text("collectionTitle")), collectionCover = collection.text("cover", metadata.text("collectionCover")),
                    videoQuality = metadata.number("videoQuality", metadata.number("quality")).toInt().takeIf { it > 0 },
                    qualityName = metadata.text("qualityName"), globallyPaused = manager.downloadsPaused,
                    episodeId = metadata.number("episodeId").takeIf { it > 0 }, pugvAid = metadata.number("pugvAid").takeIf { it > 0 },
                    startTimeMs = download.startTimeMs, updateTimeMs = download.updateTimeMs,
                    localCover = dir?.let { File(it, "cover.jpg") }?.takeIf { it.regularFile() && extra.isNotEmpty() }?.absolutePath,
                    entryPath = dir?.takeIf { extra.isNotEmpty() }?.absolutePath, sidecar = extra)
            }
        }
        mutableEntries.value = values
    }

    internal suspend fun enqueue(context: Context, repository: BiliRepository, source: PlaybackSource, quality: Int, audioQuality: Int = 30280, preferredCodecs: List<String> = emptyList(),
        playInfo: JsonObject? = null, playUrl: JsonObject? = null,
    ) {
        val activeManager = withContext(Dispatchers.Main.immediate) { manager(context) }
        val pending = withContext(Dispatchers.IO) {
            require(source.cid > 0 && directory(context, source.downloadId) != null) { "下载记录缺少视频信息" }
            refresh(context)
            if (entries.value.any { it.cid == source.cid }) return@withContext emptyList()
            prepareSidecar(context, repository, source, playInfo, playUrl)
            requests(context, repository, source, quality, audioQuality, preferredCodecs)
        }
        withContext(Dispatchers.Main.immediate) {
            if (pending.isNotEmpty() && activeManager.downloadsPaused) DownloadService.sendResumeDownloads(context, BiliDownloadService::class.java, true)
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
            val seasonId = metadata.number("seasonId").takeIf { it > 0 }
            val pugvAid = metadata.number("pugvAid").takeIf { it > 0 }
            val response = if (episodeId == null) repository.playUrl(bvid, cid, quality, voiceBalance = true)
                else repository.pgcPlayUrl(episodeId, cid, quality, bvid = bvid, seasonId = seasonId, pugv = pugvAid != null, voiceBalance = true)
            val source = PlaybackSource.parse(bvid, cid, metadata.text("baseTitle", metadata.text("title")),
                metadata.text("cover"), response, buildJsonObject {}, episodeId, seasonId).copy(
                pugvAid = pugvAid,
                videoTitle = metadata.text("videoTitle", metadata.text("baseTitle", metadata.text("title"))),
                pageTitle = metadata.text("pageTitle", metadata.text("baseTitle", metadata.text("title"))),
                sortKey = metadata.number("sortKey").toInt(), ownerName = metadata.text("ownerName"),
                collectionId = metadata.number("collectionId").takeIf { it > 0 },
                collectionTitle = metadata.text("collectionTitle"), collectionCover = metadata.text("collectionCover"),
            )
            val partCount = if (source.video.isEmpty()) source.progressive.size else 1
            require(partCount.toLong() == metadata.number("parts", 1)) { "播放地址的分段结构已变化，请在播放器中重新添加此视频" }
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
        return MediaItem.Builder().setMediaId(download.id).setUri(download.uri ?: Uri.EMPTY).setMimeType(download.mimeType)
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
