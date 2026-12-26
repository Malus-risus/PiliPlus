package com.example.piliplus.feature.browse

import java.time.LocalDate
import java.time.ZoneOffset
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchResultsLogicTest {
    @Test fun defaultTabFiltersMatchAllSixSearchTabs() {
        assertEquals(6, searchTabs.size)
        val video = searchTabFilters(0)
        assertEquals("all", video["type"])
        assertEquals("false", video["initialized"])
        assertEquals("", video["order"])
        assertEquals("0", video["duration"])
        assertEquals("0", video["tids"])
        assertEquals("live_room", searchTabFilters(3)["type"])
        assertEquals("bili_user", searchTabFilters(4)["type"])
        assertEquals("article", searchTabFilters(5)["type"])
    }

    @Test fun publicationPresetsAndCustomDateRangeValidateBoundaries() {
        val today = LocalDate.of(2026, 6, 15)
        val base = SearchResultFilters(searchTabFilters(0))

        val day = base.publication(1, today, ZoneOffset.UTC)
        assertEquals(1, day.pubTime)
        assertEquals("true", day.values["initialized"])
        assertEquals(
            searchDateRange(today, today, ZoneOffset.UTC)["pubtime_begin_s"],
            day.values["pubtime_begin_s"],
        )

        val unlimited = day.publication(0, today, ZoneOffset.UTC)
        assertEquals(0, unlimited.pubTime)
        assertEquals("", unlimited.values["pubtime_begin_s"])
        assertEquals("", unlimited.values["pubtime_end_s"])

        val custom = base.copy(begin = LocalDate.of(2026, 6, 1), end = today)
            .date(first = true, date = LocalDate.of(2026, 6, 10), today = today, zone = ZoneOffset.UTC)
        assertNull(custom.pubTime)
        assertTrue(custom.customBegin)
        assertFalse(custom.customEnd)

        assertTrue(runCatching { base.publication(99, today, ZoneOffset.UTC) }.isFailure)
        assertTrue(runCatching { base.date(true, LocalDate.of(2009, 6, 25), today, ZoneOffset.UTC) }.isFailure)
    }

    private fun query(filters: SearchResultFilters, page: Int = 1) = searchQuery(
        BrowseRequest("searchResult", mapOf("keyword" to "测试"), filters.values, page, emptyMap(), null)
    )

    @Test fun publicationUsesInclusiveLocalDaysAndClearsBackToAll() {
        val today = LocalDate.of(2026, 6, 15)
        val zone = ZoneOffset.ofHours(8)
        val base = SearchResultFilters(searchTabFilters(0), begin = today.minusDays(10), end = today)
        for ((index, days) in listOf(1 to 1L, 2 to 7L, 3 to 180L)) {
            val filtered = base.publication(index, today, zone)
            val params = query(filtered)
            assertEquals("video", params["search_type"])
            assertEquals(today.minusDays(days - 1).atStartOfDay().toEpochSecond(zone), params["pubtime_begin_s"])
            assertEquals(today.plusDays(1).atStartOfDay().toEpochSecond(zone) - 1, params["pubtime_end_s"])
            assertEquals("all", query(filtered.publication(0, today))["search_type"])
        }
        assertTrue(runCatching { base.date(false, today.plusDays(1), today) }.isFailure)
        assertTrue(runCatching { base.date(false, today.minusDays(11), today) }.isFailure)
        val custom = base.date(false, today.minusDays(3), today, zone)
        assertTrue(custom.customEnd)
        assertEquals("video", query(custom)["search_type"])
    }

    @Test fun requestsMatchInitialAndFilteredSearchContracts() {
        val video = SearchResultFilters(searchTabFilters(0))
        assertFalse(query(video).containsKey("duration"))
        assertEquals("video", query(video, 2)["search_type"])
        val params = query(video.change(mapOf("order" to "click", "duration" to "2", "tids" to "36")))
        assertEquals("video", params["search_type"])
        assertEquals("click", params["order"])
        assertEquals(2, params["duration"])
        assertEquals(36, params["tids"])
        val live = SearchResultFilters(searchTabFilters(3))
        assertFalse(query(live).containsKey("order"))
        assertTrue(runCatching { query(live.change(mapOf("order" to "online"))) }.isFailure)
        val article = SearchResultFilters(searchTabFilters(5))
        assertFalse(query(article).containsKey("category_id"))
        val sorted = query(article.change(mapOf("category_id" to "41", "order" to "scores")))
        assertEquals("scores", sorted["order"])
        assertEquals(41, sorted["category_id"])
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun switchingTabsRetainsResultsAndOnlyReloadsTheFilteredPanel() = runTest {
        val requests = mutableListOf<BrowseRequest>()
        val source = object : BrowseDataSource {
            override suspend fun load(request: BrowseRequest): BrowsePage {
                requests += request
                return BrowsePage(listOf(BrowseItem("42", "首条")))
            }
        }
        val store = ViewModelStore()
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val factory = viewModelFactory {
                initializer { SearchResultsViewModel(source, mapOf("keyword" to "cvid42"), null) }
            }
            val model = ViewModelProvider(store, factory).get(SearchResultsViewModel::class.java)
            val users = model.panel(4)
            advanceUntilIdle()
            assertFalse(searchQuery(requests.single()).containsKey("user_type"))
            val (order, sort) = userOrderValues[2]
            model.apply(4, model.filters.value[4].change(mapOf("order" to order, "order_sort" to sort, "user_type" to "3")))
            advanceUntilIdle()
            val params = searchQuery(requests.last())
            assertEquals("fans", params["order"])
            assertEquals(1, params["order_sort"])
            assertEquals(3, params["user_type"])
            val articles = model.panel(5)
            assertEquals("42", model.autoTarget(5, articles.state.value)?.second?.get("cvid"))
            advanceUntilIdle()
            assertNull(model.autoTarget(5, articles.state.value))
            assertTrue(users === model.panel(4))
            assertEquals("fans", users.state.value.filters["order"])
            assertEquals("", articles.state.value.filters["order"])
            assertEquals(listOf("bili_user", "bili_user", "article"), requests.map { it.parameters["type"] })
        } finally {
            store.clear()
            Dispatchers.resetMain()
        }
    }

    @Test fun videoAutoTargetRequiresAnExactIdentifierOrMatchingFirstResult() {
        assertEquals("42", searchAutoTarget("all", "av42")?.second?.get("aid"))
        assertEquals("BV1a23456789", searchAutoTarget("all", "BV1a23456789")?.second?.get("bvid"))
        assertNull(searchAutoTarget("all", "av42 test"))
        assertNull(searchAutoTarget("all", "42", "43"))
        assertEquals("42", searchAutoTarget("all", "42", "42")?.second?.get("aid"))
        assertNull(searchAutoTarget("bili_user", "av42"))
    }
}
