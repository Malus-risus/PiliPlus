package com.example.piliplus.feature.browse

import com.example.piliplus.core.data.DynamicListPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class DynamicDetailTabs(post: BrowseItem, source: BrowseDataSource, scope: CoroutineScope) {
    val id = post.id
    private val stats = post.raw.obj("modules").obj("module_stat")
    private fun count(key: String) = stats.obj(key).number("count", -1L)

    private val lists = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    val comments = count("comment")
    val reposts = DynamicListController(source, lists, id, reposts = true, count("forward"))
    val likes = DynamicListController(source, lists, id, reposts = false, count("like"))

    fun retire() = lists.cancel()
}

internal data class DynamicListState(
    val data: DynamicListPage,
    val nextPage: Int = 1,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
    val refreshVersion: Int = 0,
)

internal class DynamicListController(
    private val source: BrowseDataSource,
    private val scope: CoroutineScope,
    private val id: String,
    private val reposts: Boolean,
    count: Long,
) {
    private val mutable = MutableStateFlow(DynamicListState(DynamicListPage(emptyList(), count, true)))
    val state = mutable.asStateFlow()
    private var job: Job? = null

    fun load(refresh: Boolean = false) {
        val old = mutable.value
        if (!scope.isActive || !refresh && (old.loading || !old.data.hasMore)) return
        if (refresh) job?.cancel()
        val page = if (refresh) 1 else old.nextPage
        val mid = if (page > 1 && !reposts) old.data.rows.lastOrNull()?.mid else null
        val offset = if (page > 1 && reposts) old.data.offset else null
        mutable.value = old.copy(loading = true, refreshing = refresh, error = null)
        job = scope.launch {
            try {
                val result = source.dynamicList(id, reposts, page, mid, offset)
                ensureActive()
                val rows = if (page == 1) result.rows else old.data.rows + result.rows
                val more = result.hasMore && if (reposts) !result.offset.isNullOrEmpty() && result.offset != offset
                    else result.rows.isNotEmpty()
                mutable.value = DynamicListState(result.copy(rows = rows, hasMore = more), page + 1,
                    refreshVersion = if (refresh) old.refreshVersion + 1 else old.refreshVersion)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                ensureActive()
                val data = if (page == 1) DynamicListPage(emptyList(), old.data.total, true) else old.data
                mutable.value = DynamicListState(data, page, error = failure.message ?: "加载失败",
                    refreshVersion = old.refreshVersion)
            }
        }
    }
}
