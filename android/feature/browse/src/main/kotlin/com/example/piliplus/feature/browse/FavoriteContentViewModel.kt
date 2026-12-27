package com.example.piliplus.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class FavoriteContentViewModel(private val content: FavoriteContent) : ViewModel() {
    private val mutable = MutableStateFlow<Map<FavoriteSection, BrowseState>>(emptyMap())
    val pages = mutable.asStateFlow()
    private val selections = MutableStateFlow<Map<FavoriteSection, Set<String>>>(emptyMap())
    val selected = selections.asStateFlow()

    fun select(section: FavoriteSection, ids: Set<String>?) {
        selections.value = if (ids == null) selections.value - section else selections.value + (section to ids)
    }

    private fun update(section: FavoriteSection, page: BrowseState) {
        mutable.value = mutable.value + (section to page)
    }

    fun show(section: FavoriteSection) {
        if (section !in pages.value) load(section)
    }

    fun load(section: FavoriteSection, append: Boolean = false) {
        val old = pages.value[section] ?: BrowseState()
        if (old.loading || old.loadingMore || old.busy || append && !old.hasMore) return
        val number = if (append) old.page + 1 else 1
        update(section, old.copy(loading = !append, loadingMore = append, error = null))
        viewModelScope.launch {
            try {
                val result = content.load(section, number, if (append) old.items.size else 0)
                val page = pages.value.getValue(section)
                val items = if (append) page.items + result.items else result.items
                if (!append) select(section, null)
                update(section, page.copy(items = items, loading = false, loadingMore = false,
                    page = number, hasMore = result.hasMore))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val page = pages.value.getValue(section)
                update(section, page.copy(loading = false, loadingMore = false,
                    error = if (append) null else failure.message ?: "加载失败，请重试"))
            }
        }
    }

    fun change(section: FavoriteSection, items: List<BrowseItem>, status: Int = 0, batch: Boolean = false) {
        val old = pages.value[section] ?: return
        if (items.isEmpty() || old.busy || old.loading || !old.items.containsAll(items)) return
        update(section, old.copy(busy = true, notice = null))
        viewModelScope.launch {
            try {
                val ids = items.map { it.id }
                val message = content.change(section, ids, status)
                val removed = items.toSet()
                val page = pages.value.getValue(section)
                val remaining = page.items.filterNot { it in removed }
                update(section, page.copy(items = remaining, busy = false, notice = message))
                if (batch) select(section, null)
                else selections.value[section]?.let { select(section, (it - ids.toSet()).ifEmpty { null }) }
                if (section.tab.pgc && status > 0) {
                    val key = section.copy(filter = status)
                    val target = pages.value[key]
                    if (target != null && !target.loading && target.error == null) {
                        update(key, target.copy(items = items + target.items.filterNot { it.id in ids }))
                    }
                }
                if (batch && remaining.isEmpty() && page.hasMore && !page.loadingMore) load(section)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                update(section, pages.value.getValue(section).copy(busy = false, notice = failure.message ?: "操作失败"))
            }
        }
    }

    fun clearNotice(section: FavoriteSection) {
        update(section, pages.value.getValue(section).copy(notice = null))
    }
}
