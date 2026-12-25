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
        put("desc", (favorite || args["asc"] == "true").toString())
        put("isContinuePlaying", (route == "favSearch" || index != 0).toString())
        if (route == "favoriteFolder") put("isOwner", args["isOwner"].orEmpty())
    })
}

internal fun BrowseState.firstPlayableLibraryItem(): BrowseItem? = items.firstOrNull {
    it.destination == "video" && (it.arguments["cid"]?.toLongOrNull() ?: 0L) > 0 &&
        "epId" !in it.arguments && it.arguments["videoType"] != "pugv" && it.raw.flag("is_pgc") != true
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
)

internal class LibrarySearchViewModel private constructor(
    repository: BiliRepository, private val main: BiliRepository,
    private val scope: String, args: Map<String, String>, private val mid: Long?,
) : BrowseViewModel(BiliBrowseDataSource(repository), scope, args, mid, loadImmediately = false) {
    private val library = BrowseLibrarySource(repository)
    private val folder = args["mediaId"]?.toLongOrNull()
    private val ownerRequested = args["isOwner"] == "true"
    val canEdit: Boolean
        get() = scope != "favoriteFolder" || (ownerRequested && folder != null && folder > 0 &&
            mid != null && mid > 0 && state.value.header?.metadata?.ownerMid == mid)
    private val mutable = MutableStateFlow(LibrarySelection())
    val selection = mutable.asStateFlow()

    fun select(items: Set<BrowseItem>) {
        if (!mutable.value.working && (items.isEmpty() || canEdit)) mutable.value = LibrarySelection(checked = items)
    }

    fun dismiss() {
        if (!mutable.value.working) mutable.update { it.copy(edit = null, folders = emptyList()) }
    }

    fun clearEditNotice() = mutable.update { it.copy(notice = null) }

    fun historyAction(item: BrowseItem, delete: Boolean) {
        if (scope != "history" || mutable.value.working || mutable.value.checked.isNotEmpty() ||
            item !in state.value.items) return
        execute {
            if (delete) {
                library.editSelection(scope, listOf(item), mid, null)
                discardItems(setOf(item))
                mutable.value = LibrarySelection(notice = "已删除")
            } else {
                val bvid = item.raw.textAt("history", "bvid")
                require(item.canQueueHistory() && bvid.isNotBlank()) { "视频标识缺失" }
                main.addWatchLater(bvid)
                mutable.value = LibrarySelection(notice = "yeah！稍后再看")
            }
        }
    }

    fun prepare(edit: LibraryEdit) {
        if (mutable.value.working || mutable.value.checked.isEmpty()) return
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
        if (!canEdit || current.working || current.checked.isEmpty()) return
        if (edit == LibraryEdit.DELETE && target != null) return
        if (edit != LibraryEdit.DELETE && (target == null || current.folders.none { it.id.toLongOrNull() == target })) return
        val items = state.value.items.filter { it in current.checked }
        if (items.size != current.checked.size) return
        execute {
            library.editSelection(scope, items, mid, folder, target, edit == LibraryEdit.COPY)
            if (edit != LibraryEdit.COPY) {
                discardItems(current.checked)
                if (state.value.items.isEmpty() && state.value.hasMore) refresh(clear = true)
            }
            val message = when {
                edit != LibraryEdit.DELETE -> edit.label + "成功"
                scope == "history" -> "已删除"
                scope == "later" -> "yeah！成功移除"
                else -> "取消收藏"
            }
            mutable.value = LibrarySelection(notice = message)
        }
    }

    private fun execute(action: suspend () -> Unit) {
        mutable.update { it.copy(working = true) }
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutable.update { it.copy(notice = failure.message ?: "操作失败") }
            } finally {
                mutable.update { it.copy(working = false) }
            }
        }
    }

    companion object {
        fun create(api: BiliApiClient, route: String, args: Map<String, String>, mid: Long?): LibrarySearchViewModel {
            val scope = when (route) {
                "favSearch" -> "favoriteFolder"
                "historySearch" -> "history"
                "laterSearch" -> "later"
                else -> error("未知搜索范围")
            }
            // Keep the results and any subsequent deletion bound to the same account.
            val path = if (scope == "history") BiliEndpoints.searchHistory else BiliEndpoints.favResourceList
            val source = BiliRepository(api.boundTo(path))
            val filters = if (scope == "favoriteFolder") {
                args.filterKeys { it == "mediaId" || it == "isOwner" } + ("searchType" to (args["type"] ?: "0"))
            } else emptyMap()
            val main = if (scope == "history") {
                BiliRepository(api.boundTo(BiliEndpoints.toViewLater))
            } else source
            return LibrarySearchViewModel(source, main, scope, filters, mid)
        }
    }
}
