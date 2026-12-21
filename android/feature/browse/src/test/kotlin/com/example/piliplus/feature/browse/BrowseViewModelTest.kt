package com.example.piliplus.feature.browse

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowseViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    @Before fun mainDispatcher() { Dispatchers.setMain(dispatcher) }
    @After fun cleanUp() { store.clear(); Dispatchers.resetMain() }
    private fun vm(source: BrowseDataSource, args: Map<String, String> = emptyMap()): BrowseViewModel {
        val vm = ViewModelProvider(store, BrowseViewModel.Factory(source, "home", args, 42L))[BrowseViewModel::class.java]
        return vm
    }

    @Test fun staleResponseCannotOverwriteChangedFilters() = runTest(dispatcher) {
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                val term = request.filters["keyword"] ?: "old"
                if (term == "old") withContext(NonCancellable) { delay(100) } else delay(1)
                return BrowsePage(listOf(BrowseItem(term, term)))
            }
        }
        val vm = vm(source)
        runCurrent()
        vm.filters(mapOf("keyword" to "new"))
        advanceUntilIdle()
        assertEquals(listOf("new"), vm.state.value.items.map { it.id })
        assertEquals("new", vm.state.value.filters["keyword"])
        assertFalse(vm.state.value.loading)
    }

    @Test fun failedPageDoesNotAdvanceAndRetriesTheSameCursor() = runTest(dispatcher) {
        val requests = mutableListOf<BrowseRequest>()
        var failNext = true
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request
                if (request.page == 1) return BrowsePage(listOf(BrowseItem("a", "a")), mapOf("offset" to "A"), true)
                if (failNext) { failNext = false; throw IllegalStateException("temporary failure") }
                return BrowsePage(listOf(BrowseItem("b", "b")), mapOf("offset" to "B"), false)
            }
        }
        val vm = vm(source)
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(1, vm.state.value.page)
        assertEquals(listOf("a"), vm.state.value.items.map { it.id })
        assertEquals("temporary failure", vm.state.value.error)
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 2), requests.map { it.page })
        assertEquals(mapOf("offset" to "A"), requests[2].cursor)
        assertEquals(listOf("a", "b"), vm.state.value.items.map { it.id })
        assertNull(vm.state.value.error)
    }

    @Test fun duplicateItemsWithAnAdvancedCursorCanStillLoadTheNextPage() = runTest(dispatcher) {
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = when (request.page) {
                1 -> BrowsePage(listOf(BrowseItem("a", "a")), mapOf("offset" to "A"), true)
                2 -> BrowsePage(listOf(BrowseItem("a", "a")), mapOf("offset" to "B"), true)
                else -> BrowsePage(listOf(BrowseItem("b", "b")), mapOf("offset" to "C"), false)
            }
        }
        val vm = vm(source)
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertTrue(vm.state.value.hasMore)
        assertEquals(listOf("a"), vm.state.value.items.map { it.id })
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), vm.state.value.items.map { it.id })
        assertFalse(vm.state.value.hasMore)
    }

    @Test fun repeatedPageWithoutCursorProgressStops() = runTest(dispatcher) {
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) =
                BrowsePage(listOf(BrowseItem("a", "a")), mapOf("offset" to "same"), true)
        }
        val vm = vm(source)
        advanceUntilIdle()
        vm.loadMore()
        advanceUntilIdle()
        assertFalse(vm.state.value.hasMore)
        assertEquals(1, vm.state.value.items.size)
    }

    @Test fun unsupportedActionCannotClaimSuccessOrCallTheAdapter() = runTest(dispatcher) {
        var calls = 0
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest) = BrowsePage(emptyList())
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                calls += 1
                return BrowseActionResult("success")
            }
        }
        val vm = vm(source)
        advanceUntilIdle()
        vm.perform("follow", BrowseItem("9", "用户"))
        advanceUntilIdle()
        assertEquals(0, calls)
        assertTrue(vm.state.value.notice!!.contains("尚未完成"))
        assertFalse(vm.state.value.busy)
    }

    @Test fun actionFailurePreservesContentAndClearsBusyState() = runTest(dispatcher) {
        val source = object : BrowseDataSource {
            override val capabilities = setOf("follow")
            override suspend fun load(request: BrowseRequest) = BrowsePage(listOf(BrowseItem("a", "a")))
            override suspend fun perform(action: BrowseAction): BrowseActionResult =
                throw IllegalStateException("request rejected")
        }
        val vm = vm(source)
        advanceUntilIdle()
        vm.perform("follow", BrowseItem("9", "用户"))
        advanceUntilIdle()
        assertEquals("request rejected", vm.state.value.notice)
        assertEquals(listOf("a"), vm.state.value.items.map { it.id })
        assertFalse(vm.state.value.busy)
    }

    @Test fun currentAccountAndArgumentsReachTheActionBoundary() = runTest(dispatcher) {
        var captured: BrowseAction? = null
        val source = object : BrowseDataSource {
            override val capabilities = setOf("follow")
            override suspend fun load(request: BrowseRequest) = BrowsePage(emptyList())
            override suspend fun perform(action: BrowseAction): BrowseActionResult {
                captured = action
                return BrowseActionResult("已更新", refresh = false,
                    navigation = "member" to mapOf("mid" to "9"))
            }
        }
        val vm = vm(source, mapOf("mid" to "9"))
        advanceUntilIdle()
        vm.perform("follow", BrowseItem("9", "用户"))
        advanceUntilIdle()
        assertEquals(42L, captured!!.currentMid)
        assertEquals("9", captured!!.arguments["mid"])
        assertEquals("follow", captured!!.name)
        assertEquals("member", vm.navigation.value!!.first)
        assertEquals("已更新", vm.state.value.notice)
    }
}
