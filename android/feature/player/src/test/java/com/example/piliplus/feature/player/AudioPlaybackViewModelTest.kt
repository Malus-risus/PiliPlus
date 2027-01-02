package com.example.piliplus.feature.player

import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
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
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioPlaybackViewModelTest {
    private lateinit var server: MockWebServer
    private lateinit var model: AudioPlaybackViewModel
    private val requests = CopyOnWriteArrayList<String>()
    private var streamFailure = false
    private var noAudio = false

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val target = request.requestLine.substringAfter(' ').substringBefore(' ')
                requests += target
                val data = when (server.url(target).encodedPath) {
                    "/x/web-interface/nav" -> """{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
                    BiliEndpoints.videoIntro -> """{"bvid":"BV1fixture","cid":42,"title":"Audio","pages":[{"page":1,"cid":42,"part":"first"},{"page":2,"cid":84,"part":"second"}]}"""
                    BiliEndpoints.ugcUrl -> {
                        if (streamFailure) return MockResponse.Builder().body("""{"code":-404,"message":"Unavailable"}""").build()
                        if (noAudio) """{"timelength":20000,"dash":{}}"""
                        else """{"timelength":20000,"dash":{"audio":[{"id":30280,"base_url":"https://media.invalid/audio.m4s","codecs":"mp4a.40.2","mime_type":"audio/mp4"}]}}"""
                    }
                    BiliEndpoints.playInfo -> """{"last_play_cid":42,"last_play_time":12500}"""
                    else -> return MockResponse.Builder().code(404).body("Unexpected request").build()
                }
                return MockResponse.Builder().addHeader("Content-Type", "application/json").body("""{"code":0,"data":$data}""").build()
            }
        }
        server.start()
        model = AudioPlaybackViewModel(BiliRepository(BiliApiClient(baseUrl = server.url("/").toString())))
    }

    @After fun tearDown() { model.viewModelScope.cancel(); server.close(); Dispatchers.resetMain() }
    private suspend fun loaded(): AudioPlaybackState = withTimeout(10_000) { model.state.first { !it.loading } }

    @Test fun explicitStartSurvivesFailureAndIsConsumedOnlyForItsOwnPage() = runBlocking {
        streamFailure = true
        model.load("BV1fixture", 42, 80, startMs = 19000, initialCid = 42)
        assertNotNull(loaded().error)
        streamFailure = false
        model.load("BV1fixture", 42, 80, startMs = 19000, initialCid = 42)
        val media = requireNotNull(loaded().source)
        assertEquals(19000L, model.resolveStartPosition(null, media))
        val configuration = VideoPlaybackConfiguration(media.downloadId, 0, 30280, emptyList())
        model.onMediaConfigured(media, configuration, true)
        assertEquals(7500L, model.resolveStartPosition(7500, media))
        assertEquals(0L, model.resolveStartPosition(null, media.copy(cid = 84)))
    }

    @Test fun explicitZeroAndOmittedStartDoNotUseVideoHistory() = runBlocking {
        model.load("BV1fixture", 42, 80, startMs = 0, initialCid = 42)
        val media = requireNotNull(loaded().source)
        assertEquals(0L, model.resolveStartPosition(8000, media))
        model.onMediaConfigured(media, VideoPlaybackConfiguration(media.downloadId, 0, 30280, emptyList()), true)
        assertEquals(0L, model.resolveStartPosition(null, media))
        assertEquals(12500L, media.serverPositionMs)
    }

    @Test fun pageChangesKeepThePlaylistAndUseTheSelectedPageTitle() = runBlocking {
        model.load("BV1fixture", 42, 80)
        assertEquals(2, loaded().playlist.size)
        model.load("BV1fixture", 84, 80)
        val state = loaded()
        assertNull(state.error)
        assertEquals(84L, requireNotNull(state.source).cid)
        assertEquals("second", state.source?.pageTitle)
        assertEquals(listOf(42L, 84L), state.playlist.map(VideoPlaylistItem::cid))
        assertEquals(1, requests.map(server::url).count { it.encodedPath == BiliEndpoints.videoIntro })
    }

    @Test fun missingAudioFailsWithoutConfiguringAnotherMedia() = runBlocking {
        noAudio = true
        model.load("BV1fixture", 42, 80)
        val state = loaded()
        assertEquals("该视频没有独立音频轨道", state.error)
        assertNull(state.source)
        assertNull(model.configuredSource)
    }

    @Test fun audioRepeatDefaultsToOrderAndExcludesRelatedVideoMode() {
        assertEquals(1, audioRepeatMode(-1))
        assertEquals(1, audioRepeatMode(4))
        (0..3).forEach { assertEquals(it, audioRepeatMode(it)) }
    }
}
