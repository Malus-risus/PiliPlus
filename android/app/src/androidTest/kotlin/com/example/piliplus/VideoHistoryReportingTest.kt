package com.example.piliplus

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.SystemClock
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.OfflinePlaybackProgress
import com.example.piliplus.core.data.WatchHistory
import com.example.piliplus.core.data.clearIndependentStores
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.player.AudioScreen
import com.example.piliplus.feature.player.PiliPlaybackService
import com.example.piliplus.feature.player.PlaybackPosition
import com.example.piliplus.feature.player.PlaybackProgressStore
import com.example.piliplus.feature.player.PlayerPreferences
import com.example.piliplus.feature.player.SeasonAccounts
import com.example.piliplus.feature.player.VideoScreen
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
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
    private data class Report(val request: Request, val accessKey: String?, val boundCookie: String?)
    private val reports = CopyOnWriteArrayList<Report>()
    private val seasonReaders = CopyOnWriteArrayList<String>()
    private val streamReaders = CopyOnWriteArrayList<String>()
    private val courseWrites = CopyOnWriteArrayList<String>()
    private val notices = CopyOnWriteArrayList<String>()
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

    @Test fun retainedPausePreservesTheNextWatchAccountsPositionUntilItsOwnSeek() {
        val prior = savedRow("100", 6_000)
        withVideo(background = true, reopen = true) { player, graph ->
            graph.database.historyDao().save(prior)
            leavePaused(player, graph)
            val original = graph.database.historyDao().history("200").first().single()
            graph.sessions.selectTemporarily("100", AccountRole.HEARTBEAT)
            assertEquals("100", graph.sessions.accountFor(AccountRole.HEARTBEAT)?.id)
            assertEquals(prior.positionMs, graph.progress.read(BVID, 42))
            graph.assertHistoryStable(listOf(prior, original))
            awaitPaused(player, 42, 1_500)

            // The retained service must still accept a new seek without reopening the screen.
            compose.runOnUiThread { player.seekTo(3_500) }
            awaitPaused(player, 42, 3_500)
            graph.awaitSaved(42, 3_500, "100")
            assertEquals(original, graph.database.historyDao().history("200").first().single())
            assertTrue(graph.database.historyDao().history("guest").first().isEmpty())
        }
        assertReports(42 to 1)
    }

    @Test fun retainedPauseAndNaturalEndDoNotRestoreClearedHistory() {
        withVideo(background = true, reopen = true) { player, graph ->
            leavePaused(player, graph)
            graph.history.clear()
            graph.assertHistoryStable(emptyList())
            awaitPaused(player, 42, 1_500)

            compose.runOnUiThread { player.seekTo(4_500) }
            awaitPaused(player, 42, 4_500)
            compose.runOnUiThread { player.play() }
            compose.waitUntil("retained CID 42 advances after clearing history", 10_000) {
                compose.runOnUiThread { player.isPlaying && player.currentPosition >= 5_000 }
            }
            awaitEnd(player)
            assertReports(42 to 1, 42 to -1)
            graph.awaitSaved(42, DURATION_MS)
            graph.history.clear()
            graph.assertHistoryStable(emptyList())
            awaitEnd(player)
        }
        assertReports(42 to 1, 42 to -1)
    }

    @Test fun switchingBeforePartChangeAndResettingBeforeExitDoNotReassignPausedProgress() {
        val prior = savedRow("100", 6_000)
        withVideo(reopen = true, finalCid = 84) { player, graph ->
            graph.database.historyDao().save(prior)
            seekPaused(player, 42, 1_500)
            graph.awaitRoom(42, 1_500, "200", DURATION_MS)
            val original = graph.watchRows().first()
            graph.sessions.selectTemporarily("100", AccountRole.HEARTBEAT)
            clickControl("下一集")
            awaitPaused(player, 84, 0)
            assertReports(42 to 1, owners = listOf("100"))
            assertEquals(original, graph.watchRows().first())
            assertEquals(prior.positionMs, graph.progress.read(BVID, 42))
            seekPaused(player, 84, 3_500)
            graph.awaitRoom(84, 3_500, "100", DURATION_MS)
            graph.resetPlaybackStores()
            awaitPaused(player, 84, 3_500)
            clickControl("返回")
            compose.onNodeWithTag("player-surface").assertDoesNotExist()
            graph.assertHistoryStable(emptyList())
        }
        assertReports(42 to 1, owners = listOf("100"))
    }

    @Test fun pausedEpisodeReloadKeepsBothAccountsPositionsOnExit() =
        checkPausedSeasonReload(pugv = false, seek = false)

    @Test fun pausedEpisodeReloadAllowsANewOwnersSeek() =
        checkPausedSeasonReload(pugv = false, seek = true)

    @Test fun pausedCourseReloadKeepsBothAccountsPositionsOnExit() =
        checkPausedSeasonReload(pugv = true, seek = false)

    @Test fun pausedCourseReloadAllowsANewOwnersSeek() =
        checkPausedSeasonReload(pugv = true, seek = true)

    @Test fun courseStarRejectsPreFrameClicksOnSwitchReturnAndSameUidRenewal() {
        withVideo(pugv = true) { player, graph ->
            fun tag() = compose.runOnUiThread { player.currentMediaItem?.mediaMetadata?.extras?.getString("historySession") }
            val star = hasContentDescription("收藏") and isEnabled()
            suspend fun retire(change: suspend (() -> Unit) -> Unit) {
                compose.waitUntil("course star ready", 10_000) { compose.onAllNodes(star).fetchSemanticsNodes().size == 1 }
                val click = checkNotNull(compose.onNode(star).fetchSemanticsNode().config[SemanticsActions.OnClick].action)
                val oldTag = checkNotNull(tag())
                compose.mainClock.autoAdvance = false
                try {
                    change { compose.runOnUiThread { assertTrue(click()) } }
                } finally {
                    compose.mainClock.autoAdvance = true
                }
                compose.waitUntil("course rebound", 15_000) { tag()?.let { it != oldTag } == true }
                awaitPaused(player, 42, 0)
                assertTrue(courseWrites.isEmpty())
                assertTrue(notices.none { it.contains("收藏") })
            }
            retire { click ->
                graph.sessions.selectTemporarily("200", AccountRole.MAIN)
                click()
                graph.sessions.selectTemporarily("100", AccountRole.MAIN)
                click()
            }
            retire { click ->
                graph.sessions.importAccounts("""{
                    "100":{"type":[0],"accessKey":"renewed","cookies":{"SESSDATA":"fixture-new","bili_jct":"csrf-new"}}
                }""")
                click()
            }
            compose.onNode(star).performClick()
            compose.waitUntil("current course favorite accepted", 10_000) {
                "收藏成功" in notices && compose.onAllNodes(hasContentDescription("取消收藏")).fetchSemanticsNodes().size == 1
            }
            assertEquals(listOf("renewed"), courseWrites.toList())
        }
    }

    @Test fun courseReloadsEqualMediaAfterSameUidWatchAndStreamRenewals() {
        withVideo(pugv = true) { player, graph ->
            fun tag() = compose.runOnUiThread { player.currentMediaItem?.mediaMetadata?.extras?.getString("historySession") }
            suspend fun renew(id: Int, role: AccountRole, key: String) {
                val previous = checkNotNull(tag())
                graph.sessions.importAccounts("""{
                    "$id":{"type":[${role.ordinal}],"accessKey":"$key","cookies":{"SESSDATA":"fixture-$key"}}
                }""")
                compose.waitUntil("new media configured for $role", 15_000) {
                    tag()?.let { it != previous } == true &&
                        (if (role == AccountRole.VIDEO) streamReaders else seasonReaders).lastOrNull() == key
                }
                awaitPaused(player, 42, 0)
            }
            renew(300, AccountRole.VIDEO, "video-first")
            renew(300, AccountRole.VIDEO, "video-next")
            renew(200, AccountRole.HEARTBEAT, "watch-next")
            assertEquals(listOf("200", "watch-next"), seasonReaders.distinct())
            assertEquals(listOf("", "video-first", "video-next"), streamReaders.distinct())
            assertEquals("video-next", streamReaders.last())
        }
    }

    private fun checkPausedSeasonReload(pugv: Boolean, seek: Boolean) {
        withVideo(reopen = true, pugv = pugv) { player, graph ->
            fun tag() = compose.runOnUiThread { player.currentMediaItem?.mediaMetadata?.extras?.getString("historySession") }
            val prior = savedRow("100", 6_000)
            graph.database.historyDao().save(prior)
            seekPaused(player, 42, 1_500)
            graph.awaitRoom(42, 1_500, "200", DURATION_MS)
            val original = graph.watchRows().first()
            val oldTag = checkNotNull(tag())
            graph.sessions.selectTemporarily("100", AccountRole.HEARTBEAT)
            compose.waitUntil("new media configured for the new season reader", 15_000) {
                seasonReaders.lastOrNull() == "100" && tag()?.let { it != oldTag } == true
            }
            awaitPaused(player, 42, 1_500)
            assertEquals(listOf("200", "100"), seasonReaders.distinct())
            assertEquals(prior.positionMs, graph.progress.read(BVID, 42))
            assertEquals(original, graph.watchRows().first())
            if (seek) {
                seekPaused(player, 42, 3_500)
                graph.awaitRoom(42, 3_500, "100", DURATION_MS)
            }
            val expected = graph.watchRows().first()
            assertEquals(original.single { it.accountId == "200" }, expected.single { it.accountId == "200" })
            assertReports()
            clickControl("返回")
            compose.onNodeWithTag("player-surface").assertDoesNotExist()
            graph.assertHistoryStable(expected)
        }
        // Flutter's manual exit report uses the current watch role independently of the Room sample.
        assertReports(42 to if (seek) 3 else 1, owners = listOf("100"), pugv = pugv)
    }

    @Test fun retainedServiceAfterResetOnlyWritesGuestProgressForANewSeek() {
        withVideo(background = true, reopen = true) { player, graph ->
            leavePaused(player, graph)
            graph.resetPlaybackStores()
            graph.assertHistoryStable(emptyList())
            awaitPaused(player, 42, 1_500)
            compose.runOnUiThread { player.seekTo(3_500) }
            awaitPaused(player, 42, 3_500)
            graph.awaitSaved(42, 3_500, "guest")
            assertEquals("guest", graph.watchRows().first().single().accountId)
        }
        assertReports(42 to 1)
    }

    @Test fun pausedVideoAudioDoesNotRebindOnNextTrackOrExitAfterReset() {
        withVideo(audioOnly = true, reopen = true, finalCid = 84) { player, graph ->
            suspend fun pauseAndSeek(cid: Long, position: Long, owner: String) {
                compose.waitUntil("video audio CID $cid playing", 15_000) {
                    compose.runOnUiThread {
                        player.isPlaying && player.currentMediaItem?.mediaMetadata?.extras?.getLong("cid") == cid
                    }
                }
                clickControl("暂停")
                compose.waitUntil("video audio paused", 5_000) {
                    compose.runOnUiThread { !player.playWhenReady && !player.isPlaying }
                }
                compose.runOnUiThread { player.seekTo(position) }
                awaitPaused(player, cid, position)
                graph.awaitRoom(cid, position, owner, DURATION_MS)
            }

            val prior = savedRow("100", 6_000)
            graph.database.historyDao().save(prior)
            pauseAndSeek(42, 1_500, "200")
            val original = graph.database.historyDao().history("200").first().single()
            graph.sessions.selectTemporarily("100", AccountRole.HEARTBEAT)
            clickControl("下一首")
            pauseAndSeek(84, 3_500, "100")
            assertEquals(prior, graph.database.historyDao().history("100").first().single { it.cid == 42L })
            assertEquals(original, graph.database.historyDao().history("200").first().single())
            graph.resetPlaybackStores()
            clickControl("返回")
            compose.onNode(hasContentDescription("下一首")).assertDoesNotExist()
            graph.assertHistoryStable(emptyList())
        }
        assertReports()
    }

    private suspend fun AppGraph.resetPlaybackStores() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val prefs = "video-reset-" + java.util.UUID.randomUUID()
        val isolated = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = app.getSharedPreferences(prefs, mode)
        }
        try {
            OfflinePlaybackProgress.save(isolated, 42, 2_500, OfflinePlaybackProgress.generation)
            assertEquals(2_500L, OfflinePlaybackProgress.read(isolated, 42))
            val cutoff = history.acceptOperation()
            clearIndependentStores(
                { history.clearLocalData(isolated, cutoff) },
                { sessions.resetAccounts() },
                { settings.resetAll() },
            )
            assertTrue(sessions.accounts.value.isEmpty())
            reports.forEach { (request) ->
                val retired = checkNotNull(request.tag(NetworkSession::class.java))
                assertNull(retired.accessKey)
                assertNull(retired.cookieHeader(request.url.toString()))
                assertNull(retired.csrfFor(request.url.toString()))
            }
            assertNull(OfflinePlaybackProgress.read(isolated, 42))
            assertTrue(watchRows().first().isEmpty())
        } finally {
            app.deleteSharedPreferences(prefs)
        }
    }

    @Test fun temporaryIncognitoSuppressesPlaybackAndExitHistory() = checkPrivatePlayback(expired = false)

    @Test fun expiredWatchAccountSuppressesPlaybackAndExitHistory() = checkPrivatePlayback(expired = true)

    private fun checkPrivatePlayback(expired: Boolean) {
        val prior = listOf(savedRow("100", 1_000), savedRow("200", 2_000))
        withVideo(reopen = true) { player, graph ->
            val sessions = graph.sessions
            assertTrue(graph.repository.canReportPlayback())
            prior.forEach { graph.database.historyDao().save(it) }
            if (expired) {
                sessions.sessionFor(AccountRole.HEARTBEAT).onAuthenticationExpired()
                withTimeout(10_000) { sessions.roleAccounts.first { it[AccountRole.HEARTBEAT]?.needsLogin == true } }
                assertEquals("200", sessions.accountFor(AccountRole.HEARTBEAT)?.id)
            } else {
                sessions.selectTemporarily(null, AccountRole.HEARTBEAT)
                assertNull(sessions.accountFor(AccountRole.HEARTBEAT))
            }
            assertEquals("100", sessions.accountFor(AccountRole.MAIN)?.takeUnless { it.needsLogin }?.id)
            assertEquals(false, graph.repository.canReportPlayback())
            assertEquals(prior, graph.watchRows().first())
            clickControl("播放")
            compose.waitUntil("private CID 42 plays past the first heartbeat", 12_000) {
                compose.runOnUiThread {
                    player.isPlaying && player.currentPosition >= 5_500 &&
                        player.currentMediaItem?.mediaMetadata?.extras?.getLong("cid") == 42L
                }
            }
            compose.runOnUiThread { player.pause() }
            compose.waitUntil("private playback paused before exit", 5_000) {
                compose.runOnUiThread { !player.playWhenReady && player.playbackState == Player.STATE_READY }
            }
            assertEquals(prior, graph.watchRows().first())
            assertReports()
            clickControl("返回")
            compose.onNodeWithTag("player-surface").assertDoesNotExist()
            graph.assertHistoryStable(prior)
        }
        assertReports()
    }

    private fun savedRow(owner: String, position: Long) =
        WatchHistory(owner, BVID, 42, "原记录-$owner", "cover-$owner", position, DURATION_MS, 123)

    private fun AppGraph.watchRows() = database.historyDao().run {
        combine(history("100"), history("200"), history("guest")) { main, watch, guest -> main + watch + guest }
    }

    private suspend fun AppGraph.assertHistoryStable(expected: List<WatchHistory>) {
        assertEquals(expected, watchRows().first())
        // Use wall time: the service saves every five seconds, independently of Compose's clock.
        assertNull(withTimeoutOrNull(7_000) { watchRows().first { it != expected } })
        assertEquals(expected, watchRows().first())
    }

    private suspend fun leavePaused(player: MediaController, graph: AppGraph) {
        seekPaused(player, 42, 1_500)
        clickControl("返回")
        graph.awaitSaved(42, 1_500)
        assertReports(42 to 1)
        awaitPaused(player, 42, 1_500)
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

    private data class ProgressWrite(val boundAt: Long, val startedAt: Long, val value: PlaybackPosition)

    @Test fun shortPlaybackResumesFromTheReceivedHeartbeatAfterRestart() {
        val phase = InstrumentationRegistry.getArguments().getString("videoHistoryPhase")
        val receipt = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "video-history-seconds")
        val resume = if (phase == "read") receipt.readText().toLong().also { check(it in 1L..4L) } * 1_000 else 0L
        val samples = CopyOnWriteArrayList<ProgressWrite>()
        withVideo(resume, samples = samples) { player, graph ->
            assertReports()
            var service: Player? = null
            val idle = mutableListOf<String>()
            var pauseRequest: Long? = null
            if (phase != "read") {
                clickControl("播放")
                compose.waitUntil("short playback started", 5_000) { compose.runOnUiThread { player.isPlaying } }
                compose.onNodeWithTag("player-surface").performTouchInput { click(Offset(width * 0.7f, height * 0.23f)) }
                compose.waitUntil("short playback before first periodic report", 10_000) {
                    compose.runOnUiThread { player.isPlaying && player.currentPosition >= 1_500 }
                }
                compose.runOnUiThread {
                    PiliPlaybackService.onIdleSample = { source, position ->
                        val controller = source is MediaController
                        if (!controller) service = source
                        val cid = source.currentMediaItem?.mediaMetadata?.extras?.getLong("cid")
                        idle += "${if (controller) "controller" else "service"} cid=$cid ms=$position at=${SystemClock.elapsedRealtime()}"
                    }
                }
                pauseRequest = SystemClock.elapsedRealtime()
                clickControl("暂停")
                compose.waitUntil("short playback paused", 5_000) {
                    compose.runOnUiThread { !player.isPlaying && !player.playWhenReady }
                }
            }
            compose.waitUntil("return control after playback stops", 5_000) {
                compose.onAllNodes(hasContentDescription("返回")).fetchSemanticsNodes().size == 1
            }
            val controllerPosition = compose.runOnUiThread { player.currentPosition }
            val observed = SystemClock.elapsedRealtime()
            assertTrue("Expected a short play, got $controllerPosition ms", controllerPosition in 1_000L..4_999L)
            val pausedController = if (phase == "read") {
                assertEquals(resume, controllerPosition)
                controllerPosition
            } else {
                // Both controllers can retain an estimate until the service finishes pausing.
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                val paused = compose.runOnUiThread {
                    MediaController.Builder(context, checkNotNull(player.connectedToken)).buildAsync()
                }
                try {
                    val snapshot = paused.get(10, TimeUnit.SECONDS)
                    compose.runOnUiThread {
                        assertEquals(player.currentMediaItem?.mediaId, snapshot.currentMediaItem?.mediaId)
                        assertEquals(42L, snapshot.currentMediaItem?.mediaMetadata?.extras?.getLong("cid"))
                        assertEquals(DURATION_MS, snapshot.duration)
                        assertTrue(!snapshot.isPlaying && !snapshot.playWhenReady)
                        assertEquals(Player.STATE_READY, snapshot.playbackState)
                        snapshot.currentPosition
                    }
                } finally {
                    compose.runOnUiThread { MediaController.releaseFuture(paused) }
                }
            }
            assertTrue("Expected a short play, got $pausedController ms", pausedController in 1_000L..4_999L)
            assertReports()
            val ranges = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
            val slider = compose.onAllNodes(ranges).fetchSemanticsNodes().mapNotNull {
                it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
                    ?.takeIf { range -> range.range.endInclusive == DURATION_MS.toFloat() }?.current
            }
            if (phase != "read") {
                compose.waitUntil("service observed the pause", 5_000) { compose.runOnUiThread { service != null } }
                val barrier = compose.runOnUiThread { (service as ExoPlayer).createMessage { _, _ -> }.send() }
                assertTrue(barrier.blockUntilDelivered(5_000))
            }
            val settled = compose.runOnUiThread {
                service?.let {
                    assertEquals(player.currentMediaItem?.mediaId, it.currentMediaItem?.mediaId)
                    assertEquals(42L, it.currentMediaItem?.mediaMetadata?.extras?.getLong("cid"))
                    assertTrue(!it.isPlaying && !it.playWhenReady)
                    assertEquals(Player.STATE_READY, it.playbackState)
                    it.currentPosition
                }
            }
            val position = if (phase == "read") resume else checkNotNull(settled)
            assertTrue("Expected a short play, got $position ms", position in 1_000L..4_999L)
            val leaving = SystemClock.elapsedRealtime()
            clickControl("返回")
            try {
                graph.awaitSaved(42, position)
                assertReports(42 to (position / 1_000).toInt())
                val sample = samples.last().value
                assertEquals(BVID, sample.bvid)
                assertEquals(42L, sample.cid)
                assertEquals(position, sample.positionMs)
                assertEquals(DURATION_MS, sample.durationMs)
            } catch (failure: Throwable) {
                val rows = graph.watchRows().first().map { "${it.accountId}/${it.cid}=${it.positionMs}/${it.durationMs}" }
                val saves = samples.map { (bound, start, value) ->
                    "bind=$bound start=$start ${value.cid}=${value.positionMs}/${value.durationMs}"
                }
                val seconds = reports.map { report ->
                    val form = report.request.body as FormBody
                    (0 until form.size).find { form.name(it) == "played_time" }?.let { form.value(it) }
                }
                throw AssertionError("phase=$phase owner=200 cid=42 controller=$controllerPosition/$DURATION_MS ms paused=$pausedController " +
                    "pause=$pauseRequest observed=$observed slider=$slider exit=$leaving settled=$settled " +
                    "idle=${compose.runOnUiThread { idle.toList() }} " +
                    "progress writes=$saves Room=$rows heartbeat seconds=$seconds", failure)
            }
        }
        if (phase == "write") {
            // Only the intercepted server request crosses processes. Each graph has a fresh Room database.
            val form = reports.single().request.body as FormBody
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
        awaitRoom(cid, position, owner, durationMs)
    }

    private suspend fun AppGraph.awaitRoom(cid: Long, position: Long, owner: String, durationMs: Long) {
        withTimeout(10_000) {
            database.historyDao().history(owner).first { rows ->
                rows.any { it.bvid == BVID && it.cid == cid && it.positionMs == position && it.durationMs == durationMs }
            }
        }
        assertEquals(position, progress.read(BVID, cid))
    }

    private fun assertReports(
        vararg expected: Pair<Int, Int>, owners: List<String> = List(expected.size) { "200" }, pugv: Boolean? = null,
    ) {
        compose.waitUntil("heartbeat sequence ${expected.toList()}", 10_000) { reports.size >= expected.size }
        assertEquals(expected.size, reports.size)
        val actual = reports.mapIndexed { index, (request, accessKey, boundCookie) ->
            assertEquals("POST", request.method)
            assertEquals("https://api.bilibili.com/x/click-interface/web/heartbeat", request.url.toString())
            assertEquals(owners[index], accessKey)
            assertEquals(listOf("SESSDATA=cookie-${owners[index]}", "bili_jct=csrf-${owners[index]}"),
                boundCookie?.split("; ")?.sorted())
            val form = request.body as FormBody
            assertEquals(if (pugv == null) 5 else 7, form.size)
            (0 until form.size).associate { form.name(it) to form.value(it) }
        }
        assertEquals(expected.mapIndexed { index, (cid, seconds) ->
            buildMap {
                if (pugv == true) put("aid", "170001") else put("bvid", BVID)
                put("cid", cid.toString())
                put("type", when (pugv) { null -> "3"; true -> "10"; false -> "4" })
                if (pugv != null) { put("epid", "10"); put("sid", "88") }
                put("played_time", seconds.toString())
                put("csrf", "csrf-${owners[index]}")
            }
        }, actual)
    }

    private fun withVideo(
        resume: Long = 0, failSecondPart: Boolean = false, declaredDurationMs: Long = DURATION_MS,
        background: Boolean = false, reopen: Boolean = false, finalCid: Long = 42, audioOnly: Boolean = false,
        pugv: Boolean? = null, samples: MutableList<ProgressWrite>? = null,
        checks: suspend (MediaController, AppGraph) -> Unit,
    ) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wav = File.createTempFile("video-history-", ".wav", context.cacheDir)
        try {
            writeSilentWav(wav, seconds = (DURATION_MS / 1_000).toInt())
            withIsolatedAppGraphStorage(client(Uri.fromFile(wav), resume, failSecondPart, declaredDurationMs, audioOnly)) { storage ->
                var saved: List<WatchHistory>? = null
                storage.withGraph { graph ->
                    graph.sessions.importAccounts("""{
                        "100":{"type":[${AccountRole.MAIN.ordinal}],"accessKey":"100","cookies":{"SESSDATA":"cookie-100","bili_jct":"csrf-100"}},
                        "200":{"type":[${AccountRole.HEARTBEAT.ordinal}],"accessKey":"200","cookies":{"SESSDATA":"cookie-200","bili_jct":"csrf-200"}}
                    }""")
                    assertNull(graph.progress.read(BVID, 42))
                    val progress = if (samples == null) graph.progress else object : PlaybackProgressStore by graph.progress {
                        override fun bind(): PlaybackProgressStore {
                            val boundAt = SystemClock.elapsedRealtime()
                            val bound = graph.progress.bind()
                            return object : PlaybackProgressStore by bound {
                                override suspend fun write(progress: PlaybackPosition) {
                                    samples.add(ProgressWrite(boundAt, SystemClock.elapsedRealtime(), progress))
                                    bound.write(progress)
                                }
                            }
                        }
                    }
                    if (background) {
                        graph.settings.set("continuePlayInBackground", JsonPrimitive(true))
                        assertTrue(graph.settings.preferences.value.continuePlayInBackground)
                    }
                    val show = mutableStateOf(true)
                    val service = ComponentName(context, PiliPlaybackService::class.java)
                    val session = compose.runOnUiThread {
                        MediaController.Builder(context, SessionToken(context, service)).buildAsync()
                    }
                    try {
                        val player = session.get(10, TimeUnit.SECONDS)
                        compose.runOnUiThread { player.clearMediaItems() }
                        compose.setContent {
                            val roles = graph.sessions.roleAccounts.collectAsStateWithLifecycle().value
                            MaterialTheme {
                                if (show.value && audioOnly) {
                                    AudioScreen(graph.repository, graph.settings, BVID, cid = 42, progressStore = graph.progress,
                                        onBack = { show.value = false })
                                } else if (show.value) VideoScreen(graph.repository, if (pugv == null) BVID else "", graph.settings, graph.videoDanmaku,
                                    episodeId = if (pugv == null) null else 10L, seasonId = if (pugv == null) null else 88L, pugv = pugv,
                                    seasonAccounts = SeasonAccounts.from(roles, graph.sessions.guestMainKey),
                                    ownsMain = { it != null && graph.sessions.ownsPage(it) },
                                    apiWhileMain = { graph.apiWhileMain(checkNotNull(it)) },
                                    onNotice = { notices.add(it) },
                                    progressStore = progress, onBack = { show.value = false },
                                    preferences = PlayerPreferences(showDanmaku = false, showSeekPreview = false, controlsDurationMs = 30_000),
                                    onManageDanmaku = {}, onHome = {}, mediaCover = { _, _, _ -> },
                                    replies = { _, _, _, _, _, _ -> }, replyThread = { _, _, _, _ -> })
                            }
                        }
                        if (!audioOnly) awaitPaused(player, 42, resume)
                        checks(player, graph)
                        if (reopen) {
                            compose.runOnUiThread {
                                assertTrue(player.isConnected)
                                assertEquals(finalCid, player.currentMediaItem?.mediaMetadata?.extras?.getLong("cid"))
                            }
                            saved = graph.watchRows().first()
                        }
                        compose.runOnUiThread { player.clearMediaItems() }
                        if (reopen) {
                            compose.waitUntil("retained playlist cleared", 5_000) {
                                compose.runOnUiThread { player.isConnected && player.mediaItemCount == 0 && player.currentMediaItem == null }
                            }
                            assertEquals(saved, graph.watchRows().first())
                        }
                    } finally {
                        try {
                            compose.runOnUiThread { show.value = false }
                            compose.waitForIdle()
                        } finally {
                            compose.runOnUiThread {
                                if (samples != null) PiliPlaybackService.onIdleSample = null
                                MediaController.releaseFuture(session)
                                context.stopService(Intent().setComponent(service))
                            }
                        }
                    }
                }
                if (reopen) storage.withGraph { graph -> assertEquals(saved, graph.watchRows().first()) }
            }
        } finally {
            wav.delete()
        }
    }

    private fun client(wave: Uri, resume: Long, failSecondPart: Boolean, declaredDurationMs: Long, audioOnly: Boolean) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val data = when (request.url.encodedPath) {
            BiliEndpoints.heartBeat -> {
                // This fixture intercepts before network cookie injection. The live binding expires on reset.
                val bound = checkNotNull(request.tag(NetworkSession::class.java))
                reports += Report(request, bound.accessKey, bound.cookieHeader(request.url.toString()))
                "{}"
            }
            BiliEndpoints.videoIntro -> """{"aid":170001,"bvid":"$BVID","cid":42,"title":"视频上报",
                "pages":[{"page":1,"cid":42,"part":"P1"},{"page":2,"cid":84,"part":"P2"}]}"""
            BiliEndpoints.pgcInfo, BiliEndpoints.pugvInfo -> {
                seasonReaders += request.tag(NetworkSession::class.java)?.accessKey.orEmpty()
                """{"season_id":88,"title":"剧集上报","episodes":[
                    {"id":10,"ep_id":10,"cid":42,"aid":170001,"bvid":"$BVID","title":"第一集"},
                    {"id":20,"ep_id":20,"cid":84,"aid":170002,"bvid":"BV2","title":"第二集"}]}"""
            }
            BiliEndpoints.addFavPugv, BiliEndpoints.delFavPugv -> {
                courseWrites += request.tag(NetworkSession::class.java)?.accessKey.orEmpty()
                "{}"
            }
            BiliEndpoints.ogvUrl -> {
                streamReaders += request.tag(NetworkSession::class.java)?.accessKey.orEmpty()
                """{"video_info":{"timelength":$declaredDurationMs,"durl":[{"length":$DURATION_MS,"url":"$wave"}]}}"""
            }
            BiliEndpoints.ugcUrl -> if (audioOnly) {
                """{"timelength":$declaredDurationMs,"dash":{"audio":[{"id":30280,"base_url":"$wave","mime_type":"audio/wav"}]}}"""
            } else """{"timelength":$declaredDurationMs,"last_play_time":$resume,"durl":[{"length":$DURATION_MS,"url":"$wave"}]}"""
            BiliEndpoints.userInfo -> """{"wbi_img":{"img_url":"https://i.invalid/7cd084941338484aae1ad9425b84077c.png",
                "sub_url":"https://i.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}"""
            else -> "{}"
        }
        val gate = expireFirstReport
        val body = when {
            gate != null && reports.firstOrNull()?.request === request -> {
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
