package com.example.piliplus.feature.player

import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VideoPlaybackViewModelTest {
    private lateinit var server: MockWebServer
    private lateinit var model: VideoPlaybackViewModel
    private val requests = CopyOnWriteArrayList<String>()
    private var metadata = """{"aid":170001,"bvid":"BV17x411w7KC","cid":42,"title":"AV video","pages":[{"page":1,"cid":42},{"page":2,"cid":84}]}"""
    private var videoStream = """{"timelength":40000,"durl":[{"length":40000,"url":"https://media.invalid/video.mp4"}]}"""
    private var streamFailure = false

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val target = request.requestLine.substringAfter(' ').substringBefore(' ')
                requests += target
                if (streamFailure && server.url(target).encodedPath == BiliEndpoints.ugcUrl) return MockResponse.Builder()
                    .addHeader("Content-Type", "application/json").body("""{"code":-404,"message":"Unavailable"}""").build()
                val data = when (server.url(target).encodedPath) {
                    "/x/web-interface/nav" -> """{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
                    BiliEndpoints.videoIntro -> metadata
                    BiliEndpoints.pgcInfo -> """{"title":"PGC","season_id":9,"episodes":[{"id":123,"cid":42,"title":"1"}]}"""
                    BiliEndpoints.ugcUrl -> videoStream
                    BiliEndpoints.ogvUrl -> """{"video_info":{"timelength":40000,"durl":[{"length":40000,"url":"https://media.invalid/episode.mp4"}]}}"""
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
        model.viewModelScope.cancel()
        server.close()
        Dispatchers.resetMain()
    }

    @Test fun danmakuSegmentsStartAtEachSixMinuteBoundary() {
        assertEquals(1L, danmakuSegmentIndex(0))
        assertEquals(1L, danmakuSegmentIndex(359_999))
        assertEquals(2L, danmakuSegmentIndex(360_000))
        assertEquals(3L, danmakuSegmentIndex(720_000))
    }

    @Test fun pausedSamplesDoNotFetchButPlayingBackwardsAndChangingCidCanRequestSegmentOne() {
        val asked = mutableListOf<Pair<Long, Long>>()
        val fetch: suspend (BiliRepository, Long, Long) -> DanmakuSegment = { _, cid, segment ->
            asked += cid to segment
            DanmakuSegment(emptyList(), false)
        }
        model.bindDanmakuSource(42)
        model.requestDanmaku(42, danmakuSegmentIndex(360_000), fetch)
        model.onDanmakuPosition(42, 0, false, fetch)
        model.onDanmakuPosition(42, 359_999, false, fetch)
        model.onDanmakuPosition(42, 360_000, true, fetch)
        assertEquals(listOf(42L to 2L), asked)
        model.onDanmakuPosition(42, 0, true, fetch)
        model.bindDanmakuSource(84)
        model.onDanmakuPosition(42, 360_000, true, fetch)
        model.onDanmakuPosition(84, 0, true, fetch)
        assertEquals(listOf(42L to 2L, 42L to 1L, 84L to 1L), asked)
    }

    @Test fun danmakuRetriesFailedSegmentsAndDoesNotReloadEmptySuccesses() {
        val asked = mutableListOf<Long>()
        val fetch: suspend (BiliRepository, Long, Long) -> DanmakuSegment = { _, cid, segment ->
            assertEquals(42L, cid)
            asked += segment
            when (asked.size) {
                1 -> error("temporary failure")
                2 -> DanmakuSegment(emptyList(), true)
                else -> DanmakuSegment(listOf(Danmaku(1, 1, 1, 0, "existing", 25)), false)
            }
        }
        model.bindDanmakuSource(42)
        model.requestDanmaku(42, 1, fetch)
        assertFalse(model.state.value.danmakuSendingClosed)
        model.requestDanmaku(42, 1, fetch)
        assertTrue(model.state.value.danmakuSendingClosed)
        model.requestDanmaku(42, 1, fetch)
        model.requestDanmaku(42, 2, fetch)
        assertEquals(listOf(1L, 1L, 2L), asked)
        assertTrue(model.state.value.danmakuSendingClosed)
        assertEquals(listOf("existing"), model.state.value.danmaku.map { it.text })
        model.bindDanmakuSource(84)
        assertFalse(model.state.value.danmakuSendingClosed)
        assertTrue(model.state.value.danmaku.isEmpty())
        model.bindDanmakuSource(42)
        assertTrue(model.state.value.danmakuSendingClosed)
    }

    @Test fun danmakuResumeOfAnOldRequestCannotOverwriteTheSameCidAfterSwitchingAwayAndBack() {
        val oldReply = CompletableDeferred<DanmakuSegment>()
        val started = CompletableDeferred<Unit>()
        var duplicateRequests = 0
        model.bindDanmakuSource(42)
        model.requestDanmaku(42, 1) { _, _, _ ->
            withContext(NonCancellable) { started.complete(Unit); oldReply.await() }
        }
        assertTrue(started.isCompleted)
        model.requestDanmaku(42, 1) { _, _, _ ->
            duplicateRequests++
            DanmakuSegment(emptyList(), false)
        }
        model.bindDanmakuSource(84)
        model.bindDanmakuSource(42)
        val fresh = Danmaku(2, 1, 1, 0, "current", 25)
        model.requestDanmaku(42, 1) { _, _, _ -> DanmakuSegment(listOf(fresh), false) }
        oldReply.complete(DanmakuSegment(listOf(fresh.copy(id = 1, text = "old")), true))
        assertEquals(0, duplicateRequests)
        assertEquals(listOf(fresh), model.state.value.danmaku)
        assertFalse(model.state.value.danmakuSendingClosed)
    }

    @Test fun avReferenceResolvesPartAndStreamUsingTheReturnedBvId() = runBlocking {
        model.load("", null, 0, 80, page = 2, startMs = 12_500, aid = 170001)

        val state = withTimeout(10_000) { model.state.first { !it.loading } }
        assertNull(state.error)
        val source = requireNotNull(state.source)
        assertEquals("BV17x411w7KC", source.bvid)
        assertEquals(84L, source.cid)
        assertEquals(12_500L, model.resolveStartPosition(null, source))
        val urls = requests.map(server::url)
        val intro = urls.first { it.encodedPath == BiliEndpoints.videoIntro }
        assertEquals("170001", intro.queryParameter("aid"))
        assertNull(intro.queryParameter("bvid"))
        val stream = urls.first { it.encodedPath == BiliEndpoints.ugcUrl }
        assertEquals("BV17x411w7KC", stream.queryParameter("bvid"))
        assertEquals("84", stream.queryParameter("cid"))
    }

    @Test fun bvReferenceKeepsItsExistingQueryWhenAidIsAlsoPresent() = runBlocking {
        model.load("BV17x411w7KC", null, 0, 80, aid = 170001)

        val state = withTimeout(10_000) { model.state.first { !it.loading } }
        assertNull(state.error)
        assertEquals("BV17x411w7KC", requireNotNull(state.source).bvid)
        val intro = requests.map(server::url).first { it.encodedPath == BiliEndpoints.videoIntro }
        assertEquals("BV17x411w7KC", intro.queryParameter("bvid"))
        assertNull(intro.queryParameter("aid"))
    }

    @Test fun missingIdentifiersFailBeforeMakingNetworkRequests() = runBlocking {
        model = VideoPlaybackViewModel(BiliRepository(BiliApiClient(baseUrl = server.url("/").toString())), initialAutoPlay = true)
        model.load("", null, 0, 80)

        val state = withTimeout(10_000) { model.state.first { !it.loading } }
        assertNull(state.source)
        assertEquals("视频链接缺少有效编号", state.error)
        assertTrue(requests.isEmpty())
        assertTrue(model.playbackIntent.shouldPlay(VideoPlaybackConfiguration("BV17x411w7KC-42", 80, 30251, listOf("AVC")), null, false))
    }

    @Test fun failedPlayUrlRequestClearsEntryAutoplay() = runBlocking {
        streamFailure = true
        model = VideoPlaybackViewModel(BiliRepository(BiliApiClient(baseUrl = server.url("/").toString())), initialAutoPlay = true)
        model.load("BV17x411w7KC", null, 0, 80)

        withTimeout(10_000) { model.state.first { !it.loading } }
        assertFalse(model.playbackIntent.shouldPlay(VideoPlaybackConfiguration("BV17x411w7KC-42", 80, 30251, listOf("AVC")), null, false))
    }

    @Test fun missingDashAndDurlClearEntryAutoplay() = runBlocking {
        videoStream = "{}"
        model = VideoPlaybackViewModel(BiliRepository(BiliApiClient(baseUrl = server.url("/").toString())), initialAutoPlay = true)
        model.load("BV17x411w7KC", null, 0, 80)

        withTimeout(10_000) { model.state.first { !it.loading } }
        assertFalse(model.playbackIntent.shouldPlay(VideoPlaybackConfiguration("BV17x411w7KC-42", 80, 30251, listOf("AVC")), null, false))
    }

    @Test fun presentDashWithoutVideosDoesNotClearEntryAutoplay() = runBlocking {
        videoStream = """{"dash":{}}"""
        model = VideoPlaybackViewModel(BiliRepository(BiliApiClient(baseUrl = server.url("/").toString())), initialAutoPlay = true)
        model.load("BV17x411w7KC", null, 0, 80)

        withTimeout(10_000) { model.state.first { !it.loading } }
        assertTrue(model.playbackIntent.shouldPlay(VideoPlaybackConfiguration("BV17x411w7KC-42", 80, 30251, listOf("AVC")), null, false))
    }

    @Test fun unresolvedAvMetadataNeverRequestsAStreamWithAnEmptyBvId() = runBlocking {
        metadata = """{"aid":170001,"cid":42,"title":"Missing BV","pages":[{"page":1,"cid":42}]}"""
        model.load("", null, 0, 80, aid = 170001)

        val state = withTimeout(10_000) { model.state.first { !it.loading } }
        assertNull(state.source)
        assertEquals("视频信息缺少 BV 编号，无法请求播放流", state.error)
        assertTrue(requests.map(server::url).none { it.encodedPath == BiliEndpoints.ugcUrl })
    }

    @Test fun episodeReferenceCanLoadItsPgcStreamWithoutABvId() = runBlocking {
        model.load("", 123, 0, 80)

        val state = withTimeout(10_000) { model.state.first { !it.loading } }
        assertNull(state.error)
        val source = requireNotNull(state.source)
        assertEquals("", source.bvid)
        assertEquals(123L, source.episodeId)
        assertEquals(42L, source.cid)
        val urls = requests.map(server::url)
        val stream = urls.first { it.encodedPath == BiliEndpoints.ogvUrl }
        assertEquals("123", stream.queryParameter("ep_id"))
        assertEquals("42", stream.queryParameter("cid"))
        assertTrue(urls.none { it.encodedPath == BiliEndpoints.ugcUrl })
    }
    @Test fun failedStreamForAnotherVideoDoesNotCacheThePreviousVideosMetadata() = runBlocking {
        model.load("BV17x411w7KC", null, 0, 80)
        withTimeout(10_000) { model.state.first { !it.loading } }
        metadata = """{"bvid":"BV1nextVideo","cid":70,"title":"Next video","pages":[{"page":1,"cid":70}]}"""
        streamFailure = true
        model.load("BV1nextVideo", null, 0, 80)
        withTimeout(10_000) { model.state.first { !it.loading } }
        streamFailure = false
        model.load("BV1nextVideo", null, 0, 64)
        val state = withTimeout(10_000) { model.state.first { !it.loading } }
        assertNull(state.error)
        assertEquals("BV1nextVideo", state.source?.bvid)
        assertEquals(70L, state.source?.cid)
        assertEquals("Next video", state.source?.title)
    }
}

class VideoReplyTargetTest {
    @Test fun pugvUsesCurrentEpisodeAndRejectsStaleEpisode() {
        val source = PlaybackSource("", 42, episodeId = 10, title = "", durationMs = 0,
            video = emptyList(), audio = emptyList(), pugvAid = 170001)

        assertEquals(10L to 33, videoReplyTarget(source, 170001, 10, "", 42))
        assertNull(videoReplyTarget(source, 170001, 11, "", 42))
        assertNull(videoReplyTarget(source.copy(episodeId = null), 170001, null, "", 42))
    }

    @Test fun regularVideosAndSeasonsUseAidOnlyForMatchingMedia() {
        val source = PlaybackSource("BV1", 42, title = "", durationMs = 0, video = emptyList(), audio = emptyList())
        assertEquals(170001L to 1, videoReplyTarget(source, 170001, null, "BV1", 42))
        assertEquals(170002L to 1, videoReplyTarget(source.copy(episodeId = 10), 170002, 10, "", 42))
        assertNull(videoReplyTarget(source, 170001, null, "BV2", 42))
        assertNull(videoReplyTarget(source, 170001, null, "BV1", 43))
        assertNull(videoReplyTarget(source, 0, null, "BV1", 42))
    }
}

class VideoPlaybackIntentTest {
    private val first = VideoPlaybackConfiguration("BV17x411w7KC-42", 80, 30251, listOf("AVC"))
    private val next = first.copy(mediaId = "BV17x411w7KC-84")

    @Test fun firstEntryCapturesTheSettingInsteadOfInheritingAnotherSession() {
        assertFalse(VideoPlaybackIntent(false).shouldPlay(first, first.mediaId, true))
        assertTrue(VideoPlaybackIntent(true).shouldPlay(first, null, false))
    }

    @Test fun neverPlayedEntryDoesNotStartWhenChangingPart() {
        val intent = VideoPlaybackIntent(false)
        intent.onConfigured(first, false)
        assertFalse(intent.shouldPlay(next, first.mediaId, false))
    }

    @Test fun manualPlayRemainsLatchedAfterPauseAndPartChange() {
        val intent = VideoPlaybackIntent(false)
        intent.onConfigured(first, false)
        intent.onPlayWhenReadyChanged(true)
        intent.onPlayWhenReadyChanged(false)
        assertTrue(intent.shouldPlay(next, first.mediaId, false))
    }

    @Test fun initialAutoPlayRemainsLatchedAfterPauseAndPartChange() {
        val intent = VideoPlaybackIntent(true)
        intent.onConfigured(first, true)
        intent.onPlayWhenReadyChanged(false)
        assertTrue(intent.shouldPlay(next, first.mediaId, false))
    }

    @Test fun unchangedMediaKeepsItsCurrentPauseState() {
        val intent = VideoPlaybackIntent(true)
        intent.onConfigured(first, true)
        intent.onPlayWhenReadyChanged(false)
        assertFalse(intent.shouldPlay(first, "${first.mediaId}-2", false))
        assertTrue(intent.shouldPlay(first, first.mediaId, true))
    }

    @Test fun everyExplicitStreamOptionRestartsAndLatchesTheEntry() {
        listOf(first.copy(videoQuality = 64), first.copy(audioQuality = 30280), first.copy(preferredCodecs = listOf("AV1"))).forEach { selected ->
            val intent = VideoPlaybackIntent(false)
            intent.onConfigured(first, false)
            intent.onConfigurationRequested(selected)
            assertTrue(intent.shouldPlay(selected, first.mediaId, false))
            intent.onConfigured(selected, true)
            intent.onPlayWhenReadyChanged(false)
            assertTrue(intent.shouldPlay(next, selected.mediaId, false))
        }
    }

    @Test fun detachedPauseIsRestoredEvenIfTheSharedPlayerIsNowPlaying() {
        val intent = VideoPlaybackIntent(true)
        intent.onConfigured(first, true)
        intent.onPlayWhenReadyChanged(false)
        intent.onDetached(false)
        assertFalse(intent.shouldPlay(first, first.mediaId, true))
    }

    @Test fun detachedPlaybackIsRestoredAfterAnotherMediaReplacesTheSession() {
        val intent = VideoPlaybackIntent(true)
        intent.onConfigured(first, true)
        intent.onDetached(true)
        assertTrue(intent.shouldPlay(first, next.mediaId, false))
        intent.onConfigured(first, true)
        assertFalse(intent.shouldPlay(first, first.mediaId, false))
    }

    @Test fun unavailablePlayUrlClearsIntentUntilAnotherPlayRequest() {
        val intent = VideoPlaybackIntent(true)
        intent.onConfigured(first, true)
        intent.onPlayUrlUnavailable()
        assertFalse(intent.shouldPlay(first, first.mediaId, true))
        assertFalse(intent.shouldPlay(next, first.mediaId, true))
        intent.onPlayWhenReadyChanged(true)
        assertTrue(intent.shouldPlay(first, first.mediaId, true))
        assertTrue(intent.shouldPlay(next, first.mediaId, true))
    }

    @Test fun mediaIdentityRequiresTheWholeIdOrASegmentBoundary() {
        assertTrue(isPlaybackMedia(first.mediaId, first.mediaId))
        assertTrue(isPlaybackMedia("${first.mediaId}-0", first.mediaId))
        assertFalse(isPlaybackMedia("${first.mediaId}0", first.mediaId))
        assertFalse(isPlaybackMedia(next.mediaId, first.mediaId))
        assertFalse(isPlaybackMedia(null, first.mediaId))
    }
}
