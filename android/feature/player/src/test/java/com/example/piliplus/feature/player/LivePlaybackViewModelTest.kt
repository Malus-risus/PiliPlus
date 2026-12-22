package com.example.piliplus.feature.player

import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliRepository
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mockwebserver3.*
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LivePlaybackViewModelTest {
    private lateinit var server: MockWebServer
    private lateinit var model: LivePlaybackViewModel
    private val requests = CopyOnWriteArrayList<String>()
    private var metadataFailure = false
    private var stopped = false

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val target = request.requestLine.substringAfter(' ').substringBefore(' ')
                requests += target
                val data = when (server.url(target).encodedPath) {
                    "/x/web-interface/nav" -> """{"mid":0,"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
                    "/xlive/web-room/v1/index/getH5InfoByRoom" -> {
                        if (metadataFailure) return MockResponse.Builder().body("""{"code":-404,"message":"Metadata unavailable"}""").build()
                        """{"room_info":{"room_id":99,"title":"Live"}}"""
                    }
                    "/xlive/web-room/v2/index/getRoomPlayInfo" -> """{"room_id":99,"live_status":${if (stopped) 0 else 1},"playurl_info":{"playurl":{"g_qn_desc":[{"qn":400,"desc":"服务器蓝光"}],"stream":[{"protocol_name":"http_hls","format":[{"format_name":"ts","codec":[{"codec_name":"avc","current_qn":400,"accept_qn":[10000,400],"base_url":"/live.m3u8","url_info":[{"host":"https://media.invalid","extra":""}]}]}]}]}}}"""
                    "/xlive/web-room/v1/index/getDanmuInfo" -> """{"token":"","host_list":[]}"""
                    "/xlive/web-room/v1/dM/gethistory" -> """{"room":[]}"""
                    else -> return MockResponse.Builder().code(404).body("Unexpected request").build()
                }
                return MockResponse.Builder().addHeader("Content-Type", "application/json").body("""{"code":0,"data":$data}""").build()
            }
        }
        server.start()
        val transport = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val local = server.url("/")
            val url = request.url.newBuilder().scheme(local.scheme).host(local.host).port(local.port).build()
            chain.proceed(request.newBuilder().url(url).build())
        }.build()
        model = LivePlaybackViewModel(BiliRepository(BiliApiClient(client = transport, baseUrl = server.url("/").toString())))
    }

    @After fun tearDown() { model.viewModelScope.cancel(); server.close(); Dispatchers.resetMain() }
    private suspend fun loaded(): LivePlaybackState = withTimeout(10_000) { model.state.first { !it.loading } }

    @Test fun unavailableMetadataDoesNotBlockAPlayableRoom() = runBlocking {
        metadataFailure = true
        model.load(1, 10000)
        val state = loaded()
        assertNull(state.error)
        assertNull(state.info)
        assertEquals(99L, state.roomId)
        assertEquals(400, state.streams.single().quality)
        assertEquals("服务器蓝光", state.qualityNames[400])
    }

    @Test fun aShortRoomIdIsResolvedBeforeRequestingAudioOnlyPlayback() = runBlocking {
        model.load(1, 10000, onlyAudio = true)
        assertNull(loaded().error)
        val request = requests.map(server::url).first { it.encodedPath.endsWith("getRoomPlayInfo") }
        assertEquals("99", request.queryParameter("room_id"))
        assertEquals("1", request.queryParameter("only_audio"))
    }

    @Test fun unopenedRoomsUseTheOriginalDialogMessage() = runBlocking {
        stopped = true
        model.load(1, 10000)
        val state = loaded()
        assertEquals("当前直播间未开播", state.error)
        assertTrue(state.streams.isEmpty())
    }

    @Test fun invalidRoomIdsFailBeforeAnyNetworkRequest() = runBlocking {
        model.load(0, 10000)
        assertEquals("直播链接缺少有效的直播间编号", loaded().error)
        assertTrue(requests.isEmpty())
    }
}
