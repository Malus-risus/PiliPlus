package com.example.piliplus.feature.player

import com.example.piliplus.core.data.grpcProto as listenerProto
import com.example.piliplus.core.data.grpcFrame as listenerFrame
import com.example.piliplus.core.data.grpcPayload

import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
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
    private fun song(id: Long) = listenerProto(
        1 to auPlayItem(id), 2 to listenerProto(2 to "song$id", 3 to "//cover.invalid/$id", 5 to 60, 9 to "au$id"),
        4 to listenerProto(1 to 999, 2 to "artist"), 5 to listenerProto(7 to 1),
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
                model.loadAu(id)
                val state = withTimeout(10000) { model.state.first { !it.loading } }
                assertNull(state.error)
                assertEquals(id, state.au?.oid)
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
