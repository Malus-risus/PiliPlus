package com.example.piliplus.feature.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class SearchResultsViewModel(
    private val source: BrowseDataSource,
    private val args: Map<String, String>,
    private val mid: Long?,
) : ViewModel() {
    private val store = ViewModelStore()
    private val mutable = MutableStateFlow(searchTabs.indices.map { SearchResultFilters(searchTabFilters(it)) })
    val filters = mutable.asStateFlow()

    private val checked = mutableSetOf<Int>()

    fun autoTarget(index: Int, state: BrowseState): SearchTarget? {
        if (index in checked) return null
        val type = searchTabs[index].first
        val keyword = args["keyword"].orEmpty()
        val direct = searchAutoTarget(type, keyword)
        if (direct == null && (state.loading || state.error != null)) return null
        checked += index
        return direct ?: searchAutoTarget(type, keyword, state.items.firstOrNull()?.raw?.str("aid"))
    }

    fun panel(index: Int): BrowseViewModel {
        val factory = BrowseViewModel.Factory(source, "searchResult", args + filters.value[index].values, mid)
        return ViewModelProvider(store, factory).get(index.toString(), BrowseViewModel::class.java)
    }

    fun apply(index: Int, next: SearchResultFilters) {
        val model = panel(index)
        mutable.value = filters.value.mapIndexed { i, old -> if (i == index) next else old }
        model.filters(next.values)
    }

    override fun onCleared() { store.clear() }
}
