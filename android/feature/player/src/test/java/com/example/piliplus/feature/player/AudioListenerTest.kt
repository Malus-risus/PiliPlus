package com.example.piliplus.feature.player

import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioListenerTest {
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
