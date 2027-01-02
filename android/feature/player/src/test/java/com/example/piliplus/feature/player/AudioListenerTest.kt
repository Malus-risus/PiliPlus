package com.example.piliplus.feature.player

import com.example.piliplus.core.data.grpcProto as listenerProto
import com.example.piliplus.core.data.grpcFrame as listenerFrame
import com.example.piliplus.core.data.grpcPayload

import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okio.Buffer
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioListenerTest {
    private fun listenerReply(frame: ByteArray) = ListenerMessage(grpcPayload(frame))
    private fun song(id: Long, stat: ByteArray? = listenerProto(7 to 1)) = listenerProto(
        1 to auPlayItem(id), 2 to listenerProto(2 to "song$id", 3 to "//cover.invalid/$id", 5 to 60, 9 to "au$id"),
        4 to listenerProto(1 to 999, 2 to "artist"), 5 to stat,
        11 to listenerProto(3 to 42, 4 to 83),
    )
    private val playlist = listenerProto(4 to song(300), 4 to song(301), 7 to listenerProto(1 to "next", 2 to "prev"))
    private fun stream(info: ByteArray) = listenerProto(4 to listenerProto(1 to 300, 2 to info))

    @Test fun packedIdsGzipAndPaginationMatchListener() {
        assertArrayEquals(byteArrayOf(8, 3, 24, -84, 2, 34, 2, -84, 2), auPlayItem(300))
        assertThrows(IllegalArgumentException::class.java) { auPlayItem(0) }
        val frame = listenerFrame(playlist)
        assertEquals(1, frame.first().toInt())
        val page = auPage(listenerReply(frame))
        assertEquals("prev", page.prev)
        assertEquals("next", page.next)
        assertEquals(listOf(300L, 301L), page.items.map(AuItem::subId))
        val first = page.items.first()
        assertTrue(first.detail.obj("stat").flag("hasLike"))
        assertEquals(83L, first.detail.number("mvCid"))
        assertEquals("https://www.bilibili.com/audio/au300", first.url)
        assertThrows(IllegalArgumentException::class.java) { listenerReply(frame.copyOf(frame.size - 1)) }
        assertThrows(IllegalArgumentException::class.java) { ListenerMessage(byteArrayOf(10, 4, 1)) }
    }

    @Test fun dashAndDurlKeepQualityBackupsAndRejectNonNetworkMedia() {
        val item = auPage(ListenerMessage(playlist)).items.first()
        val track = listenerProto(1 to 30280, 2 to "//music.invalid/1", 3 to "https://music.invalid/2", 5 to "audio/mp4")
        val media = auSource(item, ListenerMessage(stream(listenerProto(5 to listenerProto(3 to track), 10 to 50123))))
        assertTrue(media.bvid.isEmpty())
        assertEquals(50123L, media.durationMs)
        assertEquals(30280, media.audio.single().id)
        assertEquals(listOf("https://music.invalid/1", "https://music.invalid/2"), media.audio.single().urls)
        fun durl(url: String) = auSource(item, ListenerMessage(stream(listenerProto(4 to listenerProto(1 to listenerProto(2 to 20000, 6 to url))))))
        assertEquals(20000L, durl("https://music.invalid/1.mp3").durationMs)
        assertThrows(IllegalArgumentException::class.java) { durl("file:///private") }
    }

    @Test fun requestsMatchListenerProtoBytesAndHeaders() = runBlocking {
        val captured = CopyOnWriteArrayList<Pair<String, ByteArray>>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val method = request.url.pathSegments.last()
            assertEquals("gzip", request.header("grpc-encoding"))
            assertEquals("gzip,identity", request.header("gzip-accept-encoding"))
            assertEquals(BiliApiClient.APP_USER_AGENT, request.header("User-Agent"))
            assertEquals("CAE=", request.header("x-bili-network-bin"))
            assertEquals("11111111111111111111111111111111:1111111111111111:0:0", request.header("x-bili-trace-id"))
            captured += method to Buffer().also { request.body!!.writeTo(it) }.readByteArray()
            val data = when (method) {
                "Playlist" -> listenerProto(2 to 1, 3 to 1, 4 to song(300), 4 to song(301))
                "PlayURL" -> stream(listenerProto(4 to listenerProto(1 to listenerProto(6 to "https://music.invalid/audio.mp3"))))
                "ThumbUp", "CoinAdd" -> listenerProto(1 to "ok")
                "TripleLike" -> listenerProto(3 to 1)
                else -> error(method)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
                .header("grpc-status", "0").body(listenerFrame(data).toResponseBody()).build()
        }.build()
        val api = BiliApiClient(client = client)
        val repository = AudioListenerRepository(api) { "test-device" }
        val item = repository.playlist(300, null, 1).items.first()
        repository.play(300, 300)
        repository.like(item, true)
        repository.like(item, false)
        repository.coin(item, 2, true)
        repository.coin(item, 2, false)
        assertTrue(repository.triple(item))

        val expectedItem = byteArrayOf(10, 9, 8, 3, 24, -84, 2, 34, 2, -84, 2)
        val expectedPlaylist = byteArrayOf(
            8, 3, 16, -84, 2, 26, 9, 8, 3, 24, -84, 2, 34, 2, -84, 2,
            42, 9, 8, 80, 24, -48, 31, 32, 2, 40, 1, 58, 2, 8, 1, 66, 2, 8, 20,
        )
        val expectedPlay = byteArrayOf(
            10, 9, 8, 3, 24, -84, 2, 34, 2, -84, 2,
            18, 9, 8, 80, 24, -48, 31, 32, 2, 40, 1,
        )
        assertArrayEquals(listenerFrame(expectedPlaylist), captured.single { it.first == "Playlist" }.second)
        assertArrayEquals(listenerFrame(expectedPlay), captured.single { it.first == "PlayURL" }.second)
        val likes = captured.filter { it.first == "ThumbUp" }.map { it.second }
        assertEquals(2, likes.size)
        assertArrayEquals(listenerFrame(expectedItem + byteArrayOf(16, 0)), likes[0])
        assertArrayEquals(listenerFrame(expectedItem + byteArrayOf(16, 1)), likes[1])
        val coins = captured.filter { it.first == "CoinAdd" }.map { it.second }
        assertEquals(2, coins.size)
        assertArrayEquals(listenerFrame(expectedItem + byteArrayOf(16, 2, 24, 1)), coins[0])
        assertArrayEquals(listenerFrame(expectedItem + byteArrayOf(16, 2, 24, 0)), coins[1])
        assertArrayEquals(listenerFrame(expectedItem), captured.single { it.first == "TripleLike" }.second)
    }

    @Test fun repeatedPartsAndFirstPlayerInfoArePreserved() {
        val item = listenerProto(
            1 to listenerProto(1 to 3, 3 to 300),
            2 to listenerProto(2 to "song", 3 to "//cover.invalid/300"),
            3 to listenerProto(1 to 300, 2 to 301, 3 to "part one"),
            3 to listenerProto(1 to 300, 2 to 302, 3 to "part two"),
        )
        val page = auPage(ListenerMessage(listenerProto(4 to item)))
        val au = page.items.single()
        assertEquals(301L, au.subId)
        assertEquals(listOf("part one", "part two"), au.detail.objects("parts").map { it.text("title") })
        val info = listenerProto(4 to listenerProto(1 to listenerProto(2 to 20000, 6 to "https://first.invalid/a"), 1 to listenerProto(2 to 30000, 6 to "https://second.invalid/b")))
        val media = auSource(au, ListenerMessage(listenerProto(4 to listenerProto(1 to 300, 2 to info))))
        assertEquals(20000L, media.durationMs)
        assertEquals("https://first.invalid/a", media.audio.single().url)
    }

    private fun flags(selected: Boolean): ByteArray {
        val value = if (selected) 1 else 0
        return listenerProto(7 to value, 8 to value, 9 to value)
    }

    private fun withAuActions(
        page: (AtomicBoolean) -> ByteArray,
        beforeLikeReply: () -> Unit = {},
        active: AtomicBoolean = AtomicBoolean(true),
        failFirstFolderLookup: Boolean = false,
        failFirstNav: Boolean = false,
        test: suspend (VideoActionsViewModel, AudioListenerRepository, List<Pair<String, Long>>) -> Unit,
    ) = runBlocking {
        val failLookup = AtomicBoolean(failFirstFolderLookup)
        val failNav = AtomicBoolean(failFirstNav)
        val calls = CopyOnWriteArrayList<Pair<String, Long>>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
            val method = request.url.pathSegments.last()
            if (request.url.encodedPath == BiliEndpoints.userInfo) {
                if (failFirstNav) calls += method to 0L
                val data = if (failNav.getAndSet(false)) """{"code":-500,"message":"账号查询失败"}"""
                    else """{"code":0,"data":{"mid":42,"money":5}}"""
                return@addInterceptor response.body(data.toResponseBody()).build()
            }
            if (request.url.encodedPath == BiliEndpoints.favFolder) {
                check(request.url.queryParameter("up_mid") == "42" && request.url.queryParameter("type") == "12")
                calls += method to checkNotNull(request.url.queryParameter("rid")).toLong()
                val data = if (failLookup.getAndSet(false)) {
                    """{"code":-500,"message":"查夹失败"}"""
                } else {
                    """{"code":0,"data":{"list":[{"id":7,"fav_state":1},{"id":8,"fav_state":0}]}}"""
                }
                return@addInterceptor response.body(data.toResponseBody()).build()
            }
            if (request.url.encodedPath == BiliEndpoints.favVideo || request.url.encodedPath == BiliEndpoints.unfavAll) {
                val form = request.body as FormBody
                fun field(name: String) = form.value((0 until form.size).single { form.name(it) == name })
                check(request.method == "POST")
                if (request.url.encodedPath == BiliEndpoints.unfavAll) {
                    calls += method to field("rid").toLong()
                    check(field("type") == "12")
                } else {
                    val resource = field("resources")
                    calls += method to resource.substringBefore(':').toLong()
                    check(resource == "300:12" && field("add_media_ids") == "9,8" && field("del_media_ids") == "7")
                }
                return@addInterceptor response.body("""{"code":0}""".toResponseBody()).build()
            }
            val body = listenerReply(Buffer().also { request.body!!.writeTo(it) }.readByteArray())
            // Field 2 is the playlist oid or the ThumbUp action (0 like, 1 cancel).
            calls += method to body.number(2)
            val data = when (method) {
                "Playlist" -> page(active)
                "CoinAdd" -> {
                    check(body.child(1)?.number(3) == 300L)
                    listenerProto()
                }
                "ThumbUp" -> {
                    check(body.child(1)?.number(3) == 300L)
                    beforeLikeReply()
                    listenerProto(1 to "ok")
                }
                else -> error(method)
            }
            response.header("grpc-status", "0").body(listenerFrame(data).toResponseBody()).build()
        }.build()
        val api = BiliApiClient(client = client)
        val listener = AudioListenerRepository(api) { "test-device" }
        Dispatchers.setMain(Dispatchers.Unconfined)
        val model = VideoActionsViewModel(BiliRepository(api), "b", active::get)
        try {
            withTimeout(5_000) { test(model, listener, calls) }
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun newMainUsesMatchingPlaylistFlagsForAuActions() {
        for (selected in listOf(false, true)) {
            val item = auPage(ListenerMessage(listenerProto(4 to song(300, flags(!selected))))).items.single()
            val page = listenerProto(4 to song(301, flags(!selected)), 4 to song(300, flags(selected)))
            withAuActions({ page }) { model, listener, calls ->
                model.bind("", item.oid, 1, item, listener)
                val state = model.state.first { !it.loading }
                assertEquals(selected, state.liked)
                assertEquals(if (selected) 2 else 0, state.paidCoins)
                assertEquals(selected, state.favorited)
                assertEquals(selected, state.hasTriple)
                model.like()
                assertEquals(!selected, model.state.first { !it.busy }.liked)
                assertEquals(listOf("Playlist" to 300L, "ThumbUp" to if (selected) 1L else 0L), calls)
            }
        }
    }

    @Test fun dismissedOrAlreadyConfirmedCoinDialogCannotSpendAgain() {
        val item = auPage(ListenerMessage(listenerProto(4 to song(300, flags(false))))).items.single()
        withAuActions({ error("Unexpected lookup") }) { model, listener, calls ->
            model.bind("", item.oid, 1, item, listener, auOwned = true)
            model.state.first { !it.loading }
            model.showCoins()
            val first = model.state.value
            assertNotNull(first.coinDialog)
            model.dismissCoins()
            model.payCoin(1, false)
            assertEquals(0, model.state.first { !it.busy }.paidCoins)
            model.showCoins()
            assertNull(model.forMedia(first))
            checkNotNull(model.forMedia(model.state.value)).payCoin(1, false)
            assertEquals(1, model.state.first { !it.busy }.paidCoins)
            model.payCoin(1, false)
            assertEquals(4.0, checkNotNull(model.state.first { !it.busy }.balance), 0.0)
            assertEquals(listOf("CoinAdd" to 1L), calls)
        }
    }

    @Test fun returningToOwnedAuKeepsSuccessfulLikeOverStalePlaylist() {
        val page = listenerProto(4 to song(300, flags(false)), 4 to song(301, flags(false)))
        val (first, next) = auPage(ListenerMessage(page)).items
        withAuActions({ page }) { model, listener, calls ->
            suspend fun select(item: AuItem): VideoActionsState {
                model.bind("", item.oid, 1, item, listener, auOwned = true)
                return model.state.first { !it.loading }
            }
            val original = select(first)
            assertFalse(original.liked)
            checkNotNull(model.forMedia(original)).like()
            assertTrue(model.state.first { !it.busy }.liked)
            assertEquals(model, model.forMedia(original))
            assertFalse(select(next).liked)
            assertNull(model.forMedia(original))
            val returned = select(first)
            assertTrue(returned.liked)
            assertNull(model.forMedia(original))
            checkNotNull(model.forMedia(returned)).like()
            assertFalse(model.state.first { !it.busy }.liked)
            assertEquals(listOf("ThumbUp" to 0L, "ThumbUp" to 1L), calls)
        }
    }

    @Test fun returningAfterAnUnconfirmedLikeRechecksTheSongWithoutChangingItsNeighbor() {
        val page = listenerProto(4 to song(300, flags(false)), 4 to song(301, flags(false)))
        val (first, next) = auPage(ListenerMessage(page)).items
        val accepted = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        withAuActions({ listenerProto(4 to song(300)) }, beforeLikeReply = {
            accepted.complete(Unit)
            check(release.await(5, TimeUnit.SECONDS))
        }) { model, listener, calls ->
            suspend fun select(item: AuItem): VideoActionsState {
                model.bind("", item.oid, 1, item, listener, auOwned = true)
                return model.state.first { !it.loading }
            }
            assertFalse(select(first).liked)
            model.like()
            val pending = model.viewModelScope.coroutineContext.job.children.toList()
            try {
                accepted.await()
                assertTrue(model.state.value.busy)
                assertFalse(select(next).liked)
            } finally {
                release.countDown()
            }
            pending.joinAll()
            assertEquals(next, model.state.value.au)
            assertFalse(model.state.value.liked)
            assertNull(model.state.value.notice)
            assertTrue(select(first).liked)
            model.like()
            assertFalse(model.state.first { !it.busy }.liked)
            assertEquals(listOf("ThumbUp" to 0L, "Playlist" to 300L, "ThumbUp" to 1L), calls)
        }
    }

    @Test fun quickFavoriteUsesLiveMembershipOnTheFirstTapWithoutAuStats() {
        val page = listenerProto(4 to song(300, stat = null))
        val item = auPage(ListenerMessage(page)).items.single()
        withAuActions({ page }) { model, listener, calls ->
            model.bind("", item.oid, 1, item, listener)
            assertNull(model.state.first { !it.loading }.auStat)
            model.showFavorites(quick = true)
            val result = model.state.first { !it.busy && !it.loading }
            assertFalse(result.favorited)
            assertEquals("取消收藏成功", result.notice)
            assertEquals(listOf("Playlist" to 300L, BiliEndpoints.favFolder.substringAfterLast('/') to 300L,
                BiliEndpoints.unfavAll.substringAfterLast('/') to 300L), calls)
        }
    }

    @Test fun restoredPickerUsesLiveFoldersEvenWhenAuStatsAreMissing() {
        val page = listenerProto(4 to song(300, stat = null))
        val item = auPage(ListenerMessage(page)).items.single()
        val active = AtomicBoolean(true)
        withAuActions({ page }, active = active) { model, listener, calls ->
            model.bind("", item.oid, 1, item, listener)
            val ready = model.state.first { !it.loading }
            assertNull(ready.auStat)
            val draft = FavoriteDraft(42, 300, 12, setOf(8L), setOf(7L), "b")
            val result = """{"id":9,"title":"新夹"}"""
            model.showFavorites()
            val reopened = model.state.first { !it.busy }
            assertEquals(setOf(7L), reopened.selectedFolderIds)
            model.applyCreatedFolder(result, draft.copy(owner = "old"))
            assertEquals(reopened, model.state.value)
            repeat(2) { model.applyCreatedFolder(result, draft) }
            assertEquals(setOf(8L, 9L), model.state.value.selectedFolderIds)
            assertEquals(1, model.state.value.folders.orEmpty().count { it.id == 9L })
            val restored = model.state.value
            active.set(false)
            model.confirmFavorites()
            assertEquals(restored, model.state.first { !it.busy })
            assertEquals(listOf("Playlist" to 300L, BiliEndpoints.favFolder.substringAfterLast('/') to 300L), calls)
        }
    }

    @Test fun unsavedFolderReturnReopensAuPickerWithOnlyDraftChanges() {
        val page = listenerProto(4 to song(300, stat = null))
        val item = auPage(ListenerMessage(page)).items.single()
        withAuActions({ page }) { model, listener, calls ->
            val draft = FavoriteDraft(42, 300, 12, setOf(8L), setOf(7L), "b")
            model.bind("", item.oid, 1, item, listener)
            val ready = model.state.first { !it.loading }
            assertNull(ready.folders)
            assertTrue(model.applyCreatedFolder(null, draft.copy(mid = 43)))
            assertTrue(model.applyCreatedFolder(null, draft.copy(owner = "previous")))
            assertEquals(ready, model.state.value)

            assertFalse(model.applyCreatedFolder(null, draft))
            assertEquals(setOf(7L), model.state.first { !it.busy }.selectedFolderIds)
            assertTrue(model.applyCreatedFolder(null, draft))
            val restored = model.state.value
            assertEquals(listOf(7L, 8L), restored.folders.orEmpty().map { it.id })
            assertEquals(setOf(8L), restored.selectedFolderIds)
            assertTrue(model.applyCreatedFolder(null, draft))
            assertEquals(restored, model.state.value)

            model.dismissFavorites()
            assertNull(model.state.first { !it.busy }.folders)
            assertEquals(listOf("Playlist" to 300L, BiliEndpoints.favFolder.substringAfterLast('/') to 300L), calls)
        }
    }

    @Test fun restoredPickerRetriesFolderLookupAndConfirmsOnceWithoutAuStats() {
        val page = listenerProto(4 to song(300, stat = null))
        val item = auPage(ListenerMessage(page)).items.single()
        withAuActions({ page }, failFirstFolderLookup = true) { model, listener, calls ->
            model.bind("", item.oid, 1, item, listener)
            assertNull(model.state.first { !it.loading }.auStat)
            val draft = FavoriteDraft(42, 300, 12, setOf(8L), setOf(7L), "b")
            val result = """{"id":9,"title":"新夹"}"""
            model.showFavorites()
            val failed = model.state.first { !it.busy }
            assertFalse(failed.loadingFolders)
            assertEquals("查夹失败", failed.folderError)
            assertEquals(emptyList<FavoriteChoice>(), failed.folders)

            model.showFavorites()
            val reopened = model.state.first { !it.busy }
            assertNull(reopened.folderError)
            assertEquals(listOf(7L), reopened.folders.orEmpty().filter { it.selected }.map { it.id })
            model.applyCreatedFolder(result, draft)
            val restored = model.state.value
            assertEquals(setOf(8L, 9L), restored.selectedFolderIds)
            assertEquals(listOf(7L, 9L, 8L), restored.folders.orEmpty().map { it.id })
            model.bind("", item.oid, 1, item, listener)
            assertEquals(restored, model.state.value)
            model.applyCreatedFolder(result, draft)
            assertEquals(restored, model.state.value)
            val lookup = BiliEndpoints.favFolder.substringAfterLast('/') to 300L
            val reads = listOf("Playlist" to 300L, lookup, lookup)
            assertEquals(reads, calls)

            model.confirmFavorites()
            val confirmed = model.state.first { !it.busy }
            assertNull(confirmed.folders)
            assertTrue(confirmed.favorited)
            assertEquals(reads + (BiliEndpoints.favVideo.substringAfterLast('/') to 300L), calls)
        }
    }

    @Test fun restoredPickerRetriesNavAndConfirmsOnceWithoutAuStats() {
        val page = listenerProto(4 to song(300, stat = null))
        val item = auPage(ListenerMessage(page)).items.single()
        withAuActions({ page }, failFirstNav = true) { model, listener, calls ->
            val draft = FavoriteDraft(42, 300, 12, setOf(8L), setOf(7L), "b")
            val result = """{"id":9,"title":"新夹"}"""
            val nav = BiliEndpoints.userInfo.substringAfterLast('/') to 0L
            model.bind("", item.oid, 1, item, listener)
            assertEquals("账号查询失败", model.state.first { !it.loading }.navError)
            assertFalse(model.applyCreatedFolder(result, draft))
            assertEquals(listOf(nav), calls)

            model.retryFavorites()
            val ready = model.state.first { !it.loading }
            assertNull(ready.navError)
            assertNull(ready.auStat)
            assertTrue(draft.matches(ready))
            assertNull(ready.folders)
            assertFalse(model.applyCreatedFolder(result, draft))
            assertEquals(listOf(7L), model.state.first { !it.busy }.folders.orEmpty().filter { it.selected }.map { it.id })
            assertTrue(model.applyCreatedFolder(result, draft))
            val restored = model.state.value
            assertEquals(setOf(8L, 9L), restored.selectedFolderIds)
            assertEquals(listOf(7L, 9L, 8L), restored.folders.orEmpty().map { it.id })
            assertEquals(1L, restored.folders!![1].mediaCount)
            val reads = listOf(nav, nav, "Playlist" to 300L, BiliEndpoints.favFolder.substringAfterLast('/') to 300L)
            assertEquals(reads, calls)

            model.confirmFavorites()
            val confirmed = model.state.first { !it.busy }
            assertNull(confirmed.folders)
            assertTrue(confirmed.favorited)
            assertEquals(reads + (BiliEndpoints.favVideo.substringAfterLast('/') to 300L), calls)
        }
    }

    @Test fun pendingMissingOrRetiredAuLookupCannotWrite() {
        val item = auPage(ListenerMessage(playlist)).items.first()
        fun verify(reply: ByteArray, retire: Boolean = false) {
            val started = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            withAuActions({ active ->
                started.complete(Unit)
                check(release.await(5, TimeUnit.SECONDS))
                if (retire) active.set(false)
                listenerProto(4 to reply)
            }) { model, listener, calls ->
                suspend fun idle() = model.state.first { !it.loading && !it.busy }
                model.bind("", item.oid, 1, item, listener)
                try {
                    started.await()
                    assertFalse(model.state.value.liked)
                    model.like()
                } finally {
                    release.countDown()
                }
                assertFalse(idle().liked)
                model.like()
                idle()
                model.payCoin(1, false)
                idle()
                model.triple()
                idle()
                assertEquals(setOf("Playlist" to 300L), calls.toSet())
            }
        }
        verify(song(301, flags(true)))
        verify(song(300, stat = null))
        verify(song(300, flags(true)), retire = true)
    }

    @Test fun switchingSongsReusesPlaylistAndNeverRequestsAVideo() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val methods = CopyOnWriteArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val method = request.url.pathSegments.last()
            methods += method
            val data = when (method) {
                "Playlist" -> listenerProto(2 to 1, 3 to 1, 4 to song(300), 4 to song(301))
                "PlayURL" -> stream(listenerProto(4 to listenerProto(1 to listenerProto(6 to "https://music.invalid/audio.mp3"))))
                else -> error(method)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
                .header("grpc-status", "0").body(listenerFrame(data).toResponseBody()).build()
        }.build()
        val api = BiliApiClient(client = client)
        val model = AudioPlaybackViewModel(BiliRepository(api), AudioListenerRepository(api) { "test-device" })
        try {
            for (id in 300L..301L) {
                model.loadAu(id, mainKey = if (id == 300L) "a" else "b")
                val state = withTimeout(10000) { model.state.first { !it.loading } }
                assertNull(state.error)
                assertEquals(id, state.au?.oid)
                assertEquals("a", state.au?.mainKey)
                assertEquals("song$id", state.source?.title)
            }
            model.removeSong(301)
            model.removeSong(300)
            assertEquals(301L, model.state.value.auPage?.items?.single()?.oid)
            assertEquals(listOf("PlayURL", "PlayURL", "Playlist"), methods.sorted())
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }
}
