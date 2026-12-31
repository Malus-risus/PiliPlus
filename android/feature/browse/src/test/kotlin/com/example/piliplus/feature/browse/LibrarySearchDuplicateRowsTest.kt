package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibrarySearchDuplicateRowsTest {
    @Test fun deletingOnlyRowStillReceivesTheNextPage() = deleteBeforeAppend(onlyRow = true)

    @Test fun deletingOneOfTwoRowsKeepsTheOriginalNextPageInOrder() = deleteBeforeAppend(onlyRow = false)

    @Test fun retryAfterDeletingOnlyRowStillRequestsPageTwo() = deleteBeforeAppend(onlyRow = true, failOnce = true)

    private fun deleteBeforeAppend(onlyRow: Boolean, failOnce: Boolean = false) {
        val requested = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        try {
            withFixture(searchOverride = { search ->
                when (search) {
                    "old:1" -> if (onlyRow) page(A) else page(A, B)
                    "old:2" -> {
                        val firstAttempt = requested.complete(Unit)
                        check(release.await(15, TimeUnit.SECONDS))
                        if (failOnce && firstAttempt) """{"code":-400,"message":"追加失败"}""" else page(C, C)
                    }
                    else -> error("Unexpected request $search")
                }
            }) { fixture ->
                val vm = fixture.vm
                vm.submitSearch(mapOf("keyword" to "old"))
                val first = vm.state.first { !it.loading && it.items.isNotEmpty() }.items
                vm.loadMore()
                requested.await()
                vm.historyAction(first.first(), delete = true)
                vm.selection.first { !it.working && it.notice == "已删除" }
                assertEquals(first.drop(1), vm.state.value.items)
                assertTrue(vm.state.value.loadingMore)
                release.countDown()
                if (failOnce) {
                    val failed = vm.state.first { !it.loadingMore && it.error != null }
                    assertEquals(first.drop(1), failed.items)
                    assertTrue(failed.hasMore)
                    assertEquals(1, failed.page)
                    vm.retry()
                }
                val rows = vm.state.first { !it.loadingMore && it.page == 2 }.items
                assertEquals(first.drop(1).map { it.title } + listOf("C", "C"), rows.map { it.title })
                assertEquals(rows.size, rows.toSet().size)
                val expected = if (failOnce) listOf("old:1", "old:2", "old:2") else listOf("old:1", "old:2")
                assertEquals(expected, fixture.searches.toList())
                assertEquals(listOf("archive_11"), fixture.deletedKids.toList())
            }
        } finally {
            release.countDown()
        }
    }

    @Test fun secondIdenticalRowSelectsAndDeletesItsOwnOccurrence() = withFixture { fixture ->
        val vm = fixture.vm
        val rows = loadDuplicates(vm)
        val (first, middle, last) = rows
        vm.toggleSelection(last)
        assertEquals(setOf(last), vm.selection.value.checked)
        vm.selectAll()
        assertEquals(3, vm.selection.value.checked.size)
        assertEquals(rows.toSet(), vm.selection.value.checked)

        vm.prepare(LibraryEdit.DELETE)
        assertEquals(LibraryEdit.DELETE, vm.selection.value.edit)
        vm.dismiss()
        assertNull(vm.selection.value.edit)
        assertEquals(3, vm.selection.value.checked.size)
        vm.select(emptySet())
        assertTrue(vm.selection.value.checked.isEmpty())
        assertTrue(fixture.deletedKids.isEmpty())

        vm.historyAction(last, delete = true)
        vm.selection.first { !it.working && it.notice == "已删除" }
        assertEquals(listOf(first, middle), vm.state.value.items)
        assertEquals(listOf("archive_11"), fixture.deletedKids.toList())
    }

    @Test fun batchDeleteSendsKidsInListOrderAndRetainsSelectionOnFailure() = withFixture(
        delete = { call -> if (call == 1) """{"code":-400,"message":"暂时无法删除"}""" else SUCCESS },
    ) { fixture ->
        val vm = fixture.vm
        val rows = loadDuplicates(vm)
        listOf(rows[1], rows[2], rows[0]).forEach(vm::toggleSelection)
        vm.prepare(LibraryEdit.DELETE)
        vm.confirm(null)
        val failed = vm.selection.first { !it.working && it.notice == "暂时无法删除" }
        assertEquals(rows, vm.state.value.items)
        assertEquals(rows.toSet(), failed.checked)
        assertEquals(LibraryEdit.DELETE, failed.edit)
        assertEquals(listOf("archive_11,archive_22,archive_11"), fixture.deletedKids.toList())

        vm.clearEditNotice()
        vm.confirm(null)
        val succeeded = vm.selection.first { !it.working && it.notice == "已删除" }
        assertTrue(succeeded.checked.isEmpty())
        assertNull(succeeded.edit)
        vm.state.first { !it.loading && it.items.isEmpty() && !it.hasMore }
        assertEquals(List(2) { "archive_11,archive_22,archive_11" }, fixture.deletedKids.toList())
        assertEquals(listOf("old:1", "old:2", "old:1"), fixture.searches.toList())
    }

    @Test fun lateDeleteDoesNotRemoveAnIdenticalRowFromNewResults() {
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        try {
            withFixture(delete = {
                started.complete(Unit)
                check(release.await(15, TimeUnit.SECONDS))
                SUCCESS
            }) { fixture ->
                val vm = fixture.vm
                val old = loadDuplicates(vm)
                vm.historyAction(old.last(), delete = true)
                started.await()
                vm.submitSearch(mapOf("keyword" to "new"))
                val new = vm.state.first { !it.loading && it.filters["keyword"] == "new" && it.items.size == 2 }.items
                assertEquals(old.last().raw, new.first().raw)
                assertNotEquals(old.last(), new.first())
                assertEquals(listOf("A", "C"), new.map { it.title })

                release.countDown()
                val settled = vm.selection.first { !it.working }
                assertNull(settled.notice)
                assertEquals(new, vm.state.value.items)
                assertEquals(listOf("archive_11"), fixture.deletedKids.toList())
                assertEquals(listOf("old:1", "old:2", "new:1"), fixture.searches.toList())
            }
        } finally {
            release.countDown()
        }
    }

    private suspend fun loadDuplicates(vm: LibrarySearchViewModel): List<BrowseItem> {
        vm.submitSearch(mapOf("keyword" to "old"))
        val first = vm.state.first { !it.loading && it.items.size == 2 }.items
        vm.toggleSelection(first.first())
        vm.loadMore()
        val rows = vm.state.first { !it.loadingMore && it.page == 2 && it.items.size == 3 }.items
        assertEquals(listOf("A", "B", "A"), rows.map { it.title })
        assertEquals(rows.first().raw, rows.last().raw)
        assertEquals(rows.first().id, rows.last().id)
        assertNotEquals(rows.first(), rows.last())
        assertEquals(setOf(rows.first()), vm.selection.value.checked)
        vm.select(emptySet())
        return rows
    }

    private fun withFixture(
        delete: (Int) -> String = { SUCCESS }, searchOverride: ((String) -> String)? = null,
        test: suspend (Fixture) -> Unit,
    ) = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            withTimeout(10_000) { test(Fixture(delete, searchOverride)) }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private class Fixture(delete: (Int) -> String, searchOverride: ((String) -> String)?) {
        val deletedKids = CopyOnWriteArrayList<String>()
        val searches = CopyOnWriteArrayList<String>()
        private val session = object : NetworkSession by AnonymousSession {
            override val csrf = "fixture-csrf"
            override fun bind(url: String): NetworkSession = this
            override fun csrfFor(url: String) = csrf
        }
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                BiliEndpoints.searchHistory -> {
                    check(request.method == "GET")
                    val search = "${request.url.queryParameter("keyword")}:${request.url.queryParameter("pn")}"
                    searches += search
                    searchOverride?.invoke(search) ?: when (search) {
                        "old:1" -> if (deletedKids.size >= 2) page() else page(A, B)
                        "old:2" -> page(A)
                        "new:1" -> page(A, C)
                        else -> error("Unexpected history search $search")
                    }
                }
                BiliEndpoints.delHistory -> {
                    check(request.method == "POST")
                    val form = request.body as FormBody
                    val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
                    check(fields["csrf"] == "fixture-csrf")
                    deletedKids += checkNotNull(fields["kid"])
                    delete(deletedKids.size)
                }
                else -> error("Unexpected endpoint ${request.url.encodedPath}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        val vm = LibrarySearchViewModel.create(BiliApiClient(session = session, client = client),
            "historySearch", emptyMap(), 42L)
    }

    private companion object {
        const val A = """{"title":"A","kid":11,"history":{"oid":101,"business":"archive"}}"""
        const val B = """{"title":"B","kid":22,"history":{"oid":102,"business":"archive"}}"""
        const val C = """{"title":"C","kid":33,"history":{"oid":103,"business":"archive"}}"""
        const val SUCCESS = """{"code":0,"data":{}}"""

        fun page(vararg rows: String) = """{"code":0,"data":{"list":[${rows.joinToString(",")}]}}"""
    }
}
