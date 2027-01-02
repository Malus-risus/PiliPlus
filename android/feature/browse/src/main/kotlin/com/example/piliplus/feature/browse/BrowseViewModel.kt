package com.example.piliplus.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

open class BrowseViewModel(
    private val source: BrowseDataSource,
    private val route: String,
    arguments: Map<String, String>,
    private val currentMid: Long?,
    loadImmediately: Boolean = true,
) : ViewModel() {
    internal val arguments = arguments.toMap()
    // Only a watch-later tab owns a count. Search results have no tab label.
    private val laterTab = route == "later" && "viewed" in arguments
    private val initialFilters = when (route) {
        "replyDetail" -> arguments + ("threadSort" to source.initialReplySort(detail = true).toString())
        "reply" -> if (arguments["sort"].isNullOrBlank()) {
            arguments + ("sort" to source.initialReplySort(detail = false).toString())
        } else arguments.toMap()
        else -> arguments.toMap()
    }
    private val mutableState = MutableStateFlow(BrowseState(filters = initialFilters))
    private val drafts = mutableMapOf<String?, ReplyDraft>()
    internal val replyReport = ReplyReportState()
    private val mutableEditor = MutableStateFlow<ReplyDraft?>(null)
    internal val editor = mutableEditor.asStateFlow()
    internal val originalBody = if (route == "dynamicEditor") try {
        dynamicBody(arguments)
    } catch (_: IllegalArgumentException) {
        null
    } else null
    internal val originalPictures = try {
        if (route == "dynamicEditor" && !arguments["id"].isNullOrBlank()) editPictures(arguments["editPics"])
        else emptyList()
    } catch (_: IllegalArgumentException) {
        null
    }
    val state: StateFlow<BrowseState> = mutableState.asStateFlow()
    val capabilities: Set<String> get() = source.capabilities
    val preferences: BrowsePreferences get() = source.preferences
    internal val replySettings get() = source.replySettings
    private var loadJob: Job? = null
    internal val dynamicList = route == "dynamic" || route == "topic" || route == "memberSearch"
    internal val opensPosts = dynamicList || route == "memberDynamics" || route == "dynamicDetail" || route == "whisperDetail"
    private var opening: Job? = null
    private var failedCursor: Map<String, String>? = null
    internal var replyTargetShown = false
    private var threadDelay: Job? = null
    private var resumeThreadOnRetry = false
    private var nextPage = 1
    private var nextRowId = 0L
    private val sectionJobs = mutableMapOf<String, Job>()
    private val topicWrites = mutableMapOf<String, Job>()
    private val sectionGenerations = mutableMapOf<String, Int>()
    private var generation = 0
    private val replyStore = if (route == "dynamicDetail") ViewModelStore() else null
    internal var dynamicReplies: BrowseViewModel? = null
        private set
    internal var detailTabs: DynamicDetailTabs? = null
        private set
    private var subjectClosed = false
    private val mutableNavigation = MutableStateFlow<Pair<String, Map<String, String>>?>(null)
    val navigation: StateFlow<Pair<String, Map<String, String>>?> = mutableNavigation.asStateFlow()

    init {
        if (loadImmediately && route != "dynamicEditor") refresh()
    }

    protected open fun discardItems(items: Set<BrowseItem>, moved: Boolean = false) {
        if (route == "blacklist") {
            generation++
            loadJob?.cancel()
        }
        mutableState.update { old ->
            val remaining = old.items.filterNot { it in items }
            // LaterController updates tab counts on deletion. RequestUtils moves only the rows.
            if (laterTab && !moved) {
                val removed = old.items.size - remaining.size
                return@update old.copy(items = remaining, totalResults = old.totalResults?.minus(removed)?.coerceAtLeast(0))
            }
            if (route == "blacklist") {
                val total = old.totalResults?.minus(old.items.size - remaining.size)?.coerceAtLeast(0)
                return@update old.copy(items = remaining, loadingMore = false, totalResults = total,
                    hasMore = old.hasMore && (total == null || remaining.size < total))
            }
            val header = old.header
            if (route != "favoriteFolder" || header == null) return@update old.copy(items = remaining)
            val removed = old.items.size - remaining.size
            val count = (header.raw.number("media_count") - removed).coerceAtLeast(0)
            val info = JsonObject(header.raw + ("media_count" to JsonPrimitive(count)))
            old.copy(items = remaining, totalResults = old.totalResults?.minus(removed)?.coerceAtLeast(0),
                header = header.copy(raw = info, subtitle = favoriteFolderSubtitle(info)))
        }
    }

    protected fun applyFavoriteOrder(sorted: List<BrowseItem>) {
        // Another page may have arrived while the user was saving the loaded prefix.
        mutableState.update { old -> old.copy(items = sorted + old.items.drop(sorted.size)) }
    }

    internal fun unfoldDynamic(item: BrowseItem) {
        val current = state.value
        if (route != "dynamic" || item.kind != BrowseKind.Dynamic || item.hiddenDynamic) return
        val modules = item.raw.obj("modules")
        val ids = modules.obj("module_fold")["ids"] as? JsonArray ?: return
        val index = current.items.indexOfFirst { it === item }
        if (index < 0 || ids.size > current.items.lastIndex - index) return
        val rows = current.items.toMutableList()
        // Filtering or deletion can put an unrelated hidden post in the original range.
        ids.forEachIndexed { offset, id ->
            val position = index + 1 + offset
            val row = rows[position]
            if (row.kind != BrowseKind.Dynamic || row.id.isBlank() || row.id != (id as? JsonPrimitive)?.content) return
            rows[position] = row.copy(raw = JsonObject(row.raw + ("visible" to JsonPrimitive(true))))
        }
        rows[index] = item.copy(raw = JsonObject(item.raw + ("modules" to JsonObject(modules - "module_fold"))))
        mutableState.value = current.copy(items = rows)
    }

    internal fun temporarilyBlockDynamic(item: BrowseItem, filters: DynamicFeedFilters) {
        val current = state.value
        if (item.kind != BrowseKind.Dynamic || current.items.none { it === item }) return
        val mid = item.raw.obj("modules").obj("module_author").number("mid")
        if (mid <= 0) return
        filters.hide(mid)
        val remove = route == "dynamic" && current.filters["type"] != "up"
        mutableState.value = current.copy(items = if (remove) current.items.filterNot { it === item } else current.items,
            notice = "已临时屏蔽${item.title}($mid)，重启恢复")
    }

    // Flutter reads both switches when constructing ItemModulesModel, before the row becomes visible.
    private fun snapshotRow(item: BrowseItem): BrowseItem {
        val row = snapshotBrowseItem(item)
        if (row.kind != BrowseKind.Dynamic) return row
        val modules = row.raw["modules"] as? JsonObject ?: return row
        val prefs = source.dynamicSettings
        var visible: Map<String, JsonElement> = modules
        if (!prefs.bool("showDynDispute") && "module_dispute" in modules) visible = visible - "module_dispute"
        if (!prefs.bool("showDynInteraction", true) && "module_interaction" in modules) visible = visible - "module_interaction"
        return if (visible === modules) row else row.copy(raw = JsonObject(row.raw + ("modules" to JsonObject(visible))))
    }

    internal fun insertPublishedDynamic(author: Long, item: BrowseItem) {
        if (route != "dynamic" || currentMid != author || (state.value.filters["type"] ?: "all") != "all") return
        val inserted = snapshotRow(item).copy(rowId = ++nextRowId)
        mutableState.update { old ->
            // A refresh already in flight still owns its eventual replacement list or error.
            old.copy(items = listOf(inserted) + old.items, error = null, hasMore = old.hasMore || old.error != null)
        }
    }

    fun clearSearch() {
        cancelOpen()
        generation++
        loadJob?.cancel()
        mutableState.value = BrowseState(filters = arguments, hasMore = false)
    }

    fun filters(values: Map<String, String>) {
        if (state.value.showThread) return
        if (route == "liveHome" && (state.value.loading || state.value.loadingMore)) return
        if (route == "favoriteFolder" && state.value.busy) return
        if (route == "reply" && state.value.featuredReplies && "sort" in values) return
        mutableState.update {
            val changedArea = "area_id" in values || "parent_area_id" in values
            it.copy(filters = it.filters + values,
                sections = if (changedArea) it.sections.filterNot { section -> section.id == "liveTags" } else it.sections)
        }
        if (route == "liveHome") beginRefresh(clear = false, liveSelection = true)
        else refresh(clear = route != "following" || "keyword" !in values)
    }

    internal fun selectWeeklyEdition(number: Long) {
        val current = state.value
        val header = current.header ?: return
        if (route != "popularWeekly" || current.loading || current.error != null ||
            header.arguments["number"]?.toLongOrNull() == number ||
            header.raw.list("series_list").none { it.weeklyEditionNumber() == number }
        ) return
        filters(mapOf("number" to number.toString()))
    }

    fun refresh(clear: Boolean = false) = beginRefresh(clear, liveSelection = false)

    internal fun applyFavoriteFolderResult(result: Map<String, String>): Boolean {
        if (route != "favorite" && route != "favoriteFolder") return true
        val oldState = state.value
        if (oldState.loading || oldState.loadingMore || route == "favoriteFolder" && oldState.header == null) return false
        val deleted = result["deletedFolderId"]
        if (deleted != null) {
            if (route == "favorite") mutableState.update { old ->
                val items = old.items.filterNot { it.kind == BrowseKind.Folder && it.id == deleted }
                old.copy(items = items, totalResults = old.totalResults?.minus(old.items.size - items.size)?.coerceAtLeast(0))
            }
            return true
        }
        val raw = result["folder"] ?: return true
        val folder = (runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject) ?: return true
        val id = folder.str("id").ifBlank { folder.str("media_id") }
        if (id.toLongOrNull()?.let { it > 0 } != true) return true
        mutableState.update { old ->
            if (route == "favorite") {
                val items = old.items.filterNot { it.kind == BrowseKind.Folder && it.id == id }.toMutableList()
                val item = BrowseParsers.folder(JsonObject(folder + ("id" to JsonPrimitive(id))))
                items.add(minOf(items.size, 1), item)
                old.copy(items = items, error = null, totalResults = old.totalResults?.plus(items.size - old.items.size))
            } else {
                val header = old.header?.takeIf { it.id == id && currentMid != null && it.metadata.ownerMid == currentMid }
                    ?: return@update old
                val info = JsonObject(header.raw + folder + ("id" to JsonPrimitive(id)))
                old.copy(header = header.copy(
                    title = info.str("title"), subtitle = favoriteFolderSubtitle(info),
                    cover = secureImage(info.str("cover")), content = info.str("intro"), raw = info,
                ), totalResults = info.str("media_count").toIntOrNull() ?: old.totalResults)
            }
        }
        return true
    }

    private fun beginRefresh(clear: Boolean, liveSelection: Boolean) {
        if (state.value.showThread) return
        // A vote panel loads once per owner. Only a failed initial read can be retried.
        if (route == "vote" && (state.value.loading || state.value.header != null)) return
        if ((route == "favoriteFolder" || route == "blacklist") && state.value.busy) return
        if (opensPosts) cancelOpen()
        threadDelay?.cancel()
        resumeThreadOnRetry = false
        failedCursor = null
        loadJob?.cancel()
        sectionJobs.values.forEach { it.cancel() }
        sectionJobs.clear()
        generation += 1
        nextPage = 1
        subjectClosed = false
        mutableState.update {
            it.copy(
                loading = true, loadingMore = false, error = null, page = 1,
                fetchingThread = false, threadConfirmation = false, replyTree = null,
                foldToken = null, foldText = null, replyTitle = null,
                inputDisabled = false, rootText = null,
                removedReplies = emptyList(),
                filters = if (route == "searchResult" && generation > 1) it.filters + ("initialized" to "true")
                    else it.filters,
                cursor = emptyMap(), hasMore = true,
                items = if (clear) emptyList() else it.items,
                header = if (clear && route != "favoriteFolder") null else it.header,
                lastRecommendAt = if (clear) null else it.lastRecommendAt,
                sections = it.sections.map { section -> section.copy(loading = false) },
            )
        }
        if (route == "whisper") sectionJobs["feedUnread"] = viewModelScope.launch {
            val requested = generation
            try {
                val counts = source.feedUnread()
                if (generation == requested) mutableState.update { it.copy(feedUnread = counts) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (generation == requested) mutableState.update { it.copy(notice = failure.message ?: "加载失败，请重试") }
            }
        }
        // Flutter starts a topic without an offset and explicitly clears it on refresh or sort.
        val cursor = if (route == "topic" && generation > 1) mapOf("offset" to "") else emptyMap()
        load(1, cursor, append = false, liveSelection = liveSelection)
        val request = request(1, emptyMap())
        source.sectionIds(request).forEach { id ->
            // LiveController queries the top only on refresh, retaining it during area/tag selection.
            if (!(liveSelection && id == "liveTop")) loadSection(id, request, append = false)
        }
    }

    internal fun clearUnread(key: String) {
        mutableState.update { it.copy(feedUnread = it.feedUnread - key) }
    }

    internal fun missingReplyParent() = mutableState.update { it.copy(notice = "评论可能已被删除") }

    internal fun toggleThread() {
        if (route != "replyDetail" || !arguments["dialog"].isNullOrBlank()) return
        val current = state.value
        when {
            current.threadReady -> mutableState.update { it.copy(showThread = !it.showThread) }
            current.fetchingThread -> mutableState.update { it.copy(notice = "正在拉取评论，请稍后") }
            current.loading || current.error != null -> return
            current.foldToken != null -> startThread()
            !current.hasMore -> finishThread()
            current.totalResults?.let { (it.toLong() + 19) / 20 - current.page < 5 } == true -> startThread()
            else -> mutableState.update { it.copy(threadConfirmation = true) }
        }
    }

    internal fun confirmThread(accepted: Boolean) {
        if (!state.value.threadConfirmation) return
        mutableState.update { it.copy(threadConfirmation = false) }
        if (accepted && state.value.error == null) startThread()
    }

    private fun startThread() {
        if (!state.value.hasMore && state.value.foldToken == null) return finishThread()
        mutableState.update { it.copy(fetchingThread = true) }
        loadMore()
    }

    private fun finishThread() {
        mutableState.update { current ->
            val root = current.threadRoot
            val rows = if (root == null) current.items else current.items.subList(1, current.items.size)
            val rootId = root?.id ?: rows.firstOrNull()?.arguments?.get("root") ?: arguments["root"]
            val tree = if (rootId.isNullOrBlank() || rows.isEmpty()) null else
                ReplyTree.build(rootId, rows, current.removedReplies, replySettings.foldDepth)
            current.copy(fetchingThread = false, replyTree = tree, showThread = tree != null)
        }
    }

    internal fun toggleCollapse(id: String) {
        mutableState.update { if (it.showThread) it.copy(replyTree = it.replyTree?.toggle(id)) else it }
    }

    internal fun loadMoreSearch(query: String) {
        val current = state.value
        if ((route != "following" && route != "later") || "keyword" !in current.filters || !current.hasMore ||
            current.loading || current.loadingMore) return
        // Flutter samples the editor on last-row entry, even after the user backspaces to empty.
        mutableState.value = current.copy(filters = current.filters + ("keyword" to query))
        loadMore()
    }

    fun loadMore() {
        val state = mutableState.value
        if (state.hasMore) appendPage(state.cursor) else if (state.fetchingThread) loadFold()
    }

    internal fun loadFold() {
        val token = state.value.foldToken ?: return
        appendPage(mapOf("fold" to token))
    }

    internal fun loadTopicFold(item: BrowseItem) {
        if (route == "topic" && item.isTopicFold && state.value.items.any { it === item }) {
            appendPage(mapOf("fold" to requireNotNull(item.rowId).toString()))
        }
    }

    private fun appendPage(cursor: Map<String, String>) {
        val current = state.value
        if (current.loading || current.loadingMore || current.showThread || current.threadConfirmation) return
        threadDelay?.cancel()
        threadDelay = null
        mutableState.update { it.copy(loadingMore = true, error = null) }
        load(nextPage, cursor, append = true)
    }

    private fun load(page: Int, cursor: Map<String, String>, append: Boolean, liveSelection: Boolean = false) {
        val requestGeneration = generation
        val request = request(page, cursor)
        val replies = route == "reply" || route == "replyDetail"
        val folded = replies && "fold" in cursor
        val topicFold = route == "topic" && "fold" in cursor
        val folder = route == "favoriteFolder"
        loadJob = viewModelScope.launch {
            try {
                val result = source.load(request)
                ensureActive()
                if (generation != requestGeneration) return@launch
                failedCursor = null
                // Equal posts and fold labels can occur on multiple pages. Keep identity out of navigation arguments.
                val keyed = dynamicList || result.retainDuplicates &&
                    (folder || route == "history" || route == "later" ||
                        route == "message" || route == "blacklist" || route == "following")
                val incoming = result.items.map { item ->
                    val row = snapshotRow(item)
                    if (keyed || row.kind == BrowseKind.Dynamic) row.copy(rowId = ++nextRowId) else row
                }
                if (topicFold) {
                    // Pagination may already have put more cards after the tapped fold.
                    val target = cursor.getValue("fold").toLong()
                    mutableState.update { old ->
                        val index = old.items.indexOfFirst { it.rowId == target && it.isTopicFold }
                        val items = if (index < 0 || incoming.isEmpty()) old.items
                            else old.items.take(index) + incoming + old.items.drop(index + 1)
                        old.copy(loadingMore = false, items = items)
                    }
                    return@launch
                }
                if (!append && replyStore != null) {
                    val post = incoming.singleOrNull()
                    bindDynamicReplies(post)
                    if (result.suppliedDynamic && dynamicReplies == null && post != null && post.id.isNotBlank()) {
                        // Flutter shows the supplied post immediately and only looks up its missing reply subject.
                        mutableState.update { it.copy(items = incoming, hasMore = false) }
                        val resolved = source.load(request.copy(arguments = mapOf("id" to post.id), filters = emptyMap()))
                            .items.singleOrNull()
                        ensureActive()
                        if (generation != requestGeneration) return@launch
                        if (resolved?.id == post.id) bindDynamicReplies(resolved)
                        mutableState.update { it.copy(loading = false) }
                        return@launch
                    }
                }
                if (!folded && result.advancePage) nextPage = result.nextPage ?: (page + 1)
                mutableState.update { old ->
                    val saved = !append && result.endless && result.items.isNotEmpty() &&
                        preferences.saveLastRecommend && old.items.isNotEmpty()
                    val items = when {
                        append && incoming.isEmpty() -> old.items
                        append && (result.endless || result.retainDuplicates || folder) -> old.items + incoming
                        append -> (old.items + incoming).distinctBy { it.kind to it.id }
                        saved -> incoming + if (old.items.size > 200) old.items.take(50) else old.items
                        else -> incoming
                    }
                    val noProgress = append && items.size == old.items.size && result.cursor == cursor
                    val total = when {
                        folded -> old.totalResults?.plus(result.items.size)
                        !append || route == "blacklist" || route == "later" || route == "memberSearch" -> result.totalResults
                        replies -> result.totalResults ?: old.totalResults
                        else -> old.totalResults
                    }
                    val shown = items.size - if (route == "replyDetail" && items.firstOrNull()?.let {
                        it.id == it.arguments["root"]
                    } == true) 1 else 0
                    // Library searches page until empty. Only the unfiltered lists use the server count.
                    val countApplies = replies || route == "blacklist" || route == "memberSearch" ||
                        ((folder || route == "later") && "keyword" !in request.filters)
                    val reachedCount = countApplies && total != null && total >= 0 && shown > 0 && shown >= total
                    old.copy(
                        items = items, header = if (append && folder && old.header != null) old.header
                            else result.header?.let(::snapshotBrowseItem) ?: if (append) old.header else null,
                        loading = false, loadingMore = false, error = null,
                        page = if (folded) old.page else result.nextPage?.minus(1) ?: page,
                        cursor = if (folded) old.cursor else result.cursor.toMap(),
                        totalResults = total,
                        historyTabs = old.historyTabs.ifEmpty { result.historyTabs.toList() },
                        foldToken = if (folded) null else result.foldToken ?: old.foldToken,
                        foldText = if (folded) null else result.foldText ?: old.foldText,
                        notice = if (folded && !old.fetchingThread) result.foldTitle ?: old.notice else old.notice,
                        replyTitle = if (append) old.replyTitle else result.replyTitle,
                        replyUpperMid = if (append) old.replyUpperMid else result.replyUpperMid,
                        inputDisabled = if (append) old.inputDisabled else result.inputDisabled,
                        rootText = if (append) old.rootText else result.rootText,
                        removedReplies = if (route != "replyDetail") emptyList() else
                            (if (append) old.removedReplies else emptyList()) + result.removedReplies.map(::snapshotBrowseItem),
                        // A null topic_card_list ends paging without replacing the previous sort controls.
                        topicSortOptions = if (result.topicSortBy == null) old.topicSortOptions else result.topicSortOptions.toList(),
                        filters = when {
                            result.topicSortBy != null -> old.filters + ("sort_by" to result.topicSortBy.toString())
                            result.replySort != null -> old.filters +
                                ((if (route == "replyDetail") "threadSort" else "sort") to result.replySort.toString())
                            else -> old.filters
                        },
                        hasMore = if (folded) old.hasMore else !reachedCount && result.hasMore &&
                            (result.endless || result.retainDuplicates || !noProgress),
                        sections = mergeSections(
                            if (!append && route == "liveHome" && request.parameters["area_id"].isNullOrEmpty() &&
                                request.parameters["parent_area_id"].isNullOrEmpty())
                                old.sections.filterNot { it.id in setOf("liveTop", "liveFollow", "liveAreas", "liveTags") }
                            else if (!append && route == "searchResult") emptyList()
                            else old.sections,
                            result.sections.map { section -> section.copy(refreshVersion =
                                if (append) old.sections.firstOrNull { it.id == section.id }?.refreshVersion ?: 0
                                else (old.sections.firstOrNull { it.id == section.id }?.refreshVersion ?: 0) + 1) },
                        ),
                        lastRecommendAt = when {
                            saved && preferences.savedRecommendTip -> result.items.size
                            append -> old.lastRecommendAt
                            else -> null
                        },
                        endless = result.endless,
                        liveSelectionVersion = old.liveSelectionVersion + if (liveSelection) 1 else 0,
                    )
                }
                if (route == "vote" && currentMid != null && result.header != null) {
                    loadSection("followeeVotes", request.copy(arguments = mapOf("id" to result.header.id)), append = false)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (generation != requestGeneration) return@launch
                val message = failure.message?.takeIf(String::isNotBlank) ?: "加载失败，请重试"
                val systemNotices = route == "message" && arguments["type"] == "sys"
                val followSearch = route == "following" && "keyword" in request.filters
                if (replyStore != null && state.value.items.isNotEmpty()) {
                    mutableState.update { it.copy(loading = false, loadingMore = false, hasMore = false, notice = message) }
                } else if (append && (dynamicList || folder || route == "favorite" || route == "blacklist" || route == "later" ||
                        route == "liveHome" || systemNotices || followSearch)) {
                    // CommonListController keeps the existing list and retries the same page on the next load.
                    mutableState.update { it.copy(loadingMore = false) }
                } else if (folded) {
                    mutableState.update { it.copy(loadingMore = false, notice = message) }
                } else {
                    failedCursor = cursor.takeIf { append }
                    resumeThreadOnRetry = append && state.value.fetchingThread
                    val disabled = !append && replies && failure.commentsClosed()
                    if (!append) subjectClosed = disabled
                    // CommonListController replaces the list with an error only on a failed refresh.
                    val replaceList = !append && (dynamicList || systemNotices || route in setOf(
                        "reply", "searchResult", "popularWeekly", "popularPrecious", "fans", "following", "blacklist", "history", "later", "liveHome",
                    ))
                    mutableState.update {
                        it.copy(loading = false, loadingMore = false, fetchingThread = false, threadConfirmation = false,
                            inputDisabled = disabled || it.inputDisabled,
                            rootText = if (disabled) failure.message else it.rootText,
                            items = if (replaceList || folder || route == "articleList") emptyList() else it.items,
                            hasMore = !folder && route != "liveHome" && !dynamicList && it.hasMore,
                            sections = if (route == "liveHome") it.sections.filterNot { section -> section.id == "liveTags" } else it.sections,
                            liveSelectionVersion = it.liveSelectionVersion + if (liveSelection) 1 else 0,
                            header = if (replaceList) null else it.header,
                            totalResults = if (replaceList && !laterTab) null else it.totalResults,
                            error = if (!append && it.endless && preferences.saveLastRecommend && it.items.isNotEmpty()) null
                                else message)
                    }
                }
            }
            if (state.value.fetchingThread) {
                if (!state.value.hasMore && state.value.foldToken == null) finishThread()
                else threadDelay = viewModelScope.launch {
                    delay(300)
                    threadDelay = null
                    if (generation == requestGeneration && state.value.fetchingThread) loadMore()
                }
            }
        }
    }

    fun retry() {
        if (resumeThreadOnRetry) {
            resumeThreadOnRetry = false
            startThread()
        } else failedCursor?.let(::appendPage) ?: refresh()
    }

    private fun request(page: Int, cursor: Map<String, String>): BrowseRequest {
        val args = if (replyTargetShown) arguments - listOf("rootRpId", "comment_root_id", "secondRpId", "comment_secondary_id", "anchor")
            else arguments
        val current = state.value
        val filters = if (route == "favoriteFolder" && current.filters["pageDesc"] == "true" && current.totalResults != null)
            current.filters + ("count" to current.totalResults.toString()) else current.filters.toMap()
        return BrowseRequest(route, args, filters, page, cursor.toMap(), currentMid)
    }

    fun refreshSection(id: String) {
        if (id !in source.sectionIds(request(1, emptyMap()))) return
        loadSection(id, request(1, emptyMap()), append = false)
    }

    fun loadMoreSection(id: String) {
        val section = mutableState.value.sections.firstOrNull { it.id == id } ?: return
        if (section.loading || !section.hasMore) return
        loadSection(id, request(section.page + 1, mapOf("loaded" to section.items.size.toString())), append = true)
    }

    private fun loadSection(id: String, request: BrowseRequest, append: Boolean) {
        sectionJobs[id]?.cancel()
        val sectionGeneration = (sectionGenerations[id] ?: 0) + 1
        sectionGenerations[id] = sectionGeneration
        val requestGeneration = generation
        mutableState.update { state ->
            val old = state.sections.firstOrNull { it.id == id } ?: BrowseSection(id)
            state.copy(sections = mergeSections(state.sections, listOf(old.copy(loading = true, error = null))))
        }
        sectionJobs[id] = viewModelScope.launch {
            try {
                // A refresh can replace the feed immediately, but the header must read after its pending writes.
                if (id == "topicTop") topicWrites.values.toList().joinAll()
                val result = source.loadSection(id, request)
                if (generation != requestGeneration || sectionGenerations[id] != sectionGeneration) return@launch
                mutableState.update { state ->
                    val old = state.sections.firstOrNull { it.id == id }
                    val items = if (id == "topicTop") result.items.map { item ->
                        val previous = old?.items?.singleOrNull()?.takeIf { it.id == item.id }
                        if (previous == null || "is_like" in item.raw || "is_fav" in item.raw) item
                        else item.copy(raw = JsonObject(item.raw + previous.raw.filterKeys { it == "is_like" || it == "is_fav" }))
                    } else if (append) old?.items.orEmpty() + result.items else result.items
                    state.copy(sections = mergeSections(
                        if (id == "liveTop") state.sections.filterNot { it.id in setOf("liveFollow", "liveAreas") }
                        else state.sections,
                        listOf(result.copy(items = items, page = request.page, loading = false, error = null,
                            refreshVersion = (old?.refreshVersion ?: 0) + if (append) 0 else 1))))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (generation == requestGeneration && sectionGenerations[id] == sectionGeneration) mutableState.update { state ->
                    state.copy(sections = state.sections.map { section ->
                        if (section.id == id) section.copy(loading = false,
                            error = failure.message?.takeIf(String::isNotBlank) ?: "加载失败，请重试")
                        else section
                    })
                }
            }
        }
    }

    private fun mergeSections(old: List<BrowseSection>, updates: List<BrowseSection>): List<BrowseSection> =
        old.filterNot { section -> updates.any { it.id == section.id } } + updates.map { section ->
            section.copy(items = section.items.map(::snapshotBrowseItem),
                filters = section.filters.map { it.copy(values = it.values.toMap()) },
                timeline = section.timeline.map { it.copy(episodes = it.episodes.map(::snapshotBrowseItem)) })
        }

    internal fun cancelOpen() {
        val job = opening ?: return
        if (job.isActive) {
            job.cancel()
            mutableState.update { it.copy(busy = false) }
        }
        clearNavigation()
    }

    fun open(item: BrowseItem) {
        if (route == "history" && item.raw.offlineHistoryRoom()) {
            mutableState.update { it.copy(notice = "直播未开播") }
            return
        }
        if (mutableState.value.busy || (item.destination == null && item.chatShare == null)) return
        val selected = snapshotBrowseItem(item)
        mutableState.update { it.copy(busy = true) }
        opening = viewModelScope.launch {
            try {
                val target = source.resolveDestination(selected, currentMid)
                ensureActive()
                mutableState.update {
                    it.copy(busy = false, notice = if (target == null && selected.kind != BrowseKind.Dynamic &&
                        selected.chatShare?.source != 5) "视频资源获取失败" else it.notice)
                }
                target?.let { mutableNavigation.value = it.first to it.second.toMap() }
            } catch (cancelled: CancellationException) {
                ensureActive()
                mutableState.update { it.copy(busy = false) }
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                mutableState.update { it.copy(busy = false,
                    notice = failure.message?.takeIf(String::isNotBlank) ?: "视频资源获取失败") }
            }
        }
    }

    private fun Exception.commentsClosed() = this is ApiException && (code == 12061 || code == 12002)

    private fun toggleTopic(name: String, item: BrowseItem?) {
        val section = state.value.topicTop ?: return
        if (route != "topic" || item == null || section.loading || section.error != null ||
            section.items.singleOrNull() !== item || item.id != arguments.topicId()) return
        if (currentMid == null || currentMid <= 0) return replyNotice("账号未登录")
        val field = if (name == "likeTopic") "like" else "fav"
        if (topicWrites[field]?.isActive == true) return
        topicWrites[field] = viewModelScope.launch {
            try {
                source.perform(BrowseAction(name, route, arguments, item, currentMid = currentMid))
                ensureActive()
                mutableState.update { old ->
                    val top = old.topicTop ?: return@update old
                    val current = top.items.singleOrNull()?.takeIf { it.id == item.id } ?: return@update old
                    val selected = item.raw.flag("is_$field") != true
                    val count = current.raw.number(field) + if (selected) 1 else -1
                    val updated = current.copy(raw = JsonObject(current.raw + mapOf(
                        "is_$field" to JsonPrimitive(selected), field to JsonPrimitive(count.coerceAtLeast(0L)))))
                    old.copy(sections = old.sections.map { if (it === top) top.copy(items = listOf(updated)) else it })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                replyNotice(failure.message?.takeIf(String::isNotBlank) ?: "操作失败，请重试")
            }
        }
    }

    internal fun reportTopic(item: BrowseItem, dark: Boolean) {
        val top = state.value.topicTop ?: return
        if (route != "topic" || top.error != null || top.items.singleOrNull() !== item ||
            item.id != arguments.topicId() || (item.id.toLongOrNull() ?: 0) <= 0) return
        if (currentMid == null || currentMid <= 0) return replyNotice("账号未登录")
        val theme = if (dark) "native.theme=2&night=1" else "native.theme=1&night=0"
        val title = java.net.URLEncoder.encode(item.title, "UTF-8").replace("+", "%20")
        val url = "https://www.bilibili.com/h5/topic-active/topic-report?topic_id=${item.id}&topic_name=$title&$theme"
        mutableNavigation.value = "webview" to mapOf("url" to url, "inApp" to "true")
    }

    internal fun participateInTopic() {
        if (route != "topic") return
        if (currentMid == null || currentMid <= 0) {
            mutableState.update { it.copy(notice = "账号未登录") }
            return
        }
        val id = arguments.topicId()
        if ((id.toLongOrNull() ?: 0) <= 0) {
            mutableState.update { it.copy(notice = "话题标识格式错误") }
            return
        }
        val name = state.value.topicTop?.items?.singleOrNull()?.takeIf { it.id == id }?.title ?: arguments["name"].orEmpty()
        mutableNavigation.value = "dynamicEditor" to mapOf("topicId" to id, "topicName" to name)
    }

    private fun bindDynamicReplies(post: BrowseItem?, refresh: Boolean = true) {
        val store = replyStore ?: return
        val changedPost = detailTabs?.id != post?.id
        if (changedPost) {
            detailTabs?.retire()
            detailTabs = post?.let { DynamicDetailTabs(it, source, viewModelScope) }
        }
        val args = post?.dynamicComment()?.let { subject ->
            arguments.filterKeys { it in setOf("rootRpId", "secondRpId", "comment_root_id", "comment_secondary_id", "anchor") } +
                mapOf("oid" to subject.oid.toString(), "type" to subject.type.toString())
        }
        val current = dynamicReplies
        if (!changedPost && current?.arguments == args) {
            if (refresh) current?.refresh()
            return
        }
        store.clear()
        dynamicReplies = args?.let {
            ViewModelProvider(store, Factory(source, "reply", it, currentMid))[BrowseViewModel::class.java]
        }
    }

    // A completed action can replace a row's stats while another request for that row is pending.
    private fun BrowseItem.sameDynamicRow(other: BrowseItem) =
        rowId != null && rowId == other.rowId && id == other.id

    private fun BrowseState.withDynamicStat(item: BrowseItem, key: String): BrowseState {
        val index = items.indexOfFirst { it.sameDynamicRow(item) }
        if (index < 0) return this
        return copy(items = items.toMutableList().apply { this[index] = this[index].updateDynamicStat(key) })
    }

    internal fun reposted(item: BrowseItem) = mutableState.update { it.withDynamicStat(item, "forward") }

    internal fun editDynamic(item: BrowseItem) {
        val page = state.value
        if (route != "dynamicDetail" || !item.ownedDynamic(currentMid) || page.loading || page.busy ||
            page.items.none { it === item }) return
        try {
            mutableNavigation.value = "dynamicEditor" to item.dynamicEditArgs(dynamicReplies?.subjectClosed == true)
        } catch (failure: IllegalArgumentException) {
            mutableState.update { it.copy(notice = failure.message) }
        }
    }

    internal fun refreshEditedDynamic(id: String) {
        val post = state.value.items.singleOrNull() ?: return
        if (route != "dynamicDetail" || post.id != id || !post.ownedDynamic(currentMid)) return
        val version = generation
        viewModelScope.launch {
            delay(500)
            if (version != generation || state.value.items.singleOrNull() !== post) return@launch
            val updated = try {
                source.load(BrowseRequest(route, mapOf("id" to id), emptyMap(), 1, emptyMap(), currentMid))
                    .items.singleOrNull()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Flutter keeps the previous detail visible when the post-edit read fails.
                return@launch
            }
            if (updated == null || updated.id != id || !updated.ownedDynamic(currentMid)) return@launch
            ensureActive()
            if (version != generation || state.value.items.singleOrNull() !== post) return@launch
            bindDynamicReplies(updated, refresh = false)
            mutableState.update { page ->
                page.copy(items = listOf(snapshotRow(updated).copy(rowId = ++nextRowId)))
            }
        }
    }

    internal fun openReplyEditor(item: BrowseItem?) {
        if (state.value.inputDisabled) {
            mutableState.update { it.copy(notice = it.rootText) }
            return
        }
        if (!state.value.busy) mutableEditor.value = (drafts[item?.id] ?: ReplyDraft()).copy(item = item)
    }

    internal fun changeReply(draft: ReplyDraft) {
        if (!state.value.busy) setReplyDraft(draft)
    }

    // Only delete our cache files, never the user's photo-picker originals.
    private val replyImageFiles = mutableMapOf<String, File>()

    private fun setReplyDraft(draft: ReplyDraft?) {
        val pictures = draft?.pictures.orEmpty()
        for (uri in replyImageFiles.keys - pictures) replyImageFiles.remove(uri)?.delete()
        mutableEditor.value = draft
    }

    override fun onCleared() {
        replyStore?.clear()
        pendingCrop?.output?.delete()
        setReplyDraft(null)
        super.onCleared()
    }

    private data class PendingCrop(val index: Int, val source: String, val output: File)
    private var pendingCrop: PendingCrop? = null

    internal fun cropReplyImage(
        context: android.content.Context, index: Int, launchCrop: (android.net.Uri, android.net.Uri) -> Unit,
    ) {
        val source = editor.value?.pictures?.getOrNull(index) ?: return
        if (state.value.busy || pendingCrop != null) return
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            var output: File? = null
            try {
                withContext(Dispatchers.IO) { output = newReplyImage(context, ".jpg") }
                val file = checkNotNull(output)
                pendingCrop = PendingCrop(index, source, file)
                launchCrop(android.net.Uri.parse(source), android.net.Uri.fromFile(file))
                output = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                pendingCrop = null
                replyNotice(error.message ?: "裁剪失败")
            } finally {
                output?.delete()
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    internal fun finishReplyCrop(context: android.content.Context, success: Boolean) {
        val pending = pendingCrop ?: return
        pendingCrop = null
        val draft = editor.value
        if (success && draft != null && !state.value.busy && pending.output.length() > 0) {
            try {
                val updated = draft.withCrop(pending.index, pending.source, replyImageUri(context, pending.output))
                if (updated != null) {
                    replyImageFiles[updated.pictures[pending.index]] = pending.output
                    setReplyDraft(updated)
                    return
                }
            } catch (error: IllegalArgumentException) {
                replyNotice(error.message ?: "裁剪失败")
            }
        }
        pending.output.delete()
    }

    internal fun addReplyFrame(context: android.content.Context, capture: suspend () -> android.graphics.Bitmap?) {
        val draft = editor.value ?: return
        if (draft.item != null || state.value.busy) return
        if (draft.pictures.size >= REPLY_PICTURE_LIMIT) return replyNotice("最多选择${REPLY_PICTURE_LIMIT}张图片")
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val bitmap = capture() ?: return@launch
                var file: File? = null
                try {
                    withContext(Dispatchers.IO) { file = cacheReplyFrame(context, bitmap) }
                    val cached = checkNotNull(file)
                    val uri = replyImageUri(context, cached)
                    replyImageFiles[uri] = cached
                    setReplyDraft(draft.copy(pictures = draft.pictures + uri))
                    file = null
                } finally {
                    file?.delete()
                    bitmap.recycle()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                replyNotice(failure.message ?: "无法保存截图")
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    internal fun closeReplyEditor() {
        val draft = editor.value ?: return
        if (state.value.busy) return
        if (draft.value.text.isEmpty()) drafts.remove(draft.item?.id)
        else drafts[draft.item?.id] = draft.copy(item = null, pictures = emptyList(), sync = false)
        setReplyDraft(null)
    }

    internal fun replyNotice(text: String) = mutableState.update { it.copy(notice = text) }

    internal fun promptHistoryPause(target: Boolean?) {
        if (!state.value.busy) mutableState.update { it.copy(historyPauseTarget = target) }
    }

    internal fun syncHistoryPause(history: LocalHistoryRepository, api: BiliApiClient, owner: BrowseViewModel,
        confirm: Boolean = false) {
        if (route != "history") return
        val target = if (confirm) owner.state.value.historyPauseTarget ?: return else null
        if (confirm) {
            if (state.value.busy) return
            mutableState.update { it.copy(busy = true, notice = null) }
        }
        viewModelScope.launch {
            try {
                val paused = history.syncHistoryPause(api, target) ?: return@launch
                owner.mutableState.update { it.copy(historyPaused = paused) }
                if (confirm) mutableState.update { it.copy(notice = if (paused) "暂停观看历史" else "恢复观看历史") }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableState.update { it.copy(notice = failure.message ?: "操作失败，请重试") }
            } finally {
                if (confirm) {
                    owner.mutableState.update { it.copy(historyPauseTarget = null) }
                    mutableState.update { it.copy(busy = false) }
                }
            }
        }
    }

    private fun clearHistoryRows() {
        generation++
        loadJob?.cancel()
        failedCursor = null
        nextPage = 1
        mutableState.update { BrowseState(filters = it.filters, hasMore = false, totalResults = 0,
            historyPaused = it.historyPaused, historyTabs = it.historyTabs) }
    }

    internal fun clearHistory(tabs: List<BrowseViewModel>) {
        if (route != "history" || state.value.busy || this !in tabs || tabs.any { it.route != route }) return
        mutableState.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            try {
                val result = source.perform(BrowseAction("clearHistory", route, arguments, currentMid = currentMid))
                tabs.forEach { it.clearHistoryRows() }
                mutableState.update { it.copy(notice = result.message) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableState.update { it.copy(notice = failure.message ?: "操作失败，请重试") }
            } finally {
                mutableState.update { it.copy(busy = false) }
            }
        }
    }

    internal fun voteInserted() = mutableState.update { it.copy(pendingVote = null) }

    internal fun publishDynamic(
        body: ReplyDraft, retained: List<Int>, values: Map<String, String>, publications: DynamicPublications? = null,
    ) {
        val pictures = originalPictures ?: return
        val vote = body.vote
        val fields = buildMap {
            putAll(values)
            put("text", body.message)
            put("voteId", vote?.voteId.orEmpty())
            put("voteTitle", vote?.raw.orEmpty())
            if (pictures.isNotEmpty()) {
                put("editPics", JsonArray(pictures.filterIndexed { index, _ -> index in retained }).toString())
            }
        }
        perform("publishDynamic", values = fields, publications = publications,
            dynamicContents = body.dynamicContents())
    }

    fun perform(
        name: String, item: BrowseItem? = null, values: Map<String, String> = emptyMap(),
        dynamicContents: List<JsonObject> = emptyList(),
        publications: DynamicPublications? = null,
    ) {
        if (name == "clearHistory") return clearHistory(listOf(this))
        if (name == "likeTopic" || name == "favoriteTopic") return toggleTopic(name, item)
        if (mutableState.value.busy) return
        if (name == "vote") {
            val page = state.value
            val header = page.header ?: return
            if (route != "vote" || page.loading || !header.canVote(System.currentTimeMillis() / 1000)) return
            val choices = values["votes"]?.split(',') ?: return
            if (choices.size > header.raw.number("choice_cnt", page.items.size.toLong()) ||
                choices.any { id -> page.items.none { it.id == id } }) return
        }
        if (name == "deleteSystemNotice" && (item == null || item !in state.value.items || state.value.loading)) return
        val unblock = route == "blacklist" && name == "unblock"
        val deleteDynamic = name == "deleteDynamic"
        val likeDynamic = name == "likeDynamic"
        if (likeDynamic) {
            if (item == null || item.kind != BrowseKind.Dynamic || item.id.isBlank() ||
                state.value.items.none { it === item }) return
            if (currentMid == null || currentMid <= 0) return replyNotice("账号未登录")
        }
        if (deleteDynamic && (item == null || !item.canDeleteDynamic(route, currentMid) ||
                state.value.loading || state.value.items.none { it === item })) return
        val removeRow = route == "history" && name == "removeHistory"
        if ((unblock || removeRow) && (state.value.loading || item == null || item !in state.value.items)) return
        val viewed = if (name == "removeViewedHistory") {
            if (route != "history" || state.value.loading) return
            state.value.items.filter { it.raw.number("progress") == -1L }.ifEmpty {
                mutableState.update { it.copy(notice = "无已看记录") }
                return
            }
        } else emptyList()
        val rowGeneration = if (likeDynamic || deleteDynamic || removeRow || viewed.isNotEmpty()) generation else null
        if (route == "favoriteFolder") {
            if (state.value.loading) return
            if (name == "removeFavorite" && (item == null || item !in state.value.items || currentMid == null ||
                    state.value.header?.metadata?.ownerMid != currentMid)) return
            if (name in setOf("cleanFolder", "toggleFolderFavorite", "deleteFolder") && item != state.value.header) return
        }
        if (name == "sendReply" && state.value.inputDisabled) {
            mutableState.update { it.copy(notice = it.rootText) }
            return
        }
        if (name !in source.capabilities) {
            mutableState.update { it.copy(notice = "此操作的数据适配尚未完成") }
            return
        }
        val draft = editor.value?.takeIf { name == "sendReply" && it.item?.id == item?.id }
        val fields = when {
            draft != null -> mapOf("message" to draft.message)
            likeDynamic -> emptyMap()
            else -> values.toMap()
        }
        val action = BrowseAction(name, route, arguments.toMap(), item?.let(::snapshotBrowseItem), fields, currentMid,
            mentions = draft?.mentions.orEmpty(), pictureUris = draft?.pictures.orEmpty().toList(),
            syncToDynamic = draft?.sync == true, historyRows = viewed.map(::snapshotBrowseItem),
            dynamicContents = dynamicContents)
        mutableState.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            try {
                val result = source.perform(action)
                ensureActive()
                result.createdVote?.let { vote ->
                    mutableState.update { it.copy(busy = false, pendingVote = vote, notice = result.message) }
                    return@launch
                }
                result.voteResult?.let { page ->
                    mutableState.update { it.copy(busy = false, header = page.header, items = page.items) }
                    return@launch
                }
                if (rowGeneration != null && rowGeneration != generation) {
                    mutableState.update { it.copy(busy = false) }
                    return@launch
                }
                if (likeDynamic && item != null) {
                    mutableState.update { old ->
                        val updated = old.withDynamicStat(item, "like")
                        if (updated === old) old.copy(busy = false)
                        else updated.copy(busy = false, notice = result.message)
                    }
                    return@launch
                }
                if (draft != null) {
                    drafts.remove(item?.id)
                    setReplyDraft(null)
                }
                if (viewed.isNotEmpty()) discardItems(viewed.toSet())
                if (deleteDynamic && item != null) {
                    // The feed removes the tapped row. Member pages also remove other copies of the same post.
                    mutableState.update { old ->
                        old.copy(items = old.items.filterNot {
                            if (route == "memberDynamics") it.id == item.id else it.sameDynamicRow(item)
                        })
                    }
                } else if (item != null && (name == "removeFavorite" || name == "deleteSystemNotice" || unblock || removeRow)) {
                    discardItems(setOf(item))
                }
                if (removeRow || viewed.isNotEmpty()) {
                    // The next page still uses the same cursor. Reload an empty list only if no page is in flight.
                    val current = state.value
                    if (current.items.isEmpty() && current.hasMore && !current.loadingMore) refresh()
                }
                if (name == "cleanFolder" && result.refresh) {
                    mutableState.update { it.copy(notice = result.message) }
                    delay(200)
                    mutableState.update { it.copy(busy = false) }
                    refresh(clear = true)
                    return@launch
                }
                mutableState.update { old ->
                    val header = old.header
                    if (name == "toggleFolderFavorite" && item != null && header?.id == item.id) {
                        val flag = JsonPrimitive(if (item.raw.number("fav_state") == 1L) 0 else 1)
                        old.copy(busy = false, notice = result.message,
                            header = header.copy(raw = JsonObject(header.raw + ("fav_state" to flag))))
                    } else old.copy(busy = false, notice = result.message)
                }
                result.navigation?.let { mutableNavigation.value = it.first to it.second.toMap() }
                if (result.createdDynamicId != null && currentMid != null) {
                    publications?.created(currentMid, result.createdDynamicId, fields["text"].orEmpty(),
                        checkVisibility = fields["private"] == "0")
                }
                if (result.refresh && route != "dynamicEditor") {
                    if (route == "reply" || route == "replyDetail") {
                        updateThread(action, result.reply?.let(::snapshotBrowseItem))
                    } else refresh()
                }
            } catch (cancelled: CancellationException) {
                mutableState.update { it.copy(busy = false) }
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                mutableState.update {
                    if (rowGeneration != null && rowGeneration != generation) it.copy(busy = false)
                    else it.copy(busy = false, notice = failure.message?.takeIf(String::isNotBlank) ?: "操作失败，请重试")
                }
            }
        }
    }

    internal fun removeReply(item: BrowseItem) {
        if (route == "replyDetail" && item.id == state.value.threadRoot?.id) {
            mutableState.update { it.copy(items = it.items.drop(1)) }
        } else updateThread(BrowseAction("deleteReply", route, arguments, item), null)
    }

    internal fun pinReply(item: BrowseItem, pinned: Boolean) {
        if (route != "reply") return
        mutableState.update { current ->
            val rows = current.items.toMutableList()
            val index = rows.indexOfFirst { it.id == item.id }
            if (index < 0) return@update current
            fun BrowseItem.withPin(value: Boolean): BrowseItem {
                val control = JsonObject(raw.obj("reply_control") + ("is_up_top" to JsonPrimitive(value)))
                return copy(raw = JsonObject(raw + ("reply_control" to control)))
            }
            val row = rows.removeAt(index).withPin(pinned)
            if (pinned && rows.firstOrNull()?.raw?.obj("reply_control")?.flag("is_up_top") == true) {
                rows[0] = rows.first().withPin(false)
            }
            rows.add(if (pinned) 0 else index, row)
            current.copy(items = rows)
        }
    }

    private fun updateThread(action: BrowseAction, reply: BrowseItem?) {
        val current = state.value
        val tree = current.replyTree
        val main = route == "reply"
        val target = action.item?.id ?: if (main) null else current.threadRoot?.id
        val rows = current.items.toMutableList()
        val index = rows.indexOfFirst { it.id == target }
        val delta = when (action.name) {
            "sendReply" -> 1
            "deleteReply" -> -1
            else -> 0
        }
        val updated = when {
            action.name == "likeReply" && index >= 0 && reply != null -> {
                rows[index] = reply
                tree?.replace(reply)
            }
            main && action.name == "sendReply" && reply != null && target == null -> {
                if (rows.any { it.id == reply.id }) return
                val pinned = rows.firstOrNull()?.raw?.obj("reply_control")?.flag("is_up_top") == true
                rows.add(if (pinned) 1 else 0, reply)
                null
            }
            main && target != null && (action.name == "sendReply" && reply != null || index < 0) -> {
                val root = action.item?.arguments?.get("root") ?: target
                val parent = rows.indexOfFirst { it.id == root }
                if (parent < 0) return refresh()
                val row = rows[parent]
                val children = row.raw.list("replies").toMutableList()
                fun childIndex(id: String) = children.indexOfFirst { it.str("rpid_str", it.str("rpid")) == id }
                if (action.name == "sendReply" && reply != null) {
                    if (childIndex(reply.id) >= 0) return
                    children.add(reply.raw)
                } else {
                    val child = childIndex(target)
                    if (child < 0) return refresh()
                    if (action.name == "deleteReply") children.removeAt(child)
                    else if (reply != null) children[child] = reply.raw else return refresh()
                }
                val count = (row.raw.number("rcount", row.raw.number("count")) + delta).coerceAtLeast(0)
                rows[parent] = row.copy(raw = JsonObject(row.raw + mapOf("replies" to JsonArray(children),
                    "rcount" to JsonPrimitive(count), "count" to JsonPrimitive(count))))
                null
            }
            action.name == "sendReply" && reply != null -> {
                if (rows.any { it.id == reply.id }) return
                rows.add(index + 1, reply)
                tree?.append(reply)
            }
            action.name == "deleteReply" && index >= 0 && (main || target != current.threadRoot?.id) -> {
                val removed = rows.removeAt(index)
                tree?.remove(removed.id)
            }
            else -> {
                // A successful post without a reply payload cannot be reconstructed locally.
                mutableState.update { it.copy(showThread = false) }
                refresh()
                return
            }
        }
        mutableState.update { it.copy(items = rows, replyTree = updated,
            totalResults = it.totalResults?.let { count -> (count + delta).coerceAtLeast(0) }) }
    }

    fun setPlayAll(settings: com.example.piliplus.core.data.SettingsRepository, enabled: Boolean) {
        viewModelScope.launch {
            try {
                settings.setBoolean("enablePlayAll", enabled)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutableState.update { it.copy(notice = failure.message ?: "保存设置失败") }
            }
        }
    }

    fun clearNotice() = mutableState.update { it.copy(notice = null) }
    fun clearNavigation() {
        if (opening?.isActive != true) opening = null
        mutableNavigation.value = null
    }

    class Factory(
        private val source: BrowseDataSource,
        private val route: String,
        private val args: Map<String, String>,
        private val currentMid: Long?,
        private val publications: DynamicPublications? = null,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(BrowseViewModel::class.java))
            val model = BrowseViewModel(source, route, args, currentMid)
            if (route == "dynamic" && (args["type"] ?: "all") == "all") publications?.deliverTo(model)
            return model as T
        }
    }
}
