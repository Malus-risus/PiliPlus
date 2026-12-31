package com.example.piliplus

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.player.PiliPlaybackService
import com.example.piliplus.feature.player.PlayerPreferences
import com.example.piliplus.feature.player.VideoScreen
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class VideoHistoryReportingTest {
    @get:Rule val compose = createComposeRule()
    private val reports = CopyOnWriteArrayList<Request>()
    private var expireFirstReport: CountDownLatch? = null

    @Test fun delayedExpiryCannotMoveTheNextPartsReportsOrLocalSavesToTheOldWatchAccount() {
        val release = CountDownLatch(1)
        expireFirstReport = release
        withVideo { player, graph ->
            try {
                seekPaused(player, 42, 1_500)
                clickControl("下一集")
                awaitPaused(player, 84, 0)
                assertReports(42 to 1)
                assertEquals(1_500L, graph.progress.read(BVID, 42))
                graph.sessions.selectTemporarily("100", AccountRole.HEARTBEAT)
                assertNull(graph.progress.read(BVID, 42))
                clickControl("播放")
                awaitEnd(player, 84)
                assertReports(42 to 1, 84 to 5, 84 to -1, owners = listOf("200", "100", "100"))
                clickControl("返回")
                graph.awaitSaved(84, DURATION_MS, "100")
            } finally {
                release.countDown()
            }
            val accounts = withTimeout(10_000) {
                graph.sessions.accounts.first { rows -> rows.any { it.mid == 200L && it.needsLogin } }
            }
            assertEquals(false, accounts.single { it.mid == 100L }.needsLogin)
            assertEquals("100", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
            val dao = graph.database.historyDao()
            assertEquals(1_500L, dao.progress("200", BVID, 42)?.positionMs)
            assertNull(dao.progress("100", BVID, 42))
            assertEquals(3, reports.size)
        }
    }

    @Test fun pauseWhileTheVideoIsOpenSuppressesBothReportsButKeepsRoomUntilReplay() {
        val declared = DURATION_MS + 1_500
        withVideo(declaredDurationMs = declared) { player, graph ->
            assertEquals(true, graph.history.syncHistoryPause(graph.api, true))
            clickControl("播放")
            awaitEnd(player)
            withTimeout(10_000) {
                graph.database.historyDao().history("200").first { rows ->
                    rows.any { it.bvid == BVID && it.cid == 42L && it.positionMs == declared && it.durationMs == declared }
                }
            }
            assertReports()
            assertEquals(false, graph.history.syncHistoryPause(graph.api, false))
            clickControl("播放")
            compose.waitUntil("replay from the start despite the longer declared duration", 5_000) {
                compose.runOnUiThread { player.isPlaying && player.currentPosition in 0L..1_000L }
            }
            awaitEnd(player)
            assertReports(42 to 5, 42 to -1)
            clickControl("返回")
            graph.awaitSaved(42, declared, durationMs = declared)
        }
        assertReports(42 to 5, 42 to -1)
    }

    @Test fun pausedPartSwitchAndExitReportEachCidOnce() {
        withVideo { player, graph ->
            seekPaused(player, 42, 1_500)
            assertReports()
            clickControl("下一集")
            awaitPaused(player, 84, 0)
            assertReports(42 to 1)
            assertEquals(1_500L, graph.progress.read(BVID, 42))
            seekPaused(player, 84, 3_500)
            assertReports(42 to 1)
            clickControl("返回")
            assertReports(42 to 1, 84 to 3)
            graph.awaitSaved(84, 3_500)
            assertEquals(1_500L, graph.progress.read(BVID, 42))
            val dao = graph.database.historyDao()
            dao.delete("200", BVID, 84)
            // Keep the second controller connected past the service's five-second save interval.
            assertNull(withTimeoutOrNull(7_000) {
                dao.history("200").first { rows -> rows.any { it.bvid == BVID && it.cid == 84L } }
            })
            assertEquals(1_500L, graph.progress.read(BVID, 42))
        }
        assertReports(42 to 1, 84 to 3)
    }

    @Test fun failedPartSwitchKeepsReportingTheOriginalVideoWithoutSeeking() {
        withVideo(failSecondPart = true) { player, graph ->
            clickControl("播放")
            compose.waitUntil("CID 42 playing", 10_000) { compose.runOnUiThread { player.isPlaying } }
            compose.onNodeWithTag("player-surface").performTouchInput { click(Offset(width * 0.7f, height * 0.23f)) }
            compose.waitUntil("next control while playing CID 42", 5_000) {
                compose.onAllNodes(hasContentDescription("下一集")).fetchSemanticsNodes().size == 1 &&
                    compose.runOnUiThread { player.isPlaying && player.currentPosition >= 1_150 }
            }
            clickControl("下一集")
            val failure = hasText("第二分P加载失败") and hasAnyAncestor(hasTestTag("player-surface"))
            compose.waitUntil("CID 84 playurl failure with CID 42 paused", 10_000) {
                compose.onAllNodes(failure).fetchSemanticsNodes().size == 1 &&
                    compose.runOnUiThread {
                        !player.playWhenReady && player.playbackState == Player.STATE_READY &&
                            player.currentMediaItem?.mediaMetadata?.extras?.getLong("cid") == 42L
                    }
            }
            compose.onNode(failure).assertIsDisplayed()
            assertReports(42 to 1)
            clickControl("播放")
            compose.waitUntil("CID 42 resumes without a seek", 5_000) {
                compose.runOnUiThread { player.isPlaying && player.currentPosition >= 2_000 }
            }
            assertReports(42 to 1, 42 to 5)
            awaitEnd(player)
            assertReports(42 to 1, 42 to 5, 42 to -1)
            clickControl("返回")
            graph.awaitSaved(42, DURATION_MS)
            assertNull(graph.progress.read(BVID, 84))
        }
        assertReports(42 to 1, 42 to 5, 42 to -1)
    }

    @Test fun playingFromZeroReportsFiveSecondsThenCompletionOnlyOnce() {
        withVideo { player, graph ->
            assertReports()
            clickControl("播放")
            compose.waitUntil("playing CID 42", 10_000) { compose.runOnUiThread { player.isPlaying } }
            assertReports(42 to 5)
            assertTrue("Five-second report arrived after playback stopped", compose.runOnUiThread { player.isPlaying })
            awaitEnd(player)
            assertReports(42 to 5, 42 to -1)
            clickControl("返回")
            graph.awaitSaved(42, DURATION_MS)
        }
        assertReports(42 to 5, 42 to -1)
    }

    @Test fun shortPlaybackResumesFromTheReceivedHeartbeatAfterRestart() {
        val phase = InstrumentationRegistry.getArguments().getString("videoHistoryPhase")
        val receipt = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "video-history-seconds")
        val resume = if (phase == "read") receipt.readText().toLong().also { check(it in 1L..4L) } * 1_000 else 0L
        withVideo(resume) { player, graph ->
            assertReports()
            if (phase != "read") {
                clickControl("播放")
                compose.waitUntil("short playback before first periodic report", 10_000) {
                    compose.runOnUiThread { player.isPlaying && player.currentPosition >= 1_500 }
                }
                compose.runOnUiThread { player.pause() }
                compose.waitUntil("short playback paused", 5_000) {
                    compose.runOnUiThread { !player.isPlaying && !player.playWhenReady }
                }
            }
            compose.waitUntil("return control after playback stops", 5_000) {
                compose.onAllNodes(hasContentDescription("返回")).fetchSemanticsNodes().size == 1
            }
            val position = compose.runOnUiThread { player.currentPosition }
            assertTrue("Expected a short play, got $position ms", position in 1_000L..4_999L)
            assertReports()
            clickControl("返回")
            graph.awaitSaved(42, position)
            assertReports(42 to (position / 1_000).toInt())
        }
        if (phase == "write") {
            // Only the intercepted server request crosses processes. Each graph has a fresh Room database.
            val form = reports.single().body as FormBody
            receipt.writeText(form.value((0 until form.size).single { form.name(it) == "played_time" }))
        }
        reportRestartPhase("video_history", phase)
    }

    private fun awaitEnd(player: MediaController, cid: Long = 42) {
        compose.waitUntil("natural end of CID $cid", 15_000) {
            compose.runOnUiThread {
                player.playbackState == Player.STATE_ENDED && player.currentMediaItem?.mediaMetadata?.extras?.getLong("cid") == cid
            }
        }
        val endPosition = compose.runOnUiThread {
            assertEquals(DURATION_MS, player.duration)
            player.currentPosition
        }
        // Mirror the 50 ms replay boundary in PlayerSurface on both sides of the WAV end.
        assertTrue("Ended at $endPosition ms for $DURATION_MS ms", endPosition in (DURATION_MS - 50)..(DURATION_MS + 50))
    }

    private fun awaitPaused(player: MediaController, cid: Long, position: Long) {
        compose.waitUntil("CID $cid ready and paused at $position ms", 15_000) {
            compose.runOnUiThread {
                check(player.playerError == null) { "CID $cid: ${player.playerError}" }
                player.currentMediaItem?.mediaMetadata?.extras?.getLong("cid") == cid &&
                    player.playbackState == Player.STATE_READY && !player.playWhenReady && !player.isPlaying &&
                    player.currentPosition == position && player.duration == DURATION_MS
            }
        }
    }

    private fun seekPaused(player: MediaController, cid: Long, position: Long) {
        compose.runOnIdle { player.seekTo(position) }
        awaitPaused(player, cid, position)
        // The screen has a separate controller. Wait until its slider reflects the seek too.
        if (compose.onAllNodes(hasContentDescription("下一集")).fetchSemanticsNodes().isEmpty()) {
            compose.onNodeWithTag("player-surface").performTouchInput { click(Offset(width * 0.7f, height * 0.23f)) }
        }
        val progress = SemanticsMatcher("absolute playback position $position ms") {
            val range = it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
            range != null && range.current == position.toFloat() && range.range.endInclusive == DURATION_MS.toFloat()
        }
        compose.waitUntil("CID $cid slider at $position ms", 5_000) {
            compose.onAllNodes(progress).fetchSemanticsNodes().size == 1
        }
    }

    private fun clickControl(label: String) {
        val icon = hasContentDescription(label)
        compose.waitUntil(label, 5_000) { compose.onAllNodes(icon).fetchSemanticsNodes().size == 1 }
        compose.onNode(icon).assertIsDisplayed().performClick()
        compose.waitForIdle()
    }

    private suspend fun AppGraph.awaitSaved(cid: Long, position: Long, owner: String = "200", durationMs: Long = DURATION_MS) {
        compose.onNodeWithTag("player-surface").assertDoesNotExist()
        withTimeout(10_000) {
            database.historyDao().history(owner).first { rows ->
                rows.any { it.bvid == BVID && it.cid == cid && it.positionMs == position && it.durationMs == durationMs }
            }
        }
        assertEquals(position, progress.read(BVID, cid))
    }

    private fun assertReports(vararg expected: Pair<Int, Int>, owners: List<String> = List(expected.size) { "200" }) {
        compose.waitUntil("heartbeat sequence ${expected.toList()}", 10_000) { reports.size >= expected.size }
        assertEquals(expected.size, reports.size)
        val actual = reports.mapIndexed { index, request ->
            assertEquals("POST", request.method)
            assertEquals("https://api.bilibili.com/x/click-interface/web/heartbeat", request.url.toString())
            val session = checkNotNull(request.tag(NetworkSession::class.java))
            assertEquals(owners[index], session.accessKey)
            assertEquals("SESSDATA=cookie-${owners[index]}", session.cookieHeader(request.url.toString())
                ?.split("; ")?.single { it.startsWith("SESSDATA=") })
            val form = request.body as FormBody
            assertEquals(5, form.size)
            (0 until form.size).associate { form.name(it) to form.value(it) }
        }
        assertEquals(expected.mapIndexed { index, (cid, seconds) ->
            mapOf("bvid" to BVID, "cid" to cid.toString(), "type" to "3",
                "played_time" to seconds.toString(), "csrf" to "csrf-${owners[index]}")
        }, actual)
    }

    private fun withVideo(
        resume: Long = 0, failSecondPart: Boolean = false, declaredDurationMs: Long = DURATION_MS,
        checks: suspend (MediaController, AppGraph) -> Unit,
    ) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wav = File.createTempFile("video-history-", ".wav", context.cacheDir)
        try {
            writeSilentWav(wav, seconds = (DURATION_MS / 1_000).toInt())
            withIsolatedAppGraphStorage(client(Uri.fromFile(wav), resume, failSecondPart, declaredDurationMs)) { storage ->
                storage.withGraph { graph ->
                    graph.sessions.importAccounts("""{
                        "100":{"type":[${AccountRole.MAIN.ordinal}],"accessKey":"100","cookies":{"SESSDATA":"cookie-100","bili_jct":"csrf-100"}},
                        "200":{"type":[${AccountRole.HEARTBEAT.ordinal}],"accessKey":"200","cookies":{"SESSDATA":"cookie-200","bili_jct":"csrf-200"}}
                    }""")
                    assertNull(graph.progress.read(BVID, 42))
                    val show = mutableStateOf(true)
                    val service = ComponentName(context, PiliPlaybackService::class.java)
                    val session = compose.runOnUiThread {
                        MediaController.Builder(context, SessionToken(context, service)).buildAsync()
                    }
                    try {
                        val player = session.get(10, TimeUnit.SECONDS)
                        compose.runOnUiThread { player.clearMediaItems() }
                        compose.setContent {
                            MaterialTheme {
                                if (show.value) VideoScreen(graph.repository, BVID, graph.settings, graph.videoDanmaku,
                                    progressStore = graph.progress, onBack = { show.value = false },
                                    preferences = PlayerPreferences(showDanmaku = false, showSeekPreview = false, controlsDurationMs = 30_000),
                                    onManageDanmaku = {}, onHome = {}, mediaCover = { _, _, _ -> },
                                    replies = { _, _, _, _, _, _ -> }, replyThread = { _, _, _, _ -> })
                            }
                        }
                        awaitPaused(player, 42, resume)
                        checks(player, graph)
                        compose.runOnUiThread { player.clearMediaItems() }
                    } finally {
                        try {
                            compose.runOnUiThread { show.value = false }
                            compose.waitForIdle()
                        } finally {
                            compose.runOnUiThread {
                                MediaController.releaseFuture(session)
                                context.stopService(Intent().setComponent(service))
                            }
                        }
                    }
                }
            }
        } finally {
            wav.delete()
        }
    }

    private fun client(wave: Uri, resume: Long, failSecondPart: Boolean, declaredDurationMs: Long) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val data = when (request.url.encodedPath) {
            BiliEndpoints.heartBeat -> {
                reports += request
                "{}"
            }
            BiliEndpoints.videoIntro -> """{"aid":170001,"bvid":"$BVID","cid":42,"title":"视频上报",
                "pages":[{"page":1,"cid":42,"part":"P1"},{"page":2,"cid":84,"part":"P2"}]}"""
            BiliEndpoints.ugcUrl -> """{"timelength":$declaredDurationMs,"last_play_time":$resume,"durl":[{"length":$DURATION_MS,"url":"$wave"}]}"""
            BiliEndpoints.userInfo -> """{"wbi_img":{"img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png",
                "sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
            else -> "{}"
        }
        val gate = expireFirstReport
        val body = when {
            gate != null && reports.firstOrNull() === request -> {
                check(gate.await(45, TimeUnit.SECONDS))
                """{"code":-101,"message":"登录已失效"}"""
            }
            failSecondPart && request.url.encodedPath == BiliEndpoints.ugcUrl && request.url.queryParameter("cid") == "84" ->
                """{"code":-500,"message":"第二分P加载失败"}"""
            else -> """{"code":0,"data":$data}"""
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody()).build()
    }.build()

    private companion object {
        const val BVID = "BV17x411w7KC"
        const val DURATION_MS = 8_000L
    }
}
