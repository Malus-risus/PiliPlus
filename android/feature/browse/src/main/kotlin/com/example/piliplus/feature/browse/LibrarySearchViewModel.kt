package com.example.piliplus.feature.browse

import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal fun BrowseItem.withLibraryPlayback(
    route: String, args: Map<String, String>, index: Int, enablePlayAll: Boolean,
): BrowseItem {
    val favorite = route == "favSearch" || route == "favoriteFolder"
    if (!favorite && route != "laterSearch" && route != "later") return this
    if (!favorite && ("seasonId" in arguments || "epid" in arguments || raw.flag("is_pgc") == true)) return this
    if (destination != "video" || (!enablePlayAll && route != "favSearch") ||
        arguments.containsKey("epId") || arguments["videoType"] == "pugv") return this
    val id = args[if (favorite) "mediaId" else "mid"]?.toLongOrNull()?.takeIf { it > 0 } ?: return this
    val oid = raw.number(if (favorite) "id" else "aid").takeIf { it > 0 } ?: return this
    return copy(arguments = (arguments - "viewLater") + buildMap {
        put("sourceType", if (favorite) "fav" else "watchLater")
        put("mediaId", id.toString())
        put("oid", oid.toString())
        put("favTitle", if (favorite) args["title"].orEmpty() else "稍后再看")
        args["count"]?.takeIf(String::isNotBlank)?.let { put("count", it) }
        put("desc", (if (favorite) args["pageDesc"] != "true" else args["asc"] == "true").toString())
        put("isContinuePlaying", (route == "favSearch" || index != 0).toString())
        if (route == "favoriteFolder") put("isOwner", args["isOwner"].orEmpty())
    })
}

internal fun BrowseState.firstPlayableLibraryItem(): BrowseItem? = items.firstOrNull {
    it.destination == "video" && (it.arguments["cid"]?.toLongOrNull() ?: 0L) > 0 &&
        "epId" !in it.arguments && it.arguments["videoType"] != "pugv" && it.raw.flag("is_pgc") != true
}

internal fun BrowseState.watchLaterStart(mid: Long, allCount: Int?): BrowseItem? {
    // Play All starts the queue without the row-specific continuation anchor.
    val first = items.firstOrNull { it.raw.number("cid") > 0 && it.raw.str("pgc_label").isEmpty() } ?: return null
    return first.copy(destination = "video", arguments = mapOf(
        "bvid" to first.raw.str("bvid"), "aid" to first.raw.str("aid"), "cid" to first.raw.str("cid"),
        "sourceType" to "watchLater", "mediaId" to mid.toString(), "favTitle" to "稍后再看",
        "count" to (allCount ?: -1).toString(), "desc" to filters["asc"].toBoolean().toString(),
    ))
}

internal fun BrowseItem.canQueueHistory(): Boolean {
    val business = arguments["business"].orEmpty()
    return business != "pgc" && business != "live" && !business.contains("article") &&
        raw.str("badge") != "番剧" && !raw.str("tag_name").contains("动画")
}

internal enum class LibraryEdit(val label: String) { COPY("复制"), MOVE("移动"), DELETE("移除") }

internal data class LibrarySelection(
    val checked: Set<BrowseItem> = emptySet(),
    val edit: LibraryEdit? = null,
    val folders: List<BrowseItem> = emptyList(),
    val working: Boolean = false,
    val notice: String? = null,
    val sorting: Boolean = false,
    val share: ReplyDraft? = null,
)

internal class LibrarySearchViewModel private constructor(
    repository: BiliRepository, private val main: BiliRepository, private val sharing: BrowseDynamicSource,
    private val scope: String, args: Map<String, String>, private val mid: Long?,
    private val detail: Boolean, source: BrowseDataSource,
) : BrowseViewModel(source, scope, args, mid, loadImmediately = detail || scope == "favorite") {
    private val library = BrowseLibrarySource(repository)
    private val folder = (args["mediaId"] ?: args["id"] ?: args["media_id"])?.toLongOrNull()
    private val ownerRequested = detail || args["isOwner"] == "true"
    val canEdit: Boolean
        get() = scope != "favoriteFolder" || (ownerRequested && folder != null && folder > 0 &&
            mid != null && mid > 0 && state.value.header?.metadata?.ownerMid == mid &&
            state.value.header?.id?.toLongOrNull() == folder)
    private val mutable = MutableStateFlow(LibrarySelection())
    val selection = mutable.asStateFlow()

    override fun discardItems(items: Set<BrowseItem>, moved: Boolean) {
        super.discardItems(items, moved)
        mutable.update { it.copy(checked = it.checked - items) }
    }

    fun select(items: Set<BrowseItem>) {
        val page = state.value
        if (mutable.value.working || mutable.value.sorting) return
        if (items.isNotEmpty() && (!canEdit || page.busy)) return
        if ((scope == "favoriteFolder" || scope == "later") && items.isNotEmpty() &&
            (page.loading || page.items.count { it in items } != items.size)) return
        mutable.value = LibrarySelection(checked = items.toSet())
    }

    fun selectAll() = select(state.value.items.toSet())

    fun toggleSelection(item: BrowseItem) {
        if ((scope == "history" || scope == "later") && (state.value.loading || item !in state.value.items)) return
        val checked = mutable.value.checked
        select(if (item in checked) checked - item else checked + item)
    }

    fun submitSearch(values: Map<String, String>) {
        resetSearchSelection()
        filters(values)
    }

    fun resetSearch() {
        resetSearchSelection()
        clearSearch()
    }

    private fun resetSearchSelection() {
        if (scope != "favorite") mutable.update { LibrarySelection(working = it.working) }
    }

    fun startSort() {
        val page = state.value
        if (scope == "favorite") {
            if (page.loading || page.error != null || mutable.value.working) return
            mutable.value = when {
                page.hasMore -> LibrarySelection(notice = "加载全部收藏夹再排序")
                page.items.isEmpty() -> return
                else -> LibrarySelection(sorting = true)
            }
            return
        }
        if (!detail || !canEdit || page.items.isEmpty() || page.loading || page.busy ||
            mutable.value.working || mutable.value.checked.isNotEmpty()) return
        val count = page.header?.raw?.number("media_count", page.totalResults?.toLong() ?: page.items.size.toLong()) ?: return
        mutable.value = if (count > 1000)
            LibrarySelection(notice = "内容太多啦！超过1000不支持排序")
        else LibrarySelection(sorting = true)
    }

    fun cancelSort() {
        if (!mutable.value.working) mutable.value = LibrarySelection()
    }

    fun shareDraft(draft: ReplyDraft?) {
        if (!mutable.value.working && detail) mutable.value = LibrarySelection(share = draft)
    }

    fun shareFailed(message: String) = mutable.update { it.copy(notice = message) }

    fun publishShare(publications: DynamicPublications?) {
        val current = mutable.value
        val draft = current.share ?: return
        val header = state.value.header ?: return
        if (current.working || mid == null || header.id.toLongOrNull() != folder || folder == null) return
        execute {
            val id = sharing.shareFolder(header, mid, draft)
            mutable.value = LibrarySelection(notice = "转发成功")
            if (id != null) publications?.created(mid, id, draft.message)
        }
    }

    fun saveSort(items: List<BrowseItem>, moves: String) {
        if (!mutable.value.sorting || mutable.value.working || !canEdit || folder == null || mid == null) return
        if (moves.isEmpty()) return cancelSort()
        val sorted = items.toList()
        val loaded = state.value.items
        if (sorted.isEmpty() || sorted.size > loaded.size || sorted.toSet() != loaded.take(sorted.size).toSet()) return
        execute {
            library.sortFolder(mid, folder, moves)
            applyFavoriteOrder(sorted)
            mutable.value = LibrarySelection(notice = "排序完成")
        }
    }

    fun saveFolderOrder(items: List<BrowseItem>) {
        if (scope != "favorite" || !mutable.value.sorting || mutable.value.working || mid == null) return
        val loaded = state.value.items
        val sorted = items.toList()
        if (sorted.isEmpty() || sorted.first() != loaded.firstOrNull() || sorted.size != loaded.size ||
            sorted.toSet() != loaded.toSet() || state.value.hasMore) return
        execute {
            library.sortFolders(mid, sorted)
            applyFavoriteOrder(sorted)
            mutable.value = LibrarySelection(notice = "排序完成")
        }
    }

    fun dismiss() {
        if (!mutable.value.working) mutable.update { it.copy(edit = null, folders = emptyList()) }
    }

    fun clearEditNotice() = mutable.update { it.copy(notice = null) }

    fun historyAction(item: BrowseItem, delete: Boolean) {
        if (scope != "history" || mutable.value.working || mutable.value.checked.isNotEmpty() ||
            item !in state.value.items) return
        if (delete) {
            deleteRows(listOf(item), reloadWhenEmpty = false)
            return
        }
        execute {
            val bvid = item.raw.textAt("history", "bvid")
            require(item.canQueueHistory() && bvid.isNotBlank()) { "视频标识缺失" }
            main.addWatchLater(bvid)
            mutable.value = LibrarySelection(notice = "yeah！稍后再看")
        }
    }

    fun removeLater(item: BrowseItem) {
        if (scope != "later" || mutable.value.working || state.value.busy) return
        deleteRows(listOf(item), reloadWhenEmpty = false)
    }

    private var visited = false

    fun visitTab(): Boolean {
        if (visited) return false
        visited = true
        refresh()
        return true
    }

    fun clearLater(type: Int?, tabs: List<LibrarySearchViewModel>) {
        if (scope != "later" || !visited || tabs.any { it.selection.value.working }) return
        val values = type?.let { mapOf("clean_type" to it.toString()) }.orEmpty()
        execute {
            val result = library.perform(BrowseAction("clearLater", scope, emptyMap(), values = values, currentMid = mid))
            tabs.filter { it.visited }.forEach { tab ->
                tab.resetSearchSelection()
                tab.refresh(clear = true)
            }
            mutable.update { it.copy(notice = result.message) }
        }
    }

    private fun deleteRows(items: List<BrowseItem>, reloadWhenEmpty: Boolean) {
        val rows = items.toSet()
        fun rowsAreCurrent(): Boolean {
            val page = state.value
            return !page.loading && page.items.count { it in rows } == rows.size
        }
        if (!rowsAreCurrent()) return
        execute(showFailure = ::rowsAreCurrent) {
            library.editSelection(scope, items, mid, null)
            if (!rowsAreCurrent()) return@execute
            discardItems(rows)
            if (reloadWhenEmpty && state.value.items.isEmpty() && state.value.hasMore) refresh(clear = true)
            val notice = if (scope == "later") "yeah！成功移除" else "已删除"
            mutable.update { it.copy(edit = null, notice = notice) }
        }
    }

    fun prepare(edit: LibraryEdit) {
        if (!canEdit || state.value.busy || mutable.value.working || mutable.value.checked.isEmpty()) return
        if (edit == LibraryEdit.DELETE) {
            mutable.update { it.copy(edit = edit) }
        } else if (scope != "history") {
            execute {
                val folders = library.destinations(mid ?: 0)
                if (folders.isNotEmpty()) mutable.update { it.copy(edit = edit, folders = folders) }
            }
        }
    }

    fun confirm(target: Long?) {
        val current = mutable.value
        val edit = current.edit ?: return
        if (!canEdit || state.value.busy || state.value.loading || current.working || current.checked.isEmpty()) return
        if (edit == LibraryEdit.DELETE && target != null) return
        if (edit != LibraryEdit.DELETE && (target == null || current.folders.none { it.id.toLongOrNull() == target })) return
        val items = state.value.items.filter { it in current.checked }
        if (items.size != current.checked.size) return
        if (scope == "history" || scope == "later" && edit == LibraryEdit.DELETE) {
            deleteRows(items, reloadWhenEmpty = true)
            return
        }
        execute {
            library.editSelection(scope, items, mid, folder, target, edit == LibraryEdit.COPY)
            if (edit != LibraryEdit.COPY) {
                discardItems(current.checked, moved = edit == LibraryEdit.MOVE)
                if (scope != "later" && state.value.items.isEmpty() && state.value.hasMore) refresh(clear = true)
            }
            val message = if (edit != LibraryEdit.DELETE) edit.label + "成功" else "取消收藏"
            mutable.value = LibrarySelection(notice = message)
        }
    }

    private fun execute(showFailure: () -> Boolean = { true }, action: suspend () -> Unit) {
        mutable.update { it.copy(working = true) }
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (showFailure()) mutable.update { it.copy(notice = failure.message ?: "操作失败") }
            } finally {
                mutable.update { it.copy(working = false) }
            }
        }
    }

    companion object {
        fun create(
            api: BiliApiClient, route: String, args: Map<String, String>, mid: Long?,
            dataSource: BrowseDataSource = BrowseDataSource.Unavailable,
            checksMain: Boolean = false,
        ): LibrarySearchViewModel {
            val scope = when (route) {
                "favorite" -> "favorite"
                "favSearch", "favoriteFolder" -> "favoriteFolder"
                "history", "historySearch" -> "history"
                "later", "laterSearch" -> "later"
                else -> error("未知搜索范围")
            }
            // Keep the results and any subsequent deletion bound to the same account.
            val path = when (scope) {
                "history" -> BiliEndpoints.searchHistory
                "later" -> BiliEndpoints.seeYouLater
                "favorite" -> BiliEndpoints.userFavFolder
                else -> BiliEndpoints.favResourceList
            }
            // Guarded pages verify the current roles at dispatch, including on delayed confirmation.
            val source = BiliRepository(if (checksMain) api else api.boundTo(path))
            val filters = when (route) {
                "favoriteFolder", "later", "history" -> args
                "favSearch" -> args.filterKeys { it == "mediaId" || it == "isOwner" } + ("searchType" to (args["type"] ?: "0"))
                else -> emptyMap()
            }
            val main = if (scope == "history" && !checksMain) {
                BiliRepository(api.boundTo(BiliEndpoints.toViewLater))
            } else source
            val reader = when {
                dataSource !== BrowseDataSource.Unavailable -> dataSource
                scope == "history" && !checksMain -> BiliBrowseDataSource(
                    BiliRepository(api.boundTo(BiliEndpoints.ab2c)), historyRepository = source)
                else -> BiliBrowseDataSource(source)
            }
            return LibrarySearchViewModel(source, main, BrowseDynamicSource(BiliRepository(api)), scope, filters, mid,
                route == "favoriteFolder", reader)
        }
    }
}
