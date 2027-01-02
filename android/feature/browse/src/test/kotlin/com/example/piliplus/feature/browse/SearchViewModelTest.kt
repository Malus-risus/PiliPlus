package com.example.piliplus.feature.browse

import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchViewModelTest {
    @Test fun webSearchWithoutAKeywordStaysInTheInputWhenSelfHandled() {
        assertNull(searchLink("https://search.bilibili.com/all"))
        assertNull(searchLink("https://www.bilibili.com/search?keyword=test"))
        assertEquals("search" to emptyMap<String, String>(), searchLink("bilibili://search"))
        assertEquals("searchResult" to mapOf("keyword" to ""), searchLink("https://search.bilibili.com/all?keyword="))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun submittingVisibleFirstHistoryWordWithRecordingOffInTheUiStillChecksTheCurrentStore() = runTest {
        val added = mutableListOf<String>()
        var accepted = 0
        val savedWords = MutableStateFlow(listOf("same"))
        val history = object : SearchHistoryStore, SearchHistoryOperation {
            override fun acceptOperation() = this.also { accepted++ }
            override suspend fun options() = SearchOptions(record = false, hot = false, discovery = false)
            override val words = savedWords
            override suspend fun record(enabled: Boolean) = Unit
            override suspend fun add(word: String) { added += word }
            override suspend fun remove(word: String) = Unit
            override suspend fun replace(words: List<String>) = Unit
            override suspend fun read(uri: Uri): String = error("Unexpected file read")
            override suspend fun write(uri: Uri, text: String): Unit = error("Unexpected file write")
        }
        val store = ViewModelStore()
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val source = object : BrowseDataSource {
                override suspend fun load(request: BrowseRequest) = BrowsePage(emptyList())
            }
            val factory = viewModelFactory {
                initializer { SearchViewModel(source, history, SearchSessions(), mapOf("text" to "same"), null) }
            }
            val model = ViewModelProvider(store, factory).get(SearchViewModel::class.java)
            advanceUntilIdle()
            assertEquals(listOf("same"), model.state.value.history)
            model.submit()
            assertEquals(1, accepted)
            assertEquals(emptyList<String>(), added)
            advanceUntilIdle()
            assertEquals(1, accepted)
            assertEquals(listOf("same"), added)

            // An archive restore or reset changes the open search without a resume or local edit.
            savedWords.value = listOf("restored", "same", "restored")
            advanceUntilIdle()
            assertEquals(savedWords.value, model.state.value.history)
            savedWords.value = emptyList()
            advanceUntilIdle()
            assertEquals(emptyList<String>(), model.state.value.history)
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun editingTheResultKeywordRefreshesSuggestionsButOrdinaryReturnDoesNot() = runTest {
        val terms = mutableListOf<String>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                terms += request.parameters.getValue("term")
                return BrowsePage(listOf(BrowseItem("1", "建议")))
            }
        }
        val history = object : SearchHistoryStore, SearchHistoryOperation {
            override fun acceptOperation() = this
            override suspend fun options() = SearchOptions(hot = false, discovery = false)
            override val words = flowOf(emptyList<String>())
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
