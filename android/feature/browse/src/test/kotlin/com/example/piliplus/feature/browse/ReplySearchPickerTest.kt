package com.example.piliplus.feature.browse

import com.example.piliplus.core.data.ReplySearchItem
import com.example.piliplus.core.data.ReplySearchPage
import com.example.piliplus.core.data.ReplySearchType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplySearchPickerTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun paginationAndRefreshKeepTabsIndependentUntilSubmission() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val video = ReplySearchType.VIDEO
            val article = ReplySearchType.ARTICLE
            val model = ReplySearchPickerViewModel({ page, kind, oid, type, keyword ->
                assertEquals(42L, oid)
                assertEquals(1, type)
                val item = ReplySearchItem("$keyword-$kind-$page", "/$page", "", null, null, null)
                ReplySearchPage(listOf(item), page < 2)
            }, 42L, 1)
            model.submit("A")
            runCurrent()
            model.loadMore(video, 0)
            runCurrent()
            model.refresh(article)
            runCurrent()
            assertEquals(listOf("A-VIDEO-1", "A-VIDEO-2"), model.state.value.getValue(video).items.map { it.title })
            assertEquals("A-ARTICLE-1", model.state.value.getValue(article).items.single().title)
            model.submit("B")
            runCurrent()
            for (kind in ReplySearchType.entries) {
                assertEquals("B-$kind-1", model.state.value.getValue(kind).items.single().title)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun gridUsesFlutterMaximumTileWidthAndAtLeastOneColumn() {
        assertEquals(1, replySearchGridColumns(479.dp))
        assertEquals(1, replySearchGridColumns(480.dp))
        assertEquals(2, replySearchGridColumns(481.dp))
        assertEquals(3, replySearchGridColumns(960.dp + 1.dp))
        assertEquals(2, replySearchGridColumns(401.dp, 400.dp))
    }

    @Test
    fun appendsPagesAndStopsWhenCursorHasNoNextPage() {
        val first = ReplySearchItem("first", "/first", "", null, null, null)
        val second = ReplySearchItem("second", "/second", "", null, null, null)
        val state = appendReplySearchPage(ReplySearchTabState(), ReplySearchPage(listOf(first), true), replace = true)
        val next = appendReplySearchPage(state.copy(loading = true), ReplySearchPage(listOf(second), false), replace = false)

        assertEquals(listOf(first, second), next.items)
        assertEquals(3, next.nextPage)
        assertFalse(next.hasNext)
        assertFalse(next.loading)
    }

    @Test
    fun replacementStartsPaginationOverAndDropsPreviousResults() {
        val old = ReplySearchItem("old", "/old", "", null, null, null)
        val current = ReplySearchItem("current", "/current", "", null, null, null)
        val state = ReplySearchTabState(items = listOf(old), nextPage = 4, hasNext = true, loading = true)
        val result = appendReplySearchPage(state, ReplySearchPage(listOf(current), true), replace = true)

        assertEquals(listOf(current), result.items)
        assertEquals(2, result.nextPage)
        assertTrue(result.hasNext)
    }
}
