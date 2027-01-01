package com.example.piliplus.feature.player

import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackParityTest {
    private lateinit var server: MockWebServer
    private lateinit var model: VideoPlaybackViewModel
    private val requests = CopyOnWriteArrayList<String>()

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val target = request.requestLine.substringAfter(' ').substringBefore(' ')
                requests += target
                val data = when (server.url(target).encodedPath) {
                    "/x/web-interface/nav" -> """{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
                    BiliEndpoints.pgcInfo -> """{"title":"PGC","season_id":9,"episodes":[{"id":123,"ep_id":123,"cid":42,"bvid":"BV1episode","title":"1"}]}"""
                    BiliEndpoints.pugvInfo -> """{"title":"课程","season_id":88,"cover":"season","user_status":{"favored":1},"episodes":[{"id":10,"cid":101,"aid":170001,"cover":"c10"}]}"""
                    BiliEndpoints.ogvUrl -> """{"video_info":{"timelength":40000,"durl":[{"length":40000,"url":"https://media.invalid/episode.mp4"}]},"watch_progress":{"current_watch_progress":12500}}"""
                    BiliEndpoints.playInfo -> "{}"
                    "/x/web-interface/archive/related" -> """{"items":[]}"""
                    else -> return MockResponse.Builder().code(404).body("Unexpected request").build()
                }
                return MockResponse.Builder().addHeader("Content-Type", "application/json")
                    .body("""{"code":0,"data":$data}""").build()
            }
        }
        server.start()
        model = VideoPlaybackViewModel(BiliRepository(BiliApiClient(baseUrl = server.url("/").toString())))
    }

    @After fun tearDown() {
        try {
            runBlocking { withTimeout(5_000) { model.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        } finally {
            try { server.close() } finally { Dispatchers.resetMain() }
        }
    }

    @Test fun pgcEpisodePassesBvidSeasonAndVoiceBalanceAndKeepsServerResume() = runBlocking {
        model.load("BV1fallback", 123, 42, 80, seasonId = 9, voiceBalance = true)

        val state = withTimeout(10_000) { model.state.first { !it.loading } }
        assertNull(state.error)
        val source = requireNotNull(state.source)
        assertEquals("BV1episode", source.bvid)
        assertEquals(9L, source.seasonId)
        assertEquals(12_500L, model.resolveStartPosition(null, source))
        val stream = requests.map(server::url).first { it.encodedPath == BiliEndpoints.ogvUrl }
        assertEquals("BV1episode", stream.queryParameter("bvid"))
        assertEquals("9", stream.queryParameter("season_id"))
        assertEquals("123", stream.queryParameter("ep_id"))
        assertEquals("1", stream.queryParameter("voice_balance"))
        assertEquals("ogv", stream.queryParameter("biz_type"))
    }

    @Test fun pgcSeasonOnlyLinkLoadsFirstEpisodeAndPgcStream() = runBlocking {
        model.load("", null, 0, 80, seasonId = 9)

        val state = withTimeout(10_000) { model.state.first { !it.loading } }
        assertNull(state.error)
        assertEquals("BV1episode", requireNotNull(state.source).bvid)
        val urls = requests.map(server::url)
        assertTrue(urls.any { it.encodedPath == BiliEndpoints.pgcInfo && it.queryParameter("season_id") == "9" })
        assertTrue(urls.any { it.encodedPath == BiliEndpoints.ogvUrl && it.queryParameter("ep_id") == "123" })
        assertTrue(urls.none { it.encodedPath == BiliEndpoints.ugcUrl })
    }

    @Test fun pugvCoursePassesPugvAidAndUsesPugvBizTypeAndMetadataEndpoint() = runBlocking {
        model.load("", 10, 101, 80, seasonId = 88, pugvAid = 170001, pugv = true, voiceBalance = true)

        val state = withTimeout(10_000) { model.state.first { !it.loading } }
        assertNull(state.error)
        val source = requireNotNull(state.source)
        assertEquals(170001L, source.pugvAid)
        assertEquals(88L, state.pugvSeasonId)
        assertEquals("season", state.detail?.text("cover"))
        assertEquals("c10", source.cover)
        assertEquals(88L, source.seasonId)
        assertEquals("BV17x411w7KC", source.bvid)
        val urls = requests.map(server::url)
        val season = urls.first { it.encodedPath == BiliEndpoints.pugvInfo }
        assertEquals("88", season.queryParameter("season_id"))
        assertEquals("10", season.queryParameter("ep_id"))
        val stream = urls.first { it.encodedPath == BiliEndpoints.ogvUrl }
        assertEquals("pugv", stream.queryParameter("biz_type"))
        assertEquals("88", stream.queryParameter("season_id"))
        assertEquals("10", stream.queryParameter("ep_id"))
        assertEquals("BV17x411w7KC", stream.queryParameter("bvid"))
        assertEquals("1", stream.queryParameter("voice_balance"))
        assertTrue(urls.none { it.encodedPath == BiliEndpoints.pgcInfo })
    }

    @Test fun courseMetadataCacheFollowsMainWatchAndVideoAssignments() = runBlocking {
        suspend fun load(accounts: SeasonAccounts) {
            model.load("", 10, 101, 80, seasonId = 88, pugv = true, seasonAccounts = accounts)
            val state = withTimeout(10_000) { model.state.first { !it.loading && it.seasonAccounts == accounts } }
            assertNull(state.error)
            assertEquals(88L, state.pugvSeasonId)
        }
        load(SeasonAccounts("a", "watch"))
        load(SeasonAccounts("a", "watch"))
        load(SeasonAccounts("b", "watch"))
        load(SeasonAccounts("b", null))
        load(SeasonAccounts("b", null, "video"))
        load(SeasonAccounts("b", null, "renewed-video"))
        assertEquals(5, requests.count { server.url(it).encodedPath == BiliEndpoints.pugvInfo })
    }
}
