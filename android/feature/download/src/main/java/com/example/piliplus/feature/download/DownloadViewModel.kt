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
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.feature.player.OfflineDownload
import com.example.piliplus.feature.player.OfflineDownloads
import com.example.piliplus.feature.player.PlaybackProgressStore
import java.util.Locale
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

internal enum class DownloadFilter(val label: String) { ALL("全部"), DOWNLOADING("正在缓存"), COMPLETED("已缓存") }

/** Combines media URL segments belonging to one CID, not separate video pages. */
@UnstableApi
internal data class DownloadGroup(val parts: List<OfflineDownload>) {
    val first: OfflineDownload get() = parts.first()
    val id: String get() = first.groupId
    val title: String get() = first.pageTitle.ifBlank { first.groupTitle }
    val cover: String get() = parts.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty()
    val durationMs: Long get() = parts.firstOrNull { it.durationMs > 0 }?.durationMs ?: first.progressiveDurationsMs
        .takeIf { it.size == first.partCount && it.all { duration -> duration > 0 } }?.sum() ?: 0
    val complete: Boolean get() = parts.size == first.partCount && parts.sortedBy(OfflineDownload::partIndex).withIndex().all { (index, part) -> part.complete && part.partIndex == index && part.partCount == first.partCount && part.cid == first.cid && part.bvid == first.bvid }
    val failed: Boolean get() = parts.any(OfflineDownload::failed)
    val paused: Boolean get() = downloadPartsPaused(parts.map(OfflineDownload::state), parts.any(OfflineDownload::globallyPaused))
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
    127 -> "8K"; 126 -> "杜比视界"; 125 -> "HDR"; 120 -> "4K"; 116 -> "1080P60"; 112 -> "1080P+"
    80 -> "1080P"; 74 -> "720P60"; 64 -> "720P"; 32 -> "480P"; 16 -> "360P"
    else -> fallback
}

@UnstableApi
internal data class DownloadPageGroup(val id: String, val groups: List<DownloadGroup>) {
    val first: OfflineDownload get() = groups.first().first
    val title: String get() = first.videoTitle.ifBlank { first.groupTitle }
    val cover: String get() = groups.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty()
}

@UnstableApi
internal data class DownloadMediaGroup(val id: String, val pages: List<DownloadPageGroup>) {
    val first: OfflineDownload get() = pages.first().first
    val title: String get() = first.collectionTitle.ifBlank { pages.first().title }
    val cover: String get() = first.collectionCover.ifBlank { pages.first().cover }
    val groups: List<DownloadGroup> get() = pages.flatMap(DownloadPageGroup::groups)
}

@UnstableApi
internal fun downloadMediaGroups(groups: List<DownloadGroup>): List<DownloadMediaGroup> =
    groups.groupBy { it.first.mediaId }.map { (mediaId, media) ->
        DownloadMediaGroup(mediaId, media.groupBy { it.first.pageId }.map { (pageId, pages) ->
            DownloadPageGroup(pageId, pages.sortedBy { it.first.sortKey })
        })
    }

internal fun downloadMatchesQuery(query: String, groupTitle: String, partTitles: List<String>): Boolean =
    query.isBlank() || groupTitle.contains(query, ignoreCase = true) || partTitles.any { it.contains(query, ignoreCase = true) }

internal data class DownloadWatchProgress(val label: String, val fraction: Float?)

internal fun downloadWatchProgress(positionMs: Long?, durationMs: Long): DownloadWatchProgress? {
    val position = positionMs?.takeIf { it >= 0 }
    if (durationMs <= 0) return position?.let { DownloadWatchProgress("已观看 ${downloadTimeText(it)}", null) }
    if (position == null) return DownloadWatchProgress(downloadTimeText(durationMs), null)
    val label = if (position >= durationMs - 400) "已看完" else "${downloadTimeText(position)}/${downloadTimeText(durationMs)}"
    return DownloadWatchProgress(label, (position.toDouble() / durationMs).toFloat().coerceIn(0f, 1f))
}

private fun downloadTimeText(milliseconds: Long): String {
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
    val filter: DownloadFilter = DownloadFilter.ALL,
    val query: String = "",
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val busyIds: Set<String> = emptySet(),
    val deletingIds: Set<String> = emptySet(),
    val pendingRemoval: List<DownloadGroup> = emptyList(),
    val removing: Boolean = false,
    val bulkBusy: Boolean = false,
    val progress: Map<String, Long> = emptyMap(),
    val error: String? = null,
) {
    val shownGroups: List<DownloadGroup> get() = groups.filter { group ->
        (mediaId == null || group.first.mediaId == mediaId) && (pageId == null || group.first.pageId == pageId) &&
            (filter == DownloadFilter.ALL || if (filter == DownloadFilter.COMPLETED) group.complete else !group.complete) &&
            downloadMatchesQuery(query, group.first.videoTitle, group.parts.map { it.pageTitle + " " + it.title })
    }
    val shownMedia: List<DownloadMediaGroup> get() = downloadMediaGroups(shownGroups)
    val currentTitle: String? get() = groups.firstOrNull { it.first.pageId == pageId }?.first?.videoTitle
        ?: groups.firstOrNull { it.first.mediaId == mediaId }?.first?.let { it.collectionTitle.ifBlank { it.videoTitle } }
    val selectableGroups: List<DownloadGroup> get() = shownGroups.filterNot { isBusy(it.id) }
    val allVisibleSelected: Boolean get() = selectableGroups.isNotEmpty() && selectableGroups.all { it.id in selectedIds }
    fun isBusy(id: String): Boolean = bulkBusy || id in busyIds || id in deletingIds || groups.any { it.id == id && it.parts.any { part -> part.state == Download.STATE_REMOVING } }
    fun pruneNavigation(): DownloadUiState = copy(
        mediaId = mediaId?.takeIf { id -> groups.any { it.first.mediaId == id } },
        pageId = pageId?.takeIf { id -> groups.any { it.first.pageId == id } },
    )
    fun pruneSelection(): DownloadUiState = copy(selectedIds = selectedIds.intersect(selectableGroups.map(DownloadGroup::id).toSet()))
}

@UnstableApi
internal class DownloadViewModel private constructor(
    private val context: Context,
    private val repository: BiliRepository,
    private val progressStore: PlaybackProgressStore?,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val mutableState = MutableStateFlow(DownloadUiState(
        mediaId = savedStateHandle[MEDIA], pageId = savedStateHandle[PAGE],
        query = savedStateHandle.get<String>(QUERY).orEmpty(),
        filter = DownloadFilter.entries.firstOrNull { it.name == savedStateHandle.get<String>(FILTER) } ?: DownloadFilter.ALL,
    ))
    val state: StateFlow<DownloadUiState> = mutableState.asStateFlow()
    private var progressJob: Job? = null

    init {
        viewModelScope.launch {
            OfflineDownloads.entries.collect { entries ->
                val groups = entries.groupBy(OfflineDownload::groupId).values.map { DownloadGroup(it.sortedBy(OfflineDownload::partIndex)) }
                val previous = mutableState.value.groups.map { it.id to (it.first.bvid to it.first.cid) }
                val ids = groups.map(DownloadGroup::id).toSet()
                mutableState.update { old ->
                    val next = old.copy(groups = groups, deletingIds = old.deletingIds.intersect(ids), progress = old.progress.filterKeys { it in ids })
                    (if (groups.isNotEmpty() || old.groups.isNotEmpty()) next.pruneNavigation() else next).pruneSelection()
                }
                savedStateHandle[MEDIA] = state.value.mediaId
                savedStateHandle[PAGE] = state.value.pageId
                if (previous != groups.map { it.id to (it.first.bvid to it.first.cid) }) refreshProgress()
            }
        }
        viewModelScope.launch {
            try { OfflineDownloads.manager(context) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { showError(failure, "无法读取下载") }
            var ticks = 0
            while (isActive) {
                try { withContext(Dispatchers.IO) { OfflineDownloads.refresh(context) } }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { showError(failure, "无法读取下载") }
                if (++ticks % 5 == 0) refreshProgress()
                delay(1000)
            }
        }
    }

    fun openMedia(id: String) {
        savedStateHandle[MEDIA] = id; savedStateHandle[PAGE] = null
        mutableState.update { it.copy(mediaId = id, pageId = null).pruneSelection() }
    }
    fun openPage(id: String) {
        savedStateHandle[PAGE] = id
        mutableState.update { it.copy(pageId = id).pruneSelection() }
    }
    fun back() {
        if (state.value.pageId != null) {
            savedStateHandle[PAGE] = null
            mutableState.update { it.copy(pageId = null).pruneSelection() }
        } else {
            savedStateHandle[MEDIA] = null
            mutableState.update { it.copy(mediaId = null).pruneSelection() }
        }
    }
    fun toggleGroups(ids: Set<String>, start: Boolean = false) = mutableState.update { old ->
        val selectable = ids.intersect(old.selectableGroups.map(DownloadGroup::id).toSet())
        if (old.removing || selectable.isEmpty()) old else old.copy(selectionMode = true,
            selectedIds = if (!start && selectable.all { it in old.selectedIds }) old.selectedIds - selectable else old.selectedIds + selectable)
    }

    fun setQuery(query: String) {
        savedStateHandle[QUERY] = query
        mutableState.update { it.copy(query = query).pruneSelection() }
    }
    fun setFilter(filter: DownloadFilter) {
        savedStateHandle[FILTER] = filter.name
        mutableState.update { it.copy(filter = filter).pruneSelection() }
    }
    fun startSelection(id: String? = null) {
        mutableState.update { old ->
            if (old.removing || old.selectableGroups.isEmpty() || (id != null && old.selectableGroups.none { it.id == id })) old
            else old.copy(selectionMode = true, selectedIds = if (id == null) old.selectedIds else old.selectedIds + id)
        }
    }
    fun toggleSelection(id: String) {
        mutableState.update { old ->
            if (old.removing || old.selectableGroups.none { it.id == id }) old
            else old.copy(selectionMode = true, selectedIds = if (id in old.selectedIds) old.selectedIds - id else old.selectedIds + id)
        }
    }
    fun selectAll() = mutableState.update { old ->
        if (old.removing) old else old.copy(selectionMode = true,
            selectedIds = if (old.allVisibleSelected) emptySet() else old.selectableGroups.map(DownloadGroup::id).toSet())
    }
    fun cancelSelection() {
        if (!mutableState.value.removing) mutableState.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
    }
    fun requestRemoval(id: String) = requestRemoval(setOf(id))
    fun requestSelectedRemoval() = requestRemoval(mutableState.value.selectedIds)
    fun requestRemoval(ids: Set<String>) {
        mutableState.update { old ->
            if (old.removing) old else old.copy(pendingRemoval = old.selectableGroups.filter { it.id in ids })
        }
    }
    fun cancelRemoval() {
        if (!mutableState.value.removing) mutableState.update { it.copy(pendingRemoval = emptyList()) }
    }
    fun confirmRemoval() {
        val groups = mutableState.value.pendingRemoval
        if (groups.isEmpty() || mutableState.value.removing) return
        val ids = groups.map(DownloadGroup::id).toSet()
        mutableState.update { it.copy(removing = true, deletingIds = it.deletingIds + ids, error = null) }
        viewModelScope.launch {
            val removed = mutableSetOf<String>()
            try {
                for (group in groups) {
                    val currentParts = mutableState.value.groups.firstOrNull { it.id == group.id }?.parts.orEmpty()
                    withContext(Dispatchers.IO) {
                        (group.parts + currentParts).distinctBy(OfflineDownload::id).forEach { OfflineDownloads.remove(context, it.id) }
                    }
                    if (group.first.cid > 0) {
                        OfflineDownloads.clearWatchProgress(context, group.first.cid)
                    }
                    removed += group.id
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { showError(failure, "无法删除下载") }
            finally {
                mutableState.update { old -> old.copy(
                    removing = false, pendingRemoval = emptyList(),
                    deletingIds = old.deletingIds - (ids - removed), selectedIds = old.selectedIds - removed,
                    selectionMode = old.selectionMode && removed.size != groups.size,
                ).pruneSelection() }
            }
        }
    }
    fun pause(id: String) = groupOperation(id, "无法暂停下载") { group ->
        withContext(Dispatchers.IO) { group.parts.filterNot(OfflineDownload::complete).forEach { OfflineDownloads.pause(context, it.id) } }
    }
    fun resume(id: String) = groupOperation(id, "无法继续下载") { group ->
        for (entry in group.parts.filterNot(OfflineDownload::complete)) {
            if (entry.failed) OfflineDownloads.retry(context, repository, entry.id)
            else withContext(Dispatchers.Main.immediate) { OfflineDownloads.resume(context, entry.id) }
        }
    }
    private fun groupOperation(id: String, fallback: String, operation: suspend (DownloadGroup) -> Unit) {
        val current = mutableState.value
        val group = current.groups.firstOrNull { it.id == id } ?: return
        if (current.isBusy(id)) return
        mutableState.update { it.copy(busyIds = it.busyIds + id, error = null).pruneSelection() }
        viewModelScope.launch {
            try { operation(group) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { showError(failure, fallback) }
            finally { mutableState.update { it.copy(busyIds = it.busyIds - id) } }
        }
    }
    fun pauseAll() = allOperation("无法暂停下载") { OfflineDownloads.pauseAll(context) }
    fun resumeAll() = allOperation("无法继续下载") {
        OfflineDownloads.resumeAll(context)
        for (group in state.value.groups.filterNot(DownloadGroup::complete)) {
            if (group.id in state.value.deletingIds || group.id in state.value.busyIds) continue
            for (part in group.parts.filterNot(OfflineDownload::complete)) {
                if (part.failed) OfflineDownloads.retry(context, repository, part.id)
                else OfflineDownloads.resume(context, part.id)
            }
        }
    }
    private fun allOperation(fallback: String, operation: suspend () -> Unit) {
        if (state.value.bulkBusy) return
        mutableState.update { it.copy(bulkBusy = true) }
        viewModelScope.launch {
            try { operation() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { showError(failure, fallback) }
            finally { mutableState.update { it.copy(bulkBusy = false) } }
        }
    }

    fun refreshProgress() {
        val groups = mutableState.value.groups
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            try {
                val positions = withContext(Dispatchers.IO) {
                    val byVideo = groups.map { it.first.cid }.distinct().associateWith { cid ->
                        OfflineDownloads.watchProgress(context, cid)?.takeIf { it >= 0 }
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
        private const val FILTER = "download_filter"
        fun factory(context: Context, repository: BiliRepository, progressStore: PlaybackProgressStore?): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                    require(modelClass.isAssignableFrom(DownloadViewModel::class.java))
                    return DownloadViewModel(context.applicationContext, repository, progressStore, extras.createSavedStateHandle()) as T
                }
            }
    }
}
