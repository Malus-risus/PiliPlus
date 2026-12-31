package com.example.piliplus.feature.player

import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class MediaQueueTest {
    private val args = mapOf("sourceType" to "fav", "mediaId" to "123", "desc" to "true",
        "isContinuePlaying" to "true", "oid" to "2", "count" to "4")
    private val initial = requireNotNull(MediaQueue.from(args))
    private val page = mediaEntries(Json.parseToJsonElement("""{"media_list":[
        {"id":2,"type":2,"bv_id":"BV2","title":"中","pages":[{"id":20},{"id":21}]},
        {"id":3,"type":24,"title":"不可用"},
        {"id":4,"type":2,"bv_id":"BV4","title":"末","pages":[{"id":40}]}
    ]}""").jsonObject)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun failedReversePreservesTheQueueAndRetrySelectsTheFirstPlayableVideo() = runBlocking {
        val server = MockWebServer()
        val response = MockResponse.Builder().body("""{"code":0,"data":{"media_list":[
            {"id":1,"type":24},{"id":2,"type":2,"bv_id":"BV2","pages":[{"id":20}]}
        ]}}""").build()
        server.enqueue(response)
        server.enqueue(MockResponse.Builder().body("""{"code":-400,"message":"请求失败"}""").build())
        server.enqueue(response)
        server.enqueue(MockResponse.Builder().body("""{"code":0,"data":{}}""").build())
        server.start()
        Dispatchers.setMain(Dispatchers.Unconfined)
        val model = MediaQueueViewModel(BiliRepository(BiliApiClient(baseUrl = server.url("/").toString())), initial)
        try {
            withTimeout(5000) {
                val loaded = requireNotNull(model.state.first { it?.loading == false })
                assertEquals(2, loaded.entries.size)
                assertTrue(server.takeRequest().requestLine.contains(BiliEndpoints.mediaList))
                model.load(reverse = true)
                val failed = requireNotNull(model.state.first { it?.notice != null })
                assertEquals(loaded.entries, failed.entries)
                assertTrue(failed.descending)
                model.load(reverse = true)
                val reversed = requireNotNull(model.state.first { it?.pending != null })
                assertFalse(reversed.descending)
                assertEquals("BV2", reversed.pending?.bvid)
                model.consumed()
                assertNull(model.state.value?.pending)
                model.addLater(reversed.entries.last())
                val added = requireNotNull(model.state.first { it?.notice != null })
                assertEquals("yeah！稍后再看", added.notice)
                assertEquals(reversed.entries, added.entries)
                model.clearNotice()
                assertNull(model.state.value?.notice)
            }
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
            server.close()
        }
    }

    @Test fun onlyWatchLaterAndOwnFavoritesExposeRemoval() {
        assertFalse(initial.allowRemoval)
        val owner = args + ("isOwner" to "true")
        assertTrue(requireNotNull(MediaQueue.from(owner)).reversed().allowRemoval)
        assertFalse(requireNotNull(MediaQueue.from(owner + ("sourceType" to "playlist"))).allowRemoval)
        assertTrue(requireNotNull(MediaQueue.from(args + ("sourceType" to "watchLater"))).allowRemoval)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun ownerFlagCannotRemoveFromAnotherAccountsFolder() = runBlocking {
        val server = MockWebServer()
        for (data in listOf(
            """{"media_list":[{"type":2,"id":1},{"type":2,"id":2}]}""",
            """{"mid":42}""",
            """{"info":{"id":123,"upper":{"mid":88}}}""",
        )) server.enqueue(MockResponse.Builder().body("""{"code":0,"data":$data}""").build())
        server.start()
        Dispatchers.setMain(Dispatchers.Unconfined)
        val model = MediaQueueViewModel(BiliRepository(BiliApiClient(baseUrl = server.url("/").toString())),
            initial.copy(ownedFolder = true))
        try {
            withTimeout(5000) {
                val queue = requireNotNull(model.state.first { it?.loading == false })
                model.remove(queue.entries.last())
                val failed = requireNotNull(model.state.first { it?.notice != null })
                assertEquals("无法编辑此收藏夹", failed.notice)
                assertEquals(queue.entries, failed.entries)
                assertEquals(3, server.requestCount)
            }
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
            server.close()
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun retiredWatchLaterCannotDispatchRemovalFromThePreviousQueue() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse.Builder().body("""{"code":0,"data":{"media_list":[
            {"id":2,"type":2},{"id":3,"type":2}]}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"code":0,"data":{}}""").build())
        server.start()
        var active = true
        val session = object : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession {
                if (!active) throw IOException("账号已切换")
                return AnonymousSession
            }
        }
        val api = BiliApiClient(session, baseUrl = server.url("/").toString())
        val repository = BiliRepository(BiliApiClient(baseUrl = server.url("/").toString()))
        val later = requireNotNull(MediaQueue.from(args + ("sourceType" to "watchLater")))
        Dispatchers.setMain(Dispatchers.Unconfined)
        val model = MediaQueueViewModel(repository, later, api)
        try {
            withTimeout(5000) {
                val current = requireNotNull(model.state.first { it?.loading == false })
                assertEquals(listOf(2L, 3L), current.entries.map { it.id })
                active = false
                model.remove(current.entries.last())
                val refused = requireNotNull(model.state.first { it?.notice != null })
                assertEquals("账号已切换", refused.notice)
                assertEquals(current.entries, refused.entries)
                assertNull(MediaQueueViewModel(repository, later).state.value)
                assertEquals(1, server.requestCount)
            }
            Unit
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
            server.close()
        }
    }

    @Test fun initialAndAdjacentPagesUseDifferentCursors() {
        val first = initial.query()
        assertEquals(3, first["type"])
        assertEquals(123L, first["biz_id"])
        assertEquals(2L, first["oid"])
        assertFalse("otype" in first)
        assertEquals(true, first["with_current"])
        val queue = initial.merge(page, false)
        assertEquals(4L, queue.query()["oid"])
        assertEquals(2L, queue.query()["otype"])
        assertEquals(false, queue.query()["with_current"])
        assertEquals(true, queue.query(true)["direction"])
        assertEquals(2L, queue.query(true)["oid"])
        assertTrue(queue.merge(page, false).end)
        assertFalse(queue.merge(page, false).start)
        val reverse = queue.reversed().query()
        assertEquals(false, reverse["desc"])
        assertFalse("oid" in reverse)
        assertEquals(false, reverse["with_current"])
    }

    @Test fun partsPrecedeNextPlayableEntryAndUnsupportedRowsRemainVisible() {
        val parts = listOf(VideoPlaylistItem("BV2", 20, "一"), VideoPlaylistItem("BV2", 21, "二"))
        val queue = initial.merge(page, false)
        assertEquals(3, queue.entries.size)
        assertNull(queue.entries[1].video)
        assertEquals(listOf(20L, 21L, 40L), queuePlayback(queue, "BV2", parts).map { it.cid })
        assertEquals(parts, queuePlayback(null, "BV2", parts))
    }

    @Test fun watchLaterStartsAtBeginningAndBadIdsAreIgnored() {
        val later = requireNotNull(MediaQueue.from(args + mapOf("sourceType" to "watchLater", "isContinuePlaying" to "false")))
        assertEquals(2, later.query()["type"])
        assertFalse("oid" in later.query())
        assertTrue(later.start)
        assertNull(MediaQueue.from(args + ("mediaId" to "-1")))
        assertNull(MediaQueue.from(emptyMap()))
    }
}
