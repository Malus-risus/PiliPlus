package com.example.piliplus.feature.player

import android.app.Notification
import android.content.Context
import android.content.Intent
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
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.scheduler.PlatformScheduler
import androidx.media3.exoplayer.scheduler.Requirements
import androidx.media3.exoplayer.scheduler.Scheduler
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.piliplus.core.data.OfflinePlaybackProgress
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.util.UUID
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

internal fun saveOfflineSidecar(
    directory: File, changes: JsonObject, files: Map<String, ByteArray> = emptyMap(),
    publishEntry: (File, ByteArray) -> Unit = File::writeOfflineFile,
) {
    val entry = File(directory, "entry.json")
    val previous = readOfflineSidecar(directory)
    if (previous == null && Files.exists(directory.toPath(), LinkOption.NOFOLLOW_LINKS)) {
        check(directory.list()?.isEmpty() == true) { "缓存目录已被占用" }
    }
    val owned = previous?.get("files") as? JsonArray
    val names = owned?.map { it.jsonPrimitive.content }.orEmpty().toSet()
    val targets = files.keys.associateWith { name ->
        require(offlineFileName(name))
        val target = File(directory, name)
        require(!Files.isSymbolicLink(target.parentFile!!.toPath()))
        check(!Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS) || name in names && target.regularFile()) { "缓存文件已被占用" }
        target
    }
    val next = buildJsonObject {
        previous?.forEach { (key, value) -> put(key, value) }
        changes.forEach { (key, value) -> put(key, value) }
        put("format", "piliplus-media3-v1")
        put("group", directory.name)
        put("files", JsonArray((names + files.keys).map(::JsonPrimitive)))
    }
    val createdDirectories = mutableListOf<File>()
    val publishedUnregistered = mutableListOf<File>()
    val replacedOwned = mutableMapOf<File, ByteArray>()
    try {
        if (directory.mkdir()) createdDirectories += directory
        for ((name, target) in targets) {
            val parent = target.parentFile!!
            if (parent != directory && parent.mkdir()) createdDirectories += parent
            if (name in names && target.regularFile()) replacedOwned[target] = target.readBytes()
            target.writeOfflineFile(files.getValue(name))
            if (name !in names) publishedUnregistered += target
        }
        // A file-only replacement must not report failure after replacing the owned bytes.
        if (next != previous) publishEntry(entry, next.toString().encodeToByteArray())
    } catch (failure: Exception) {
        for ((file, bytes) in replacedOwned) {
            try { file.writeOfflineFile(bytes) }
            catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
        }
        // An unregistered file would prevent a retry from claiming its own output.
        for (file in publishedUnregistered.asReversed() + createdDirectories.asReversed()) {
            try { Files.deleteIfExists(file.toPath()) }
            catch (cleanup: Exception) { failure.addSuppressed(cleanup) }
        }
        throw failure
    }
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
    val preparationStatus: PreparationStatus? = null,
    internal val progressiveCacheKey: String? = null,
    internal val stopReason: Int = Download.STOP_REASON_NONE,
    internal val queuedAtMs: Long = startTimeMs,
) {
    val pendingPreparation: Boolean get() = preparationStatus != null
    internal fun sameSelection(other: OfflineDownload): Boolean = groupId == other.groupId && cid == other.cid && bvid == other.bvid &&
        seasonId == other.seasonId && episodeId == other.episodeId && pugvAid == other.pugvAid
    fun sameRequest(other: OfflineDownload): Boolean = id == other.id && groupId == other.groupId && uri == other.uri &&
        startTimeMs == other.startTimeMs && cid == other.cid && bvid == other.bvid && partCount == other.partCount &&
        partIndex == other.partIndex && episodeId == other.episodeId && pugvAid == other.pugvAid &&
        pendingPreparation == other.pendingPreparation
    val complete: Boolean get() = state == Download.STATE_COMPLETED
    fun isCompleteGroup(parts: List<OfflineDownload>): Boolean =
        completeOfflineParts(parts.map(OfflineDownload::partIndex), partCount) &&
            parts.all { it.complete && it.cid == cid && it.bvid == bvid && it.partCount == partCount && it.groupId == groupId }

    val failed: Boolean get() = state == Download.STATE_FAILED
    internal fun sameFailure(previous: OfflineDownload) = failed && previous.failed &&
        updateTimeMs == previous.updateTimeMs && sameRequest(previous)
    val paused: Boolean get() = state == Download.STATE_STOPPED || globallyPaused &&
        (state == Download.STATE_QUEUED || state == Download.STATE_DOWNLOADING || state == Download.STATE_RESTARTING)
    val pageId: String get() = offlinePageId(bvid, seasonId, groupId)
    val mediaId: String get() = collectionId?.takeIf { it > 0 }?.let { "ugc$it" } ?: pageId
}

/** One process owns the cache and persistent Media3 download index, including service restarts. */
@UnstableApi
object OfflineDownloads {
    private const val USER_PAUSE = 1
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
    private var indexedEntries: List<OfflineDownload> = emptyList()
    private val pending = linkedMapOf<String, OfflineDownload>()
    private val cancellationCommands = mutableSetOf<String>()
    private val retries = mutableMapOf<String, Job>()
    private class Replacement(val previous: OfflineDownload, var ticket: String? = UUID.randomUUID().toString())
    private val replacingFailures = mutableMapOf<String, Replacement>()
    private var queueRetry: Job? = null
    private val advanceAfterRemoval = mutableSetOf<String>()
    private var removingBatch = false
    private var completedDuringBatch = false
    private val cancellingPreparations = mutableMapOf<String, Job>()
    private var pendingLoaded = false
    private var preparation: Job? = null
    private var activeId: String? = null
    private class QueueSources(val repository: BiliRepository, val danmaku: VideoDanmakuRepository)
    private var queueSources: QueueSources? = null
    private fun directory(context: Context, id: String) = offlineSidecarDirectory(File(context.filesDir, "offline-sidecars"), id)

    internal fun readDanmaku(context: Context, entry: OfflineDownload): ByteArray? {
        if (!entry.complete || entry.cid <= 0) return null
        val directory = directory(context, entry.groupId) ?: return null
        val metadata = readOfflineSidecar(directory) ?: return null
        if (metadata.number("cid") != entry.cid || metadata.text("bvid") != entry.bvid) return null
        if (JsonPrimitive("danmaku.pb") !in (metadata["files"] as? JsonArray).orEmpty()) return null
        val file = File(directory, "danmaku.pb")
        return if (file.regularFile()) file.readBytes() else null
    }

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
        context: Context, entry: OfflineDownload,
        changes: JsonObject = JsonObject(emptyMap()), playInfo: JsonObject? = null, danmaku: ByteArray? = null,
    ) = withContext(Dispatchers.IO) {
        val files = mutableMapOf<String, ByteArray>()
        if (danmaku != null) files["danmaku.pb"] = danmaku
        val data = if (playInfo == null) changes else JsonObject(changes + downloadSubtitles(playInfo, files))
        synchronized(this@OfflineDownloads) {
            check(entries.value.any { it.sameRequest(entry) && !it.pendingPreparation && it.state != Download.STATE_REMOVING }) { "下载记录不存在" }
            if (data.isNotEmpty() || files.isNotEmpty()) {
                saveSidecar(context, entry.groupId, JsonObject(data + identity(entry)), files)
            }
        }
    }

    // Media3 assigns its start time after preparation, sometimes after a later row was queued.
    private fun queueEntries() = (indexedEntries.filterNot { it.groupId in pending } + pending.values)
        .sortedBy(OfflineDownload::queuedAtMs)

    private fun publishPending() {
        mutableEntries.value = queueEntries()
    }

    private fun setStatus(id: String, status: PreparationStatus) {
        val row = pending.getValue(id)
        pending[id] = row.copy(state = status.state, preparationStatus = status)
        publishPending()
    }

    private fun releasePreparation() {
        activeId = null
        preparation = null
    }

    private fun stopPreparation(id: String): Job? {
        if (activeId != id) return null
        return preparation.also {
            it?.cancel()
            releasePreparation()
        }
    }

    private fun pausePreparation(id: String) {
        check(pending.getValue(id).preparationStatus !in listOf(PreparationStatus.SUBMITTED, PreparationStatus.CANCELLING)) {
            "下载记录已变化，请重新选择"
        }
        stopPreparation(id)
        setStatus(id, PreparationStatus.PAUSED)
    }

    private fun pauseOthers(context: Context, groupId: String) {
        queueRetry?.cancel()
        activeId?.takeUnless { it == groupId }?.let(::pausePreparation)
        // Stop queued siblings before the active part so Media3 cannot start the next part.
        val others = indexedEntries.filter { it.groupId != groupId }
        for (part in others.sortedBy { it.state == Download.STATE_DOWNLOADING }) {
            retries[part.id]?.cancel()
            if (part.inFlight()) DownloadService.sendSetStopReason(context, BiliDownloadService::class.java, part.id, USER_PAUSE, false)
        }
    }

    private fun startPreparation(
        context: Context, repository: BiliRepository, danmaku: VideoDanmakuRepository, row: OfflineDownload,
        automatic: Boolean = false,
    ) {
        if (activeId == row.id || row.preparationStatus == PreparationStatus.SUBMITTED ||
            row.preparationStatus == PreparationStatus.CANCELLING) return
        if (!automatic) pauseOthers(context, row.id)
        activeId = row.id
        setStatus(row.id, PreparationStatus.DANMAKU)
        preparation = io.launch(start = CoroutineStart.LAZY) {
            val job = coroutineContext[Job]!!
            var failure = PreparationStatus.FAILED_DANMAKU
            try {
                val dir = requireNotNull(directory(context, row.id))
                val data = requireNotNull(readPreparation(dir)).also { check(it.sameRequest(row)) }.sidecar
                val selection = data.obj("preparation")
                val existing = JsonPrimitive("danmaku.pb") in (data["files"] as? JsonArray).orEmpty() &&
                    File(dir, "danmaku.pb").regularFile()
                val bytes = if (existing) null else danmaku.download(repository, row.cid, row.durationMs)
                synchronized(this@OfflineDownloads) {
                    job.ensureActive()
                    if (bytes != null) saveSidecar(context, row.id, identity(row), mapOf("danmaku.pb" to bytes))
                    failure = PreparationStatus.FAILED_URL
                    setStatus(row.id, PreparationStatus.URL)
                }
                job.ensureActive()
                val response = repository.downloadUrl(selection)
                val source = downloadSource(selection, response)
                val files = mutableMapOf<String, ByteArray>()
                val changes = identity(row) + offlineClipMetadata(response)
                if (source.cover.isNotBlank()) {
                    try { files["cover.jpg"] = downloadAsset(source.cover) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* Network cover remains available. */ }
                }
                val info = if (row.episodeId == null && selection["cachePlayInfo"] == JsonPrimitive(true)) {
                    try { downloadSubtitles(repository.playerInfo(row.bvid, row.cid), files) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { null }
                } else null
                val requests = requests(context, repository, source, selection)
                var submitted = false
                try {
                    synchronized(this@OfflineDownloads) {
                        job.ensureActive()
                        refresh(context)
                        if (row.id !in pending) return@synchronized
                        val manager = checkNotNull(downloadManager)
                        val existingParts = indexedEntries.filter { it.groupId == row.id }.associateBy { it.id }
                        val videoQuality = source.videoQuality.takeIf { it > 0 } ?: selection.number("quality", 80).toInt()
                        check(existingParts.values.all { part ->
                            part.sameSelection(row) && part.state != Download.STATE_REMOVING &&
                                part.partCount == requests.size &&
                                requests.getOrNull(part.partIndex)?.let { it.id == part.id && it.mimeType == part.mimeType } == true &&
                                (source.video.isNotEmpty() || part.progressiveDurationsMs == source.progressiveDurationsMs &&
                                    part.videoQuality == videoQuality)
                        }) { "播放地址的分段结构已变化，请在播放器中重新添加此视频" }
                        saveSidecar(context, row.id, JsonObject(changes + info.orEmpty()), files)
                        if (!automatic && manager.downloadsPaused) DownloadService.sendResumeDownloads(context, BiliDownloadService::class.java, true)
                        for (request in requests) {
                            val part = existingParts[request.id]
                            if (part == null || part.failed) {
                                if (part == null) DownloadService.sendAddDownload(context, BiliDownloadService::class.java, request, true)
                                else submitReplacement(context, request, part)
                                submitted = true
                            } else if (part.state == Download.STATE_STOPPED) {
                                DownloadService.sendSetStopReason(context, BiliDownloadService::class.java, part.id, Download.STOP_REASON_NONE, true)
                            }
                        }
                        setStatus(row.id, PreparationStatus.SUBMITTED)
                        // A fast Media3 completion may be the only transition that starts the next row.
                        releasePreparation()
                    }
                } finally {
                    if (!submitted) requests.singleOrNull()?.let { deleteManifest(context, it, row.id, selection) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                synchronized(this@OfflineDownloads) {
                    if (preparation === job && row.id in pending) setStatus(row.id, failure)
                }
            } finally {
                synchronized(this@OfflineDownloads) {
                    if (preparation === job) releasePreparation()
                }
            }
        }
        preparation!!.start()
    }

    private fun identity(row: OfflineDownload) = buildJsonObject {
        put("cid", row.cid)
        put("bvid", row.bvid)
    }

    private fun retirePreparation(context: Context, row: OfflineDownload) {
        saveSidecar(context, row.id, JsonObject(identity(row) + ("preparation" to JsonNull)), emptyMap())
        pending.remove(row.id)
    }

    @Synchronized
    fun removeGroups(context: Context, groups: List<List<OfflineDownload>>, onSubmitted: (String) -> Unit) {
        var removedActive = false
        removingBatch = true
        try {
            for (group in groups) {
                if (submitRemoval(context, group)) removedActive = true
                onSubmitted(group.first().groupId)
            }
            // A rejected batch leaves unsubmitted rows selected. Only a fully submitted batch may advance.
            if (removedActive || completedDuringBatch) {
                for (group in groups) {
                    val row = group.first()
                    if (indexedEntries.any { it.groupId == row.groupId }) advanceAfterRemoval += row.groupId
                }
                if (advanceAfterRemoval.isEmpty()) startNextIfIdle(context)
            }
        } finally {
            removingBatch = false
            completedDuringBatch = false
        }
    }

    fun removeGroup(context: Context, expected: List<OfflineDownload>) = removeGroups(context, listOf(expected)) {}

    private fun submitRemoval(context: Context, expected: List<OfflineDownload>): Boolean {
        val first = expected.first()
        refresh(context)
        val current = entries.value.filter { it.groupId == first.groupId }
        check(current.size == expected.size && current.all { part ->
            part.cid == first.cid && part.bvid == first.bvid && part.state != Download.STATE_REMOVING &&
                expected.any { it.sameRequest(part) && it.complete == part.complete }
        }) { "下载记录已变化，请重新选择" }
        if (first.pendingPreparation) {
            val dir = requireNotNull(directory(context, first.id))
            check(readPreparation(dir)?.sameRequest(first) == true) { "下载记录已变化，请重新选择" }
            val parts = indexedEntries.filter { it.groupId == first.id }
            check(parts.all { it.sameSelection(first) && it.state != Download.STATE_REMOVING }) { "下载记录已变化，请重新选择" }
            val submitted = pending.getValue(first.id).preparationStatus == PreparationStatus.SUBMITTED
            if (submitted) {
                // Only a queued replacement is revocable. A missing part or a consumed ADD must reach the index first.
                val count = parts.firstOrNull()?.partCount ?: 0
                val replacements = parts.mapNotNull { replacingFailures[it.id] }
                check(completeOfflineParts(parts.map(OfflineDownload::partIndex), count) &&
                    parts.all { it.partCount == count && it.id == offlineRequestId(first.id, it.partIndex, count) } &&
                    replacements.isNotEmpty() && replacements.all { it.ticket != null }
                ) { "下载记录已变化，请重新选择" }
            }
            // Persist the cache keys before Media3 can lose the request index.
            saveSidecar(context, first.id, JsonObject(identity(first) + mapOf(
                "preparationCancelled" to JsonPrimitive(true),
                "cancelledProgressiveParts" to cancelledProgressiveParts(JsonObject(emptyMap()), parts),
            )), emptyMap())
            parts.forEach { replacingFailures.remove(it.id) }
            val stopped = stopPreparation(first.id)
            if (stopped != null) cancellingPreparations[first.id] = stopped
            setStatus(first.id, PreparationStatus.CANCELLING)
            if (stopped != null) io.launch {
                stopped.join()
                try { refresh(context.applicationContext) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { mutableError.value = "无法清理缓存" }
            }
            finishCancellation(context, first, parts)
            publishPending()
            return submitted
        }
        val completed = first.isCompleteGroup(current)
        for (part in current) {
            DownloadService.sendRemoveDownload(context, BiliDownloadService::class.java, part.id, false)
            // The index may still show FAILED until the service consumes the command.
            cancellationCommands += part.id
            retries.remove(part.id)?.cancel()
        }
        // Flutter clears progress for cached entries, not when cancelling the download queue.
        if (completed) OfflinePlaybackProgress.delete(context, first.cid)
        return current.any { it.state == Download.STATE_DOWNLOADING && !it.paused }
    }

    private fun finishCancellation(context: Context, row: OfflineDownload, parts: List<OfflineDownload>) {
        check(parts.all { it.sameSelection(row) }) { "下载记录已变化，请重新选择" }
        val directory = requireNotNull(directory(context, row.id))
        val data = requireNotNull(readOfflineSidecar(directory))
        val previous = data.obj("cancelledProgressiveParts")
        val keys = cancelledProgressiveParts(previous, parts)
        if (keys != previous) {
            saveSidecar(context, row.id, JsonObject(identity(row) + ("cancelledProgressiveParts" to keys)), emptyMap())
        }
        if (parts.isEmpty()) {
            if (cancellingPreparations[row.id]?.isCompleted == false) return
            cancellingPreparations.remove(row.id)
            for (key in keys.values.map { it.jsonPrimitive.content }.distinct()) {
                if (indexedEntries.none { it.groupId != row.id && it.progressiveCacheKey == key }) {
                    removeCancelledProgressiveCache(context, key)
                }
            }
            deleteOfflineSidecar(directory)
            sidecars.remove(row.id)
            pending.remove(row.id)
            return
        }
        val manager = checkNotNull(downloadManager)
        for (part in parts) {
            if (part.state == Download.STATE_REMOVING || !cancellationCommands.add(part.id)) continue
            io.launch(Dispatchers.Main.immediate) {
                try { manager.removeDownload(part.id) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    synchronized(this@OfflineDownloads) { cancellationCommands.remove(part.id) }
                    mutableError.value = "无法清理缓存"
                }
            }
        }
    }

    private fun cancelledProgressiveParts(previous: JsonObject, parts: List<OfflineDownload>) =
        JsonObject(previous + parts.mapNotNull { part -> part.progressiveCacheKey?.let { part.id to JsonPrimitive(it) } })

    private fun DownloadRequest.progressiveCacheKey(): String? =
        if (mimeType == MimeTypes.VIDEO_MP4) customCacheKey ?: uri.toString() else null

    private fun DownloadRequest.metadata(): JsonObject =
        runCatching { Json.parseToJsonElement(data.decodeToString()).jsonObject }.getOrElse { JsonObject(emptyMap()) }

    private fun DownloadRequest.groupId(metadata: JsonObject) = metadata.text("group").ifBlank { id }

    private fun JsonObject.identifiesMedia(group: String): Boolean {
        val cid = number("cid")
        val video = text("bvid").ifBlank { number("episodeId").takeIf { it > 0 }?.let { "ep$it" } ?: return false }
        return cid > 0 && group == "$video-$cid"
    }

    private fun hasDeferredRemoval(context: Context, request: DownloadRequest): Boolean {
        val key = request.progressiveCacheKey() ?: return false
        val metadata = request.metadata()
        val group = request.groupId(metadata)
        if (!metadata.identifiesMedia(group)) return false
        val data = directory(context, group)?.let(::readOfflineSidecar) ?: return false
        return data["preparationCancelled"] == JsonPrimitive(true) && data.number("cid") == metadata.number("cid") &&
            data.text("bvid") == metadata.text("bvid") && data.obj("cancelledProgressiveParts")[request.id] == JsonPrimitive(key)
    }

    private fun removeCancelledProgressiveCache(context: Context, key: String) {
        val cache = cache(context)
        synchronized(cache) {
            cache.checkInitialization()
            for (span in cache.getCachedSpans(key)) {
                // Media3 drops the span even when unlink fails. Leave it indexed until unlink succeeds.
                Files.deleteIfExists(checkNotNull(span.file).toPath())
                cache.removeSpan(span)
            }
        }
    }

    @Synchronized
    private fun onRemoved(context: Context, download: Download) {
        val request = download.request
        val metadata = request.metadata()
        val group = request.groupId(metadata)
        val cid = metadata.number("cid")
        val remaining = indexedEntries
        if (remaining.any { it.id == request.id }) {
            advanceAfterRemoval.remove(group)
            return
        }
        if (remaining.any { it.groupId == group }) return
        try {
            // An older index may identify a queue row only by request ID. It cannot identify sidecar files.
            if (!metadata.identifiesMedia(group)) return
            if (remaining.none { it.uri?.path == request.uri.path }) deleteManifest(context, request, group, metadata)
            if (group in pending) return
            sidecars.remove(group)
            val dir = directory(context, group) ?: return
            val data = readOfflineSidecar(dir) ?: return
            if (data.number("cid") == cid && data.text("bvid") == metadata.text("bvid")) deleteOfflineSidecar(dir)
        } finally {
            if (advanceAfterRemoval.remove(group) && advanceAfterRemoval.isEmpty()) startNextIfIdle(context)
        }
    }


    private fun deleteManifest(context: Context, request: DownloadRequest, group: String, metadata: JsonObject) {
        if (request.id == group && request.mimeType == MimeTypes.APPLICATION_MPD && request.uri.scheme == "file" &&
            request.uri.authority.isNullOrEmpty()) {
            val root = File(context.filesDir, "playback-manifests")
            offlineManifest(root, request.uri.path.orEmpty(), group, metadata.number("quality").toInt())?.let {
                check(it.delete()) { "无法删除缓存清单" }
            }
        }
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
    fun connectQueue(context: Context, repository: BiliRepository, danmaku: VideoDanmakuRepository) {
        queueSources = QueueSources(repository, danmaku)
        manager(context)
    }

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
        val factory = DefaultDownloaderFactory(CacheDataSource.Factory().setCache(cache(app))
            .setUpstreamDataSourceFactory(DefaultDataSource.Factory(app, httpFactory)), Executors.newFixedThreadPool(3))
        val manager = DownloadManager(app, DefaultDownloadIndex(StandaloneDatabaseProvider(app))) { request ->
            val downloader = factory.createDownloader(request)
            object : Downloader by downloader {
                override fun remove() {
                    // Media3 stops the writer first; the persisted cancellation then owns physical cleanup.
                    if (!hasDeferredRemoval(app, request)) downloader.remove()
                }
            }
        }
        manager.maxParallelDownloads = 1
        manager.minRetryCount = 3
        manager.setRequirements(Requirements(Requirements.NETWORK))
        downloadManager = manager
        manager.addListener(object : DownloadManager.Listener {
            private fun reload(removed: Download? = null) {
                io.launch {
                    try {
                        synchronized(this@OfflineDownloads) {
                            refresh(app)
                            if (removed != null) onRemoved(app, removed)
                        }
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
                val metadata = download.request.metadata()
                val group = download.request.groupId(metadata)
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
                    queuedAtMs = metadata.number("created", download.startTimeMs),
                    localCover = dir?.let { File(it, "cover.jpg") }?.takeIf { it.regularFile() && extra.isNotEmpty() }?.absolutePath,
                    entryPath = dir?.takeIf { extra.isNotEmpty() }?.absolutePath, sidecar = extra,
                    progressiveCacheKey = download.request.progressiveCacheKey(), stopReason = download.stopReason)
            }
        }
        if (!pendingLoaded) {
            val root = File(context.filesDir, "offline-sidecars")
            if (root.exists() && !Files.isSymbolicLink(root.toPath())) {
                val directories = checkNotNull(root.listFiles()) { "无法读取下载" }
                for (file in directories) {
                    val dir = offlineSidecarDirectory(root, file.name) ?: continue
                    try {
                        val entry = readPreparation(dir) ?: continue
                        pending[entry.id] = entry
                    } catch (_: Exception) { mutableError.value = "无法读取下载" }
                }
            }
            pendingLoaded = true
        }
        val previous = entries.value
        indexedEntries = values
        // ADD is asynchronous. A missing sibling can enter the index before the old failure is replaced.
        replacingFailures.entries.removeAll { (_, replacement) -> values.none { it.sameFailure(replacement.previous) } }
        cancellationCommands.retainAll(values.mapTo(mutableSetOf(), OfflineDownload::id))
        val groups = values.groupBy(OfflineDownload::groupId)
        for (row in pending.values.filter { it.preparationStatus == PreparationStatus.CANCELLING }) {
            try {
                finishCancellation(context, row, groups[row.id].orEmpty())
            } catch (_: Exception) { mutableError.value = "无法清理缓存" }
        }
        // The index owns the selection only after every media part is registered, not after the first add.
        for ((groupId, parts) in groups) {
            val entry = pending[groupId] ?: continue
            if (entry.preparationStatus == PreparationStatus.CANCELLING) continue
            val count = parts.first().partCount
            if (!completeOfflineParts(parts.map(OfflineDownload::partIndex), count) || parts.any {
                !it.sameSelection(entry) || it.id in replacingFailures || it.state == Download.STATE_REMOVING || it.partCount != count ||
                    it.id != offlineRequestId(groupId, it.partIndex, count)
            }) continue
            try {
                retirePreparation(context, entry)
            } catch (_: Exception) { mutableError.value = "无法保存下载信息" }
        }
        val justCompleted = previous.any { part ->
            !part.complete && groups[part.groupId]?.let { it.first().isCompleteGroup(it) } == true
        }
        if (removingBatch && justCompleted) completedDuringBatch = true
        // startPreparation publishes the completion and the next active row together.
        if (justCompleted && !removingBatch) startNextIfIdle(context)
        publishPending()
    }

    private fun startNextIfIdle(context: Context) {
        if (downloadManager?.downloadsPaused != false || advanceAfterRemoval.isNotEmpty() || activeId != null || retrying() ||
            indexedEntries.any { it.inFlight() } || pending.values.any { it.inFlight() }) return
        val head = queueEntries().firstOrNull {
            it.failed || it.preparationStatus == PreparationStatus.WAITING || it.preparationStatus == PreparationStatus.PAUSED ||
                it.state == Download.STATE_STOPPED && it.stopReason == USER_PAUSE
        } ?: return
        if (head.pendingPreparation) {
            val sources = queueSources ?: return
            startPreparation(context, sources.repository, sources.danmaku, head, automatic = true)
            return
        }
        val parts = indexedEntries.filter { it.groupId == head.groupId }
        if (!completeOfflineParts(parts.map(OfflineDownload::partIndex), head.partCount) ||
            parts.any { !it.sameSelection(head) || it.partCount != head.partCount || it.id in cancellationCommands ||
                !it.complete && !it.failed && (it.state != Download.STATE_STOPPED || it.stopReason != USER_PAUSE) }) return
        if (parts.any { it.failed }) {
            val repository = queueSources?.repository ?: return
            queueRetry = io.launch(start = CoroutineStart.LAZY) {
                try {
                    for (part in parts.filter { it.failed }) retry(context, repository, part, automatic = true)
                    synchronized(this@OfflineDownloads) {
                        coroutineContext.ensureActive()
                        for (part in parts.filter { it.paused }) resume(context, part, automatic = true)
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { mutableError.value = "无法继续下载" }
                finally {
                    synchronized(this@OfflineDownloads) {
                        val job = coroutineContext[Job]
                        if (queueRetry === job) {
                            queueRetry = null
                            // A cached retry can finish before this job releases the queue.
                            val current = indexedEntries.filter { it.groupId == head.groupId }
                            if (job?.isActive == true && current.firstOrNull()?.isCompleteGroup(current) == true) {
                                startNextIfIdle(context)
                            }
                        }
                    }
                }
            }
            queueRetry!!.start()
        } else for (part in parts) if (!part.complete) {
            DownloadService.sendSetStopReason(context, BiliDownloadService::class.java, part.id, Download.STOP_REASON_NONE, true)
        }
    }

    private fun retrying() = retries.isNotEmpty() || replacingFailures.isNotEmpty() || queueRetry?.isActive == true

    private fun OfflineDownload.inFlight() = preparationStatus == PreparationStatus.SUBMITTED ||
        !pendingPreparation && !paused && (state == Download.STATE_QUEUED || state == Download.STATE_DOWNLOADING || state == Download.STATE_RESTARTING)

    private fun offlineRequestId(groupId: String, index: Int, count: Int): String =
        if (count == 1) groupId else "$groupId-part$index"

    internal suspend fun enqueue(
        context: Context, repository: BiliRepository, videoDanmaku: VideoDanmakuRepository,
        selection: PlaybackSource, quality: Int, audioQuality: Int, preferredCodecs: List<String>, cachePlayInfo: Boolean,
    ) {
        withContext(Dispatchers.Main.immediate) { manager(context) }
        withContext(Dispatchers.IO) {
            synchronized(this@OfflineDownloads) {
                val dir = requireNotNull(directory(context, selection.downloadId)) { "下载记录缺少视频信息" }
                refresh(context)
                if (entries.value.any { it.cid == selection.cid }) return@synchronized
                val data = preparationData(selection, quality, audioQuality, preferredCodecs, cachePlayInfo, System.currentTimeMillis())
                saveSidecar(context, selection.downloadId, data, emptyMap())
                val row = requireNotNull(readPreparation(dir))
                pending[row.id] = row
                publishPending()
                queueSources = QueueSources(repository, videoDanmaku)
                if (activeId == null && !retrying() && indexedEntries.none { it.inFlight() } && pending.values.none { it.inFlight() }) {
                    startPreparation(context, repository, videoDanmaku, row)
                }
            }
        }
    }

    suspend fun resumePreparation(
        context: Context, repository: BiliRepository, videoDanmaku: VideoDanmakuRepository, entry: OfflineDownload,
    ) = withContext(Dispatchers.IO) {
        synchronized(this@OfflineDownloads) {
            refresh(context)
            val row = pending[entry.id]
            check(row != null && row.sameRequest(entry)) { "下载记录已变化，请重新选择" }
            queueSources = QueueSources(repository, videoDanmaku)
            startPreparation(context, repository, videoDanmaku, row)
        }
    }

    private suspend fun requests(context: Context, repository: BiliRepository, source: PlaybackSource, selection: JsonObject): List<DownloadRequest> {
        val quality = selection.number("quality", 80).toInt()
        val audioQuality = selection.number("audioQuality", 30251).toInt()
        val preferredCodecs = (selection["preferredCodecs"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val (item, headers) = BiliMediaSources.mediaItem(context, repository, source, quality, audioQuality, preferredCodecs)
        context.getSharedPreferences("download-transport", Context.MODE_PRIVATE).edit()
            .putString("user-agent", headers.entries.firstOrNull { it.key.equals("user-agent", true) }?.value)
            .putString("referer", "https://www.bilibili.com/").apply()
        // Each legacy progressive part is downloaded; DASH has one request containing both audio and video.
        val urls = if (source.video.isEmpty()) source.progressive else listOf(item.localConfiguration!!.uri.toString())
        require(urls.isNotEmpty()) { "没有可下载地址" }
        return urls.mapIndexed { index, url ->
            val id = offlineRequestId(source.downloadId, index, urls.size)
            val actualQuality = if (source.video.isEmpty()) source.videoQuality.takeIf { it > 0 } ?: quality else BiliMediaSources.videoTracks(source, quality, preferredCodecs).first().id
            val metadata = offlineDownloadMetadata(source, quality, audioQuality, preferredCodecs, index, urls.size, actualQuality)
            val data = selection["created"]?.let { JsonObject(metadata + ("created" to it)) } ?: metadata
            DownloadRequest.Builder(id, Uri.parse(url))
                .setMimeType(if (source.video.isEmpty()) MimeTypes.VIDEO_MP4 else MimeTypes.APPLICATION_MPD)
                .setData(data.toString().encodeToByteArray()).build()
        }
    }

    private fun submitReplacement(context: Context, request: DownloadRequest, previous: OfflineDownload) {
        val replacement = Replacement(previous)
        val intent = DownloadService.buildAddDownloadIntent(context, BiliDownloadService::class.java, request, true)
            .putExtra(REPLACEMENT_TICKET, replacement.ticket)
        checkNotNull(context.startForegroundService(intent))
        replacingFailures[request.id] = replacement
    }

    internal fun claimReplacement(ticket: String): Boolean {
        val replacement = replacingFailures.values.firstOrNull { it.ticket == ticket } ?: return false
        replacement.ticket = null
        return replacement.previous.id !in cancellationCommands
    }

    /** Refresh signed media URLs before retrying; other completed parts remain in the download index. */
    suspend fun retry(context: Context, repository: BiliRepository, entry: OfflineDownload, automatic: Boolean = false) {
        val activeManager = withContext(Dispatchers.Main.immediate) { manager(context) }
        withContext(Dispatchers.IO) {
            val job = checkNotNull(coroutineContext[Job])
            val id = entry.id
            val previous = synchronized(this@OfflineDownloads) {
                val current = activeManager.downloadIndex.getDownload(id)
                check(current != null && current.state == Download.STATE_FAILED &&
                    current.startTimeMs == entry.startTimeMs && current.updateTimeMs == entry.updateTimeMs &&
                    current.request.uri == entry.uri && id !in cancellationCommands && id !in retries &&
                    id !in replacingFailures && entry.groupId !in pending && indexedEntries.any { it.sameFailure(entry) }
                ) { "下载记录已变化，请重新选择" }
                if (automatic) {
                    if (activeManager.downloadsPaused || activeId != null) return@withContext
                } else pauseOthers(context, entry.groupId)
                retries[id] = job
                current
            }
            var replacement: DownloadRequest? = null
            var submitted = false
            try {
                val metadata = Json.parseToJsonElement(previous.request.data.decodeToString()).jsonObject
                val source = downloadSource(metadata, repository.downloadUrl(metadata))
                job.ensureActive()
                val partCount = if (source.video.isEmpty()) source.progressive.size else 1
                require(partCount.toLong() == metadata.number("parts", 1)) { "播放地址的分段结构已变化，请在播放器中重新添加此视频" }
                val request = requireNotNull(requests(context, repository, source, metadata).firstOrNull { it.id == id }) {
                    "播放地址的分段结构已变化，请在播放器中重新添加此视频"
                }
                replacement = request
                synchronized(this@OfflineDownloads) {
                    job.ensureActive()
                    val current = activeManager.downloadIndex.getDownload(id)
                    if (retries[id] !== job || current == null || current.state != Download.STATE_FAILED ||
                        current.startTimeMs != previous.startTimeMs || current.updateTimeMs != previous.updateTimeMs ||
                        current.request != previous.request) return@synchronized
                    if (activeManager.downloadsPaused) {
                        if (automatic) return@synchronized
                        DownloadService.sendResumeDownloads(context, BiliDownloadService::class.java, true)
                    }
                    submitReplacement(context, request, entry)
                    retries.remove(id)
                    submitted = true
                }
            } finally {
                synchronized(this@OfflineDownloads) { if (retries[id] === job) retries.remove(id) }
                if (!submitted) replacement?.let { deleteManifest(context, it, entry.groupId, it.metadata()) }
            }
        }
    }

    @Synchronized
    fun pause(context: Context, entry: OfflineDownload) {
        if (entry.pendingPreparation) {
            refresh(context)
            check(pending[entry.id]?.sameRequest(entry) == true) { "下载记录已变化，请重新选择" }
            pausePreparation(entry.id)
            for (part in indexedEntries.filter { it.sameSelection(entry) && it.inFlight() }) {
                DownloadService.sendSetStopReason(context, BiliDownloadService::class.java, part.id, USER_PAUSE, false)
            }
        } else DownloadService.sendSetStopReason(context, BiliDownloadService::class.java, entry.id, USER_PAUSE, false)
    }

    @Synchronized
    fun resume(context: Context, entry: OfflineDownload, automatic: Boolean = false) {
        val manager = checkNotNull(downloadManager)
        val current = manager.downloadIndex.getDownload(entry.id)
        check(current != null && current.startTimeMs == entry.startTimeMs && current.request.uri == entry.uri &&
            entry.id !in cancellationCommands && current.state != Download.STATE_FAILED &&
            current.state != Download.STATE_REMOVING && current.state != Download.STATE_COMPLETED
        ) { "下载记录已变化，请重新选择" }
        if (automatic) {
            if (manager.downloadsPaused || activeId != null) return
        } else {
            pauseOthers(context, entry.groupId)
            if (manager.downloadsPaused) DownloadService.sendResumeDownloads(context, BiliDownloadService::class.java, true)
        }
        DownloadService.sendSetStopReason(context, BiliDownloadService::class.java, entry.id, Download.STOP_REASON_NONE, true)
    }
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
        require(download.isCompleteGroup(parts)) { "此视频的全部分段尚未下载完成" }
        return parts.map(::item)
    }
}

private const val REPLACEMENT_TICKET = "piliplus.replacement"

@UnstableApi
class BiliDownloadService : DownloadService(7201, DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL, "piliplus-downloads", R.string.download_channel, 0) {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ticket = intent?.getStringExtra(REPLACEMENT_TICKET) ?: return super.onStartCommand(intent, flags, startId)
        return synchronized(OfflineDownloads) {
            // INIT still lets Media3 satisfy foreground service and idle shutdown obligations.
            if (!OfflineDownloads.claimReplacement(ticket)) intent.action = ACTION_INIT
            super.onStartCommand(intent, flags, startId)
        }
    }

    private val notifications by lazy { DownloadNotificationHelper(this, "piliplus-downloads") }
    override fun getDownloadManager(): DownloadManager = OfflineDownloads.manager(this)
    override fun getScheduler(): Scheduler = PlatformScheduler(this, 7202)
    override fun getForegroundNotification(downloads: List<Download>, notMetRequirements: Int): Notification =
        notifications.buildProgressNotification(this, applicationInfo.icon, null, "PiliPlus 离线下载", downloads, notMetRequirements)
}
