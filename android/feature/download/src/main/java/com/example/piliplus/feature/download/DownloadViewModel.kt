package com.example.piliplus.feature.download

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.media3.common.util.UnstableApi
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

internal enum class DownloadFilter(val label: String) { ALL("全部"), DOWNLOADING("下载中"), COMPLETED("已完成") }

/** Combines media URL segments belonging to one CID, not separate video pages. */
@UnstableApi
internal data class DownloadGroup(val parts: List<OfflineDownload>) {
    val first: OfflineDownload get() = parts.first()
    val id: String get() = first.groupId
    val title: String get() = first.groupTitle
    val cover: String get() = parts.firstOrNull { it.cover.isNotBlank() }?.cover.orEmpty()
    val durationMs: Long get() = parts.firstOrNull { it.durationMs > 0 }?.durationMs ?: first.progressiveDurationsMs
        .takeIf { it.size == first.partCount && it.all { duration -> duration > 0 } }?.sum() ?: 0
    val complete: Boolean get() = parts.size == first.partCount && parts.all(OfflineDownload::complete)
    val failed: Boolean get() = parts.any(OfflineDownload::failed)
    val paused: Boolean get() = parts.all(OfflineDownload::paused)
    val bytes: Long get() = parts.sumOf(OfflineDownload::bytes)
    val totalBytes: Long get() = if (parts.size == first.partCount && parts.all { it.totalBytes > 0 })
        parts.sumOf(OfflineDownload::totalBytes) else -1
    val percent: Float get() = if (totalBytes > 0) (bytes.toDouble() / totalBytes * 100).toFloat()
        else (parts.sumOf { it.percent.coerceAtLeast(0f).toDouble() } / first.partCount).toFloat()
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
    val filter: DownloadFilter = DownloadFilter.ALL,
    val query: String = "",
    val selectionMode: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val busyIds: Set<String> = emptySet(),
    val deletingIds: Set<String> = emptySet(),
    val pendingRemoval: List<DownloadGroup> = emptyList(),
    val removing: Boolean = false,
    val progress: Map<String, Long> = emptyMap(),
    val error: String? = null,
) {
    val shownGroups: List<DownloadGroup> get() = groups.filter { group ->
        (filter == DownloadFilter.ALL || if (filter == DownloadFilter.COMPLETED) group.complete else !group.complete) &&
            downloadMatchesQuery(query, group.title, group.parts.map(OfflineDownload::title))
    }
    val selectableGroups: List<DownloadGroup> get() = shownGroups.filterNot { isBusy(it.id) }
    val allVisibleSelected: Boolean get() = selectableGroups.isNotEmpty() && selectableGroups.all { it.id in selectedIds }
    fun isBusy(id: String): Boolean = id in busyIds || id in deletingIds || groups.any { it.id == id && it.parts.any { part -> part.state == 5 } }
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
                    old.copy(groups = groups, deletingIds = old.deletingIds.intersect(ids), progress = old.progress.filterKeys { it in ids })
                        .pruneSelection()
                }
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
    private fun requestRemoval(ids: Set<String>) {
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
            else withContext(Dispatchers.IO) { OfflineDownloads.resume(context, entry.id) }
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
    fun resumeAll() = allOperation("无法继续下载") { OfflineDownloads.resumeAll(context) }
    private fun allOperation(fallback: String, operation: () -> Unit) {
        viewModelScope.launch {
            try { operation() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { showError(failure, fallback) }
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
