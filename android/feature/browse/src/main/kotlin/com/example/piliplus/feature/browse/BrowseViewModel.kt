package com.example.piliplus.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

open class BrowseViewModel(
    private val source: BrowseDataSource,
    private val route: String,
    arguments: Map<String, String>,
    private val currentMid: Long?,
    loadImmediately: Boolean = true,
) : ViewModel() {
    private val arguments = arguments.toMap()
    private val initialFilters = when (route) {
        "replyDetail" -> arguments + ("threadSort" to source.initialReplySort(detail = true).toString())
        "reply" -> if (arguments["sort"].isNullOrBlank()) {
            arguments + ("sort" to source.initialReplySort(detail = false).toString())
        } else arguments.toMap()
        else -> arguments.toMap()
    }
    private val mutableState = MutableStateFlow(BrowseState(filters = initialFilters))
    val state: StateFlow<BrowseState> = mutableState.asStateFlow()
    val capabilities: Set<String> get() = source.capabilities
    val preferences: BrowsePreferences get() = source.preferences
    internal val replySettings get() = source.replySettings
    private var loadJob: Job? = null
    private var failedAppend = false
    private var threadDelay: Job? = null
    private var resumeThreadOnRetry = false
    private var nextPage = 1
    private val sectionJobs = mutableMapOf<String, Job>()
    private val sectionGenerations = mutableMapOf<String, Int>()
    private var generation = 0
    private val mutableNavigation = MutableStateFlow<Pair<String, Map<String, String>>?>(null)
    val navigation: StateFlow<Pair<String, Map<String, String>>?> = mutableNavigation.asStateFlow()

    init {
        if (loadImmediately && route != "dynamicEditor") refresh()
    }

    protected fun discardItems(items: Set<BrowseItem>) {
        mutableState.update { state -> state.copy(items = state.items.filterNot { it in items }) }
    }

    fun clearSearch() {
        generation++
        loadJob?.cancel()
        mutableState.value = BrowseState(filters = arguments, hasMore = false)
    }

    fun filters(values: Map<String, String>) {
        if (state.value.showThread) return
        mutableState.update {
            val changedArea = "area_id" in values || "parent_area_id" in values
            it.copy(filters = it.filters + values,
                sections = if (changedArea) it.sections.filterNot { section -> section.id == "liveTags" } else it.sections)
        }
        if (route == "liveHome") beginRefresh(clear = false, liveSelection = true)
        else refresh(clear = true)
    }

    fun refresh(clear: Boolean = false) = beginRefresh(clear, liveSelection = false)

    private fun beginRefresh(clear: Boolean, liveSelection: Boolean) {
        if (state.value.showThread) return
        threadDelay?.cancel()
        resumeThreadOnRetry = false
        failedAppend = false
        loadJob?.cancel()
        sectionJobs.values.forEach { it.cancel() }
        sectionJobs.clear()
        generation += 1
        nextPage = 1
        mutableState.update {
            it.copy(
                loading = true, loadingMore = false, error = null, page = 1,
                fetchingThread = false, threadConfirmation = false, replyTree = null,
                foldToken = null, foldText = null,
                removedReplies = emptyList(),
                filters = if (route == "searchResult" && generation > 1) it.filters + ("initialized" to "true")
                    else it.filters,
                cursor = emptyMap(), hasMore = true,
                items = if (clear) emptyList() else it.items,
                header = if (clear) null else it.header,
                lastRecommendAt = if (clear) null else it.lastRecommendAt,
                sections = it.sections.map { section -> section.copy(loading = false) },
            )
        }
        load(1, emptyMap(), append = false, liveSelection = liveSelection)
        val request = request(1, emptyMap())
        source.sectionIds(request).forEach { id ->
            // LiveController queries the top only on refresh, retaining it during area/tag selection.
            if (!(liveSelection && id == "liveTop")) loadSection(id, request, append = false)
        }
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

    fun loadMore() {
        val state = mutableState.value
        if (state.loading || state.loadingMore || state.showThread || state.threadConfirmation) return
        val cursor = if (state.hasMore) state.cursor else mapOf("fold" to (state.foldToken ?: return))
        threadDelay?.cancel()
        threadDelay = null
        mutableState.update { it.copy(loadingMore = true, error = null) }
        load(nextPage, cursor, append = true)
    }

    private fun load(page: Int, cursor: Map<String, String>, append: Boolean, liveSelection: Boolean = false) {
        val requestGeneration = generation
        val request = request(page, cursor)
        loadJob = viewModelScope.launch {
            try {
                val result = source.load(request)
                if (generation != requestGeneration) return@launch
                failedAppend = false
                if (result.advancePage) nextPage = result.nextPage ?: (page + 1)
                mutableState.update { old ->
                    val saved = !append && result.endless && result.items.isNotEmpty() &&
                        preferences.saveLastRecommend && old.items.isNotEmpty()
                    val items = when {
                        append && (result.endless || result.retainDuplicates) -> old.items + result.items.map(::snapshotBrowseItem)
                        append -> (old.items + result.items.map(::snapshotBrowseItem)).distinctBy { it.kind to it.id }
                        saved -> result.items.map(::snapshotBrowseItem) + if (old.items.size > 200) old.items.take(50) else old.items
                        else -> result.items.map(::snapshotBrowseItem)
                    }
                    val noProgress = append && items.size == old.items.size && result.cursor == cursor
                    val folded = "fold" in cursor && (route == "reply" || route == "replyDetail")
                    old.copy(
                        items = items, header = result.header?.let(::snapshotBrowseItem) ?: if (append) old.header else null,
                        loading = false, loadingMore = false, error = null,
                        page = result.nextPage?.minus(1) ?: page, cursor = result.cursor.toMap(),
                        totalResults = when {
                            folded -> old.totalResults?.plus(result.items.size)
                            !append -> result.totalResults
                            route == "replyDetail" -> result.totalResults ?: old.totalResults
                            else -> old.totalResults
                        },
                        foldToken = if (folded) null else result.foldToken ?: old.foldToken,
                        foldText = if (folded) null else result.foldText ?: old.foldText,
                        notice = if (folded && !old.fetchingThread) result.foldTitle ?: old.notice else old.notice,
                        inputDisabled = if (append) old.inputDisabled else result.inputDisabled,
                        rootText = if (append) old.rootText else result.rootText,
                        removedReplies = if (route != "replyDetail") emptyList() else
                            (if (append) old.removedReplies else emptyList()) + result.removedReplies.map(::snapshotBrowseItem),
                        filters = result.replySort?.let { sort ->
                            old.filters + ((if (route == "replyDetail") "threadSort" else "sort") to sort.toString())
                        } ?: old.filters,
                        hasMore = result.hasMore && (result.endless || result.retainDuplicates || !noProgress),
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
                if (state.value.fetchingThread) {
                    if (!state.value.hasMore && state.value.foldToken == null) finishThread()
                    else threadDelay = viewModelScope.launch {
                        delay(300)
                        threadDelay = null
                        if (generation == requestGeneration && state.value.fetchingThread) loadMore()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (generation == requestGeneration) {
                    failedAppend = append
                    resumeThreadOnRetry = append && state.value.fetchingThread
                    mutableState.update {
                        it.copy(loading = false, loadingMore = false, fetchingThread = false, threadConfirmation = false,
                            items = if (!append && route == "searchResult") emptyList() else it.items,
                            error = if (!append && it.endless && preferences.saveLastRecommend && it.items.isNotEmpty()) null
                                else failure.message?.takeIf(String::isNotBlank) ?: "加载失败，请重试")
                    }
                }
            }
        }
    }

    fun retry() {
        if (resumeThreadOnRetry) {
            resumeThreadOnRetry = false
            startThread()
        } else if (failedAppend) loadMore() else refresh()
    }

    private fun request(page: Int, cursor: Map<String, String>) =
        BrowseRequest(route, arguments.toMap(), mutableState.value.filters.toMap(), page, cursor.toMap(), currentMid)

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
                val result = source.loadSection(id, request)
                if (generation != requestGeneration || sectionGenerations[id] != sectionGeneration) return@launch
                mutableState.update { state ->
                    val old = state.sections.firstOrNull { it.id == id }
                    val items = if (append) old?.items.orEmpty() + result.items.map(::snapshotBrowseItem)
                        else result.items.map(::snapshotBrowseItem)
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

    fun open(item: BrowseItem) {
        if (mutableState.value.busy || item.destination == null) return
        val selected = snapshotBrowseItem(item)
        mutableState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val target = source.resolveDestination(selected, currentMid)
                mutableState.update { it.copy(busy = false, notice = if (target == null) "视频资源获取失败" else it.notice) }
                target?.let { mutableNavigation.value = it.first to it.second.toMap() }
            } catch (cancelled: CancellationException) {
                mutableState.update { it.copy(busy = false) }
                throw cancelled
            } catch (failure: Exception) {
                mutableState.update { it.copy(busy = false,
                    notice = failure.message?.takeIf(String::isNotBlank) ?: "视频资源获取失败") }
            }
        }
    }

    fun perform(name: String, item: BrowseItem? = null, values: Map<String, String> = emptyMap()) {
        if (mutableState.value.busy) return
        if (name == "sendReply" && state.value.inputDisabled) {
            mutableState.update { it.copy(notice = it.rootText) }
            return
        }
        if (name !in source.capabilities) {
            mutableState.update { it.copy(notice = "此操作的数据适配尚未完成") }
            return
        }
        val action = BrowseAction(name, route, arguments.toMap(), item?.let(::snapshotBrowseItem),
            values.toMap(), currentMid)
        mutableState.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            try {
                val result = source.perform(action)
                mutableState.update { it.copy(busy = false, notice = result.message) }
                result.navigation?.let { mutableNavigation.value = it.first to it.second.toMap() }
                if (result.refresh && route != "dynamicEditor") {
                    if (route == "replyDetail" && arguments["dialog"].isNullOrBlank()) {
                        updateThread(action, result.reply?.let(::snapshotBrowseItem))
                    } else refresh()
                }
            } catch (cancelled: CancellationException) {
                mutableState.update { it.copy(busy = false) }
                throw cancelled
            } catch (failure: Exception) {
                mutableState.update { it.copy(busy = false,
                    notice = failure.message?.takeIf(String::isNotBlank) ?: "操作失败，请重试") }
            }
        }
    }

    private fun updateThread(action: BrowseAction, reply: BrowseItem?) {
        val current = state.value
        val tree = current.replyTree
        val target = action.item?.id ?: current.threadRoot?.id
        val rows = current.items.toMutableList()
        val index = rows.indexOfFirst { it.id == target }
        val updated = when {
            action.name == "likeReply" && index >= 0 && reply != null -> {
                rows[index] = reply
                tree?.replace(reply)
            }
            action.name == "sendReply" && reply != null -> {
                if (rows.any { it.id == reply.id }) return
                rows.add(index + 1, reply)
                tree?.append(reply)
            }
            action.name == "deleteReply" && index >= 0 && target != current.threadRoot?.id -> {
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
        mutableState.update { it.copy(items = rows, replyTree = updated) }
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
    fun clearNavigation() { mutableNavigation.value = null }

    class Factory(
        private val source: BrowseDataSource,
        private val route: String,
        private val args: Map<String, String>,
        private val currentMid: Long?,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(BrowseViewModel::class.java))
            return BrowseViewModel(source, route, args, currentMid) as T
        }
    }
}
