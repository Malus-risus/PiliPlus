package com.example.piliplus.feature.browse

import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchViewModelTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun editingTheResultKeywordRefreshesSuggestionsButOrdinaryReturnDoesNot() = runTest {
        val terms = mutableListOf<String>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                terms += request.parameters.getValue("term")
                return BrowsePage(listOf(BrowseItem("1", "建议")))
            }
        }
        val history = object : SearchHistoryStore {
            override suspend fun options() = SearchOptions(hot = false, discovery = false)
            override suspend fun words() = emptyList<String>()
            override suspend fun record(enabled: Boolean) = Unit
            override suspend fun add(word: String) = Unit
            override suspend fun remove(word: String) = Unit
            override suspend fun replace(words: List<String>) = Unit
            override suspend fun read(uri: Uri): String = error("Unexpected file read")
            override suspend fun write(uri: Uri, text: String): Unit = error("Unexpected file write")
        }
        val store = ViewModelStore()
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val factory = viewModelFactory {
                initializer { SearchViewModel(source, history, SearchSessions(), mapOf("text" to "旧词"), null) }
            }
            val model = ViewModelProvider(store, factory).get(SearchViewModel::class.java)
            advanceUntilIdle()
            model.change("新词")
            model.resume()
            advanceUntilIdle()
            assertEquals(listOf("旧词", "新词"), terms)

            model.editResultKeyword("旧词")
            advanceUntilIdle()
            assertEquals(listOf("旧词", "新词"), terms)

            model.editResultKeyword("新词")
            advanceUntilIdle()
            assertEquals(listOf("旧词", "新词", "新词"), terms)
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }
}
