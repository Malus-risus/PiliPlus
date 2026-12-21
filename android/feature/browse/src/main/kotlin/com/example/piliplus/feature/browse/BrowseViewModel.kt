package com.example.piliplus.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class BrowseViewModel(
    private val source: BrowseDataSource,
    private val route: String,
    private val arguments: Map<String, String>,
    private val currentMid: Long?,
) : ViewModel() {
    private val mutableState = MutableStateFlow(BrowseState(filters = arguments))
    val state: StateFlow<BrowseState> = mutableState.asStateFlow()
    val capabilities: Set<String> get() = source.capabilities
    private var loadJob: Job? = null
    private var generation = 0
    private val mutableNavigation = MutableStateFlow<Pair<String, Map<String, String>>?>(null)
    val navigation: StateFlow<Pair<String, Map<String, String>>?> = mutableNavigation.asStateFlow()

    init {
        if (route != "dynamicEditor") refresh()
    }

    fun filters(values: Map<String, String>) {
        mutableState.update { it.copy(filters = it.filters + values) }
        refresh(clear = true)
    }

    fun refresh(clear: Boolean = false) {
        loadJob?.cancel()
        generation += 1
        mutableState.update {
            it.copy(
                loading = true, loadingMore = false, error = null, page = 1,
                cursor = emptyMap(), hasMore = true,
                items = if (clear) emptyList() else it.items,
                header = if (clear) null else it.header,
            )
        }
        load(1, emptyMap(), append = false)
    }

    fun loadMore() {
        val state = mutableState.value
        if (state.loading || state.loadingMore || !state.hasMore) return
        mutableState.update { it.copy(loadingMore = true, error = null) }
        load(state.page + 1, state.cursor, append = true)
    }

    private fun load(page: Int, cursor: Map<String, String>, append: Boolean) {
        val requestGeneration = generation
        val filters = mutableState.value.filters
        loadJob = viewModelScope.launch {
            try {
                val result = source.load(BrowseRequest(route, arguments, filters, page, cursor, currentMid))
                if (generation != requestGeneration) return@launch
                mutableState.update { old ->
                    val items = if (append) (old.items + result.items).distinctBy { it.kind to it.id } else result.items
                    val noProgress = append && items.size == old.items.size && result.cursor == cursor
                    old.copy(
                        items = items, header = result.header ?: if (append) old.header else null,
                        loading = false, loadingMore = false, error = null,
                        page = page, cursor = result.cursor, hasMore = result.hasMore && !noProgress,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (generation == requestGeneration) mutableState.update {
                    it.copy(loading = false, loadingMore = false,
                        error = failure.message?.takeIf(String::isNotBlank) ?: "加载失败，请重试")
                }
            }
        }
    }

    fun perform(name: String, item: BrowseItem? = null, values: Map<String, String> = emptyMap()) {
        if (mutableState.value.busy) return
        if (name !in source.capabilities) {
            mutableState.update { it.copy(notice = "此操作的数据适配尚未完成") }
            return
        }
        mutableState.update { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            try {
                val result = source.perform(BrowseAction(name, route, arguments, item, values, currentMid))
                mutableState.update { it.copy(busy = false, notice = result.message) }
                result.navigation?.let { mutableNavigation.value = it }
                if (result.refresh && route != "dynamicEditor") refresh()
            } catch (cancelled: CancellationException) {
                mutableState.update { it.copy(busy = false) }
                throw cancelled
            } catch (failure: Exception) {
                mutableState.update { it.copy(busy = false,
                    notice = failure.message?.takeIf(String::isNotBlank) ?: "操作失败，请重试") }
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
