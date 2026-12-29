package com.example.piliplus.feature.download

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.data.OfflinePlaybackProgress
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.array
import com.example.piliplus.core.network.int
import com.example.piliplus.core.network.long
import com.example.piliplus.core.network.obj
import com.example.piliplus.core.network.string
import com.example.piliplus.feature.player.OfflineDownload
import com.example.piliplus.feature.player.OfflineDownloads
import com.example.piliplus.feature.player.VideoDanmakuRepository
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Combines media URL segments belonging to one CID, not separate video pages. */
@UnstableApi
internal data class DownloadGroup(val parts: List<OfflineDownload>) {
    val first: OfflineDownload get() = parts.first()
    val id: String get() = first.groupId
    val title: String get() = first.pageTitle.ifBlank { first.groupTitle }
    val cover: String get() = first.localCover ?: parts.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty()
    val durationMs: Long get() = first.sidecar.long("totalTimeMilli", -1).takeIf { it >= 0 }
        ?: parts.firstOrNull { it.durationMs > 0 }?.durationMs ?: first.progressiveDurationsMs
        .takeIf { it.size == first.partCount && it.all { duration -> duration > 0 } }?.sum() ?: 0
    val removing = parts.any { it.state == Download.STATE_REMOVING }
    val downloading = parts.any { it.state == Download.STATE_DOWNLOADING && !it.globallyPaused }
    val complete: Boolean = first.isCompleteGroup(parts)
    val bytes: Long get() = parts.sumOf(OfflineDownload::bytes)
    val totalBytes: Long get() = if (parts.size == first.partCount && parts.all { it.totalBytes > 0 })
        parts.sumOf(OfflineDownload::totalBytes) else -1
    val percent: Float get() = downloadPercent(bytes, totalBytes, parts.map(OfflineDownload::percent), first.partCount)
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun downloadPartsPaused(states: List<Int>, globallyPaused: Boolean): Boolean {
    val unfinished = states.filter { it != Download.STATE_COMPLETED }
    return unfinished.isNotEmpty() && unfinished.all { it == Download.STATE_STOPPED || globallyPaused &&
        (it == Download.STATE_QUEUED || it == Download.STATE_DOWNLOADING || it == Download.STATE_RESTARTING) }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun downloadStatus(states: List<Int>, complete: Boolean, globallyPaused: Boolean, busy: Boolean = false, deleting: Boolean = false): String = when {
    deleting || Download.STATE_REMOVING in states -> "正在删除"
    busy -> "正在处理下载"
    complete -> "下载完成"
    Download.STATE_FAILED in states -> "下载失败"
    downloadPartsPaused(states, globallyPaused) -> "暂停中"
    states.all { it == Download.STATE_QUEUED || it == Download.STATE_COMPLETED } -> "等待中"
    else -> "正在下载"
}

internal fun downloadPercent(bytes: Long, totalBytes: Long, percentages: List<Float>, partCount: Int): Float =
    (if (totalBytes > 0) bytes.coerceAtLeast(0).toDouble() / totalBytes * 100
    else percentages.sumOf { (it.takeIf(Float::isFinite) ?: 0f).coerceIn(0f, 100f).toDouble() } / partCount.coerceAtLeast(1)).toFloat().coerceIn(0f, 100f)

internal fun downloadQualityLabel(quality: Int?, fallback: String): String = when (quality) {
    129 -> "HDR Vivid"; 127 -> "8K"; 126 -> "杜比"; 125 -> "HDR"; 120 -> "4K"; 116 -> "1080P60"; 112 -> "1080P+"
    100 -> "智能修复"; 80 -> "1080P"; 74 -> "720P60"; 64 -> "720P"; 32 -> "480P"; 16 -> "360P"; 6 -> "240P"
    else -> fallback
}

internal fun downloadSizeText(bytes: Long): String {
    val units = "BKMGTP"
    var value = bytes.coerceAtLeast(0).toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    return "%.2f%s".format(Locale.ROOT, value, units[unit])
}

internal fun downloadGridColumnCount(width: Float, smallCardWidth: Float): Int {
    val card = smallCardWidth.takeIf { it.isFinite() && it > 0f } ?: 240f
    if (!width.isFinite() || width <= 0f) return 1
    return ceil(width / (card * 2f)).toInt().coerceAtLeast(1)
}

internal fun downloadSegmentCategoryLabel(category: String): String = when (category) {
    "sponsor" -> "赞助/恰饭"
    "selfpromo" -> "无偿/自我推广"
    "exclusive_access" -> "独家访问/抢先体验"
    "interaction" -> "三连/互动提醒"
    "poi_highlight" -> "精彩时刻/重点"
    "intro" -> "过场/开场动画"
    "outro" -> "鸣谢/结束画面"
    "preview" -> "回顾/概要"
    "padding" -> "填充内容/前黑/后黑"
    "filler" -> "离题闲聊/玩笑"
    "music_offtopic" -> "音乐:非音乐部分"
    "jumpscare" -> "惊吓片段"
    else -> category
}

internal data class DownloadSegmentInfo(val category: String, val range: String)

internal fun downloadSegmentRows(sidecar: JsonObject): List<DownloadSegmentInfo> =
    sidecar.array("segments").filterIsInstance<JsonObject>().mapNotNull { row ->
        val segment = row.array("segment")
        val start = (segment.getOrNull(0) as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
        val end = (segment.getOrNull(1) as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
        DownloadSegmentInfo(downloadSegmentCategoryLabel(row.string("category")), "${downloadTimeText(start)} 至 ${downloadTimeText(end)}")
    }

internal fun downloadMatchesQuery(query: String, groupTitle: String, partTitles: List<String>, owner: String = ""): Boolean =
    groupTitle.contains(query, ignoreCase = true) || owner.contains(query, ignoreCase = true) ||
        partTitles.any { it.contains(query, ignoreCase = true) }

internal fun downloadRowTitle(collection: Boolean, collectionTitle: String, videoTitle: String, groupTitle: String): String =
    if (collection) collectionTitle.ifBlank { videoTitle } else videoTitle.ifBlank { groupTitle }

internal fun downloadRowCover(collection: Boolean, collectionCover: String, groupCover: String): String =
    if (collection) collectionCover.ifBlank { groupCover } else groupCover

internal fun downloadRowSubtitle(collection: Boolean, seasonUname: String, ownerName: String, bytes: Long): String =
    if (collection) seasonUname else downloadSizeText(bytes) + if (ownerName.isEmpty()) "" else "  $ownerName"

@UnstableApi
internal data class DownloadRow(val groups: List<DownloadGroup>) {
    val group: DownloadGroup = groups[0]
    val first: OfflineDownload = group.first
    val ids = groups.map { it.id }.toSet()
    val collection = groups.any { it.first.pageId != first.pageId }
    val title = downloadRowTitle(collection, first.collectionTitle, first.videoTitle, first.groupTitle)
    val cover = downloadRowCover(collection, first.collectionCover, group.cover)
    val subtitle = downloadRowSubtitle(
        collection,
        first.sidecar.obj("season_info").string("uname", first.ownerName),
        first.ownerName,
        groups.sumOf { it.totalBytes.takeIf { size -> size > 0 } ?: it.bytes },
    )
}

internal fun selectedDownloadRows(rows: List<Set<String>>, ids: Set<String>): List<Set<String>> =
    rows.filter { it.isNotEmpty() && ids.containsAll(it) }

internal fun toggleDownloadRow(selected: Set<String>, row: Set<String>): Set<String> =
    if (selected.containsAll(row)) selected - row else selected + row

internal fun removalTitle(batch: Boolean, size: Int) = when {
    batch -> "确定删除选中视频？"
    size > 1 -> "确定删除？"
    else -> "确定删除该视频？"
}

internal data class DownloadWatchProgress(val label: String, val fraction: Float?)

internal fun downloadWatchProgress(positionMs: Long?, durationMs: Long): DownloadWatchProgress? {
    val position = positionMs?.takeIf { it >= 0 }
    if (durationMs <= 0) return position?.let { DownloadWatchProgress("已观看 ${downloadTimeText(it)}", null) }
    if (position == null) return DownloadWatchProgress(downloadTimeText(durationMs), null)
    val label = if (position >= durationMs - 400) "已看完" else "${downloadTimeText(position)}/${downloadTimeText(durationMs)}"
    return DownloadWatchProgress(label, (position.toDouble() / durationMs).toFloat().coerceIn(0f, 1f))
}

internal fun downloadTimeText(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    val minutes = seconds / 60
    return if (minutes < 60) "%02d:%02d".format(Locale.ROOT, minutes, seconds % 60)
        else "%02d:%02d:%02d".format(Locale.ROOT, minutes / 60, minutes % 60, seconds % 60)
}

@UnstableApi
internal data class DownloadUiState(
    val groups: List<DownloadGroup> = emptyList(),
    val mediaId: String? = null,
    val pageId: String? = null,
    val queue: Boolean = false,
    val query: String? = null,
    val searchText: String = query.orEmpty(),
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val homeSelection: Set<String>? = null,
    val busyIds: Set<String> = emptySet(),
    val deletingIds: Set<String> = emptySet(),
    val pendingRemoval: List<DownloadGroup> = emptyList(),
    val removing: Boolean = false,
    val updating: Boolean = false,
    val showLoading: Boolean = false,
    val progress: Map<String, Long> = emptyMap(),
    val smallCardWidth: Float = 240f,
    val error: String? = null,
) {
    val home = !queue && query == null && mediaId == null && pageId == null
    val completedRows: List<DownloadRow> get() = if (home) rows else emptyList()
    val waiting = groups.filterNot { it.complete || it.id in deletingIds || it.removing }
    val active = waiting.firstOrNull { it.downloading } ?: waiting.firstOrNull()
    private val completed = groups.filter { it.complete && !it.removing && it.id !in deletingIds }
        .sortedByDescending { it.parts.maxOf(OfflineDownload::updateTimeMs) }
    private val pages = completed.filter { mediaId == null || it.first.mediaId == mediaId }
    private val details = pages.filter { it.first.pageId == pageId }.sortedBy { it.first.sortKey }
    val playOrder get() = completed.groupBy { it.first.mediaId }.values.flatMap { media ->
        media.groupBy { it.first.pageId }.values.flatMap { page -> page.sortedBy { it.first.sortKey } }
    }.map { it.first.id }
    val title = when {
        queue -> "正在缓存"
        pageId != null -> details.firstOrNull()?.first?.videoTitle.orEmpty()
        mediaId != null -> pages.firstOrNull()?.first?.let { it.collectionTitle.ifBlank { it.videoTitle } }.orEmpty()
        else -> "离线缓存"
    }
    val rows = when {
        queue -> waiting.map { DownloadRow(listOf(it)) }
        query != null -> completed.filter {
            query.isNotEmpty() && downloadMatchesQuery(query, it.first.videoTitle, listOf(it.title), it.first.ownerName)
        }.map { DownloadRow(listOf(it)) }
        pageId != null -> details.map { DownloadRow(listOf(it)) }
        mediaId != null -> pages.groupBy { it.first.pageId }.values
            .map { page -> DownloadRow(page.sortedBy { it.first.sortKey }) }
            .sortedWith(compareBy<DownloadRow> { it.first.sidecar.obj("season_info").int("index", it.first.sortKey) }
                .thenByDescending { it.first.sidecar.long("avid") })
        else -> completed.groupBy { it.first.mediaId }.values.map { media ->
            DownloadRow(media.sortedBy { it.first.sortKey })
        }
    }
    val selectable = rows.filter { row -> row.ids.none { it in busyIds || it in deletingIds } }
    val selectedRows = selectedDownloadRows(selectable.map { it.ids }, selectedIds)
    val selectedGroups = selectable.filter { selectedIds.containsAll(it.ids) }.flatMap { it.groups }
    fun pruneNavigation(): DownloadUiState =
        if (mediaId != null && pages.isEmpty()) copy(mediaId = null, pageId = null)
        else if (pageId != null && details.isEmpty()) copy(pageId = null) else this

    fun pruneSelection(): DownloadUiState {
        val retained = selectedRows.flatten().toSet()
        val nextMode = selectionMode && (retained.isNotEmpty() || selectedIds.isEmpty())
        return if (retained == selectedIds && selectionMode == nextMode) this
        else copy(selectedIds = retained, selectionMode = nextMode)
    }
}

@UnstableApi
internal class DownloadViewModel private constructor(
    private val context: Context,
    private val repository: BiliRepository,
    private val videoDanmaku: VideoDanmakuRepository,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val mutableState = MutableStateFlow(DownloadUiState(
        mediaId = savedStateHandle[MEDIA], pageId = savedStateHandle[PAGE],
        query = savedStateHandle[QUERY], queue = savedStateHandle.get<Boolean>(QUEUE) ?: false,
        searchText = savedStateHandle.get<String>(SEARCH_TEXT) ?: savedStateHandle.get<String>(QUERY).orEmpty(),
    ))
    val state: StateFlow<DownloadUiState> = mutableState.asStateFlow()
    private var progressJob: Job? = null

    private var updateDismissed: AtomicBoolean? = null
    private val settings = SettingsRepository(context, viewModelScope)
    init {
        viewModelScope.launch {
            settings.preferences.collect { prefs ->
                val width = prefs.double("smallCardWidth", 240.0).toFloat()
                if (width.isFinite() && width > 0) mutableState.update { it.copy(smallCardWidth = width) }
            }
        }
        viewModelScope.launch {
            OfflineDownloads.storageError.collect { error ->
                if (error != null) {
                    mutableState.update { it.copy(error = error) }
                    OfflineDownloads.clearStorageError()
                }
            }
        }
        viewModelScope.launch {
            OfflineDownloads.entries.collect { entries ->
                val groups = entries.groupBy(OfflineDownload::groupId).values.map { DownloadGroup(it.sortedBy(OfflineDownload::partIndex)) }
                val previous = state.value.groups.map { it.id to it.first.cid }
                val ids = groups.map(DownloadGroup::id).toSet()
                mutableState.update { old ->
                    val next = old.copy(groups = groups, deletingIds = old.deletingIds.intersect(ids), progress = old.progress.filterKeys { it in ids })
                    (if (groups.isNotEmpty() || old.groups.isNotEmpty()) next.pruneNavigation() else next).pruneSelection()
                }
                rememberPage()
                if (previous != groups.map { it.id to it.first.cid }) refreshProgress()
            }
        }
        viewModelScope.launch {
            try { OfflineDownloads.manager(context) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { showError(failure, "无法读取下载") }
            while (isActive) {
                try { withContext(Dispatchers.IO) { OfflineDownloads.refresh(context) } }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { showError(failure, "无法读取下载") }
                delay(1000)
            }
        }
    }

    private fun rememberPage() {
        savedStateHandle[MEDIA] = state.value.mediaId
        savedStateHandle[PAGE] = state.value.pageId
        savedStateHandle[QUERY] = state.value.query
        savedStateHandle[SEARCH_TEXT] = state.value.searchText
        savedStateHandle[QUEUE] = state.value.queue
    }
    fun open(row: DownloadRow) {
        mutableState.update { old ->
            if (row.collection) old.copy(mediaId = row.first.mediaId, pageId = null)
            else old.copy(pageId = row.first.pageId)
        }
        rememberPage()
    }
    fun openQueue() {
        mutableState.update {
            it.copy(queue = true, homeSelection = if (it.selectionMode) it.selectedIds else null,
                selectionMode = false, selectedIds = emptySet())
        }
        rememberPage()
    }
    fun openSearch() {
        mutableState.update {
            it.copy(query = "", searchText = "", queue = false, mediaId = null, pageId = null,
                selectionMode = false, selectedIds = emptySet())
        }
        rememberPage()
    }
    fun editSearch(text: String) {
        mutableState.update { it.copy(searchText = text) }
        savedStateHandle[SEARCH_TEXT] = text
    }
    fun submitSearch() {
        if (state.value.searchText.isEmpty()) return
        mutableState.update { it.copy(query = it.searchText) }
        rememberPage()
    }
    fun clearSearch() {
        mutableState.update { old ->
            if (old.searchText.isEmpty()) old.copy(query = null, searchText = "")
            else old.copy(query = "", searchText = "")
        }
        rememberPage()
    }
    fun closeSearch() {
        mutableState.update { it.copy(query = null, searchText = "", selectionMode = false, selectedIds = emptySet()) }
        rememberPage()
    }
    fun back() {
        mutableState.update { old ->
            when {
                old.selectionMode -> old.copy(selectionMode = false, selectedIds = emptySet())
                old.pageId != null -> old.copy(pageId = null)
                old.mediaId != null -> old.copy(mediaId = null)
                old.queue -> old.copy(queue = false, homeSelection = null, selectionMode = old.homeSelection != null,
                    selectedIds = old.homeSelection.orEmpty()).pruneSelection()
                else -> old.copy(query = null, searchText = "")
            }
        }
        rememberPage()
    }
    fun startSelection() = mutableState.update { old ->
        if (old.removing || old.updating) old else old.copy(selectionMode = true)
    }
    fun toggle(row: DownloadRow) = mutableState.update { old ->
        if (old.removing || old.updating || !old.selectionMode || old.selectable.none { it.ids == row.ids }) old
        else {
            val ids = toggleDownloadRow(old.selectedIds, row.ids)
            old.copy(selectionMode = ids.isNotEmpty(), selectedIds = ids)
        }
    }
    fun selectAll() = mutableState.update { old ->
        if (old.removing || old.updating) old else old.copy(selectionMode = true, selectedIds = old.selectable.flatMap { it.ids }.toSet())
    }

    fun requestRemoval(groups: List<DownloadGroup>) {
        mutableState.update { old ->
            if (old.removing || old.updating || groups.isEmpty()) old else old.copy(pendingRemoval = groups)
        }
    }
    fun cancelRemoval() {
        if (!state.value.removing) mutableState.update { it.copy(pendingRemoval = emptyList()) }
    }

    fun confirmRemoval() {
        val current = state.value
        val groups = current.pendingRemoval
        if (groups.isEmpty() || current.removing || current.updating) return
        val ids = groups.map { it.id }.toSet()
        if (!current.selectable.flatMap { it.ids }.containsAll(ids)) {
            mutableState.update { it.copy(pendingRemoval = emptyList(), error = "下载记录已变化，请重新选择") }
            return
        }
        mutableState.update { it.copy(removing = true, showLoading = current.selectionMode, pendingRemoval = emptyList(), error = null) }
        viewModelScope.launch {
            val submitted = mutableSetOf<String>()
            try {
                withContext(Dispatchers.IO) {
                    for (group in groups) {
                        OfflineDownloads.removeGroup(context, group.parts)
                        submitted += group.id
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { showError(failure, "无法删除下载") }
            finally {
                mutableState.update { old ->
                    val pending = submitted.intersect(old.groups.map { it.id }.toSet())
                    old.copy(removing = false, showLoading = false, deletingIds = old.deletingIds + pending,
                        selectedIds = ids - submitted, selectionMode = current.selectionMode && submitted.size != ids.size,
                        progress = old.progress - pending,
                    ).pruneNavigation().pruneSelection()
                }
                rememberPage()
            }
        }
    }

    fun update(groups: List<DownloadGroup>, action: DownloadUpdate) {
        val current = state.value
        if (groups.isEmpty() || current.updating || current.removing) return
        if ((if (current.selectionMode) current.selectedRows.size else groups.size) > 1000) {
            mutableState.update { it.copy(error = "数量超过1000") }
            return
        }
        val dismissed = AtomicBoolean()
        updateDismissed = dismissed
        mutableState.update { it.copy(updating = true, showLoading = true, error = null) }
        viewModelScope.launch {
            var result = "更新失败"
            try {
                val success = withContext(Dispatchers.IO) {
                    val updated = updateDownloads(
                        groups, action, context, repository, settings.preferences.value.sponsorBlockServer, videoDanmaku, dismissed::get,
                    )
                    OfflineDownloads.refresh(context)
                    updated
                }
                if (success) result = "更新成功"
            } catch (cancelled: CancellationException) {
                result = "已取消"
                throw cancelled
            } catch (_: Exception) { result = "更新失败" }
            finally {
                updateDismissed = null
                mutableState.update { it.copy(updating = false, showLoading = false, selectionMode = false,
                    selectedIds = emptySet(), error = if (dismissed.get()) "已取消" else result) }
            }
        }
    }
    fun cancelUpdate() {
        val dismissed = updateDismissed ?: return
        if (dismissed.compareAndSet(false, true)) {
            mutableState.update { it.copy(showLoading = false, selectionMode = false, selectedIds = emptySet()) }
        }
    }

    fun pause(id: String) = groupOperation(id, "无法暂停下载") { group ->
        withContext(Dispatchers.IO) { group.parts.filterNot(OfflineDownload::complete).forEach { OfflineDownloads.pause(context, it) } }
    }
    fun resume(id: String) = groupOperation(id, "无法继续下载") { group ->
        for (entry in group.parts.filterNot(OfflineDownload::complete)) {
            if (entry.pendingPreparation) OfflineDownloads.resumePreparation(context, repository, videoDanmaku, entry)
            else if (entry.failed) OfflineDownloads.retry(context, repository, entry.id)
            else withContext(Dispatchers.Main.immediate) { OfflineDownloads.resume(context, entry.id) }
        }
    }
    private fun groupOperation(id: String, fallback: String, operation: suspend (DownloadGroup) -> Unit) {
        val current = mutableState.value
        val group = current.groups.firstOrNull { it.id == id } ?: return
        if (id in current.busyIds || id in current.deletingIds || group.removing) return
        mutableState.update { it.copy(busyIds = it.busyIds + id, error = null).pruneSelection() }
        viewModelScope.launch {
            try { operation(group) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { showError(failure, fallback) }
            finally { mutableState.update { it.copy(busyIds = it.busyIds - id) } }
        }
    }
    fun refreshProgress() {
        val groups = mutableState.value.groups
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            try {
                val positions = withContext(Dispatchers.IO) {
                    val byVideo = groups.map { it.first.cid }.distinct().associateWith { cid ->
                        OfflinePlaybackProgress.read(context, cid)?.takeIf { it >= 0 }
                    }
                    groups.mapNotNull { group -> byVideo[group.first.cid]?.let { group.id to it } }.toMap()
                }
                mutableState.update { old -> old.copy(progress = positions.filterKeys { id -> old.groups.any { it.id == id } }) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { showError(failure, "无法读取观看进度") }
        }
    }
    fun clearError() = mutableState.update { it.copy(error = null) }
    private fun showError(failure: Exception, fallback: String) = mutableState.update {
        it.copy(error = failure.message?.takeIf(String::isNotBlank) ?: fallback)
    }

    companion object {
        private const val MEDIA = "download_media"
        private const val PAGE = "download_page"
        private const val QUERY = "download_query"
        private const val SEARCH_TEXT = "download_search_text"
        private const val QUEUE = "download_queue"
        fun factory(context: Context, repository: BiliRepository, videoDanmaku: VideoDanmakuRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                    require(modelClass.isAssignableFrom(DownloadViewModel::class.java))
                    return DownloadViewModel(context.applicationContext, repository, videoDanmaku, extras.createSavedStateHandle()) as T
                }
            }
    }
}
