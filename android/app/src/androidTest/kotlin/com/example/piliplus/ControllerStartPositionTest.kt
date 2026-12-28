package com.example.piliplus

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.scheduler.Requirements
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.OfflinePlaybackProgress
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.feature.player.OfflineDownloads
import com.example.piliplus.feature.player.OfflinePlayerScreen
import com.example.piliplus.feature.player.PlaybackPosition
import kotlinx.coroutines.runBlocking
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.feature.player.PiliPlaybackService
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@androidx.annotation.OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class ControllerStartPositionTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun freshSessionUsesInitialPositionWithoutSeekCommand() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val wav = File.createTempFile("controller-start-position-", ".wav", context.cacheDir)
        var controllerFuture: Future<MediaController>? = null
        var controller: MediaController? = null
        try {
            writeSilentWav(wav)
            instrumentation.runOnMainSync {
                controllerFuture = MediaController.Builder(
                    context,
                    SessionToken(context, ComponentName(context, PiliPlaybackService::class.java)),
                ).setApplicationLooper(Looper.getMainLooper()).buildAsync()
            }
            val player = checkNotNull(controllerFuture).get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            controller = player
            val ready = CountDownLatch(1)
            instrumentation.runOnMainSync {
                assertEquals(Player.STATE_IDLE, player.playbackState)
                assertEquals(0, player.mediaItemCount)
                assertTrue(player.isCommandAvailable(Player.COMMAND_SET_MEDIA_ITEM))
                assertFalse(player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
                player.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        if (player.playbackState == Player.STATE_READY || player.playerError != null) {
                            ready.countDown()
                        }
                    }
                })
                player.setMediaItem(MediaItem.fromUri(Uri.fromFile(wav)), START_POSITION_MS)
                player.playWhenReady = false
                player.prepare()
            }
            assertTrue("Local WAV did not become ready", ready.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                assertNull("Local WAV failed to prepare", player.playerError)
                assertEquals(Player.STATE_READY, player.playbackState)
                assertTrue(
                    "Expected position near $START_POSITION_MS ms, got ${player.currentPosition} ms",
                    abs(player.currentPosition - START_POSITION_MS) <= POSITION_TOLERANCE_MS,
                )
                assertFalse(player.playWhenReady)
                assertFalse(player.isPlaying)
            }
        } finally {
            try {
                instrumentation.runOnMainSync {
                    try {
                        controller?.clearMediaItems()
                    } finally {
                        try {
                            controllerFuture?.let { MediaController.releaseFuture(it) }
                        } finally {
                            context.stopService(Intent(context, PiliPlaybackService::class.java))
                        }
                    }
                }
            } finally {
                wav.delete()
            }
        }
        // Offline playback leaves the process transport in offline mode, so check the fresh session first.
        verifyOfflineProgressUsesCidAndIsOnlySavedOnExit()
    }

    private fun verifyOfflineProgressUsesCidAndIsOnlySavedOnExit() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val application = context.applicationContext as PiliPlusApplication
        val wav = File.createTempFile("offline-progress-", ".wav", context.cacheDir)
        val downloadId = wav.nameWithoutExtension
        val cid = System.currentTimeMillis()
        val cidKey = cid.toString()
        val mixedKey = "$OFFLINE_BVID-$cid"
        val preferences = context.getSharedPreferences("playback-progress", android.content.Context.MODE_PRIVATE)
        val showPlayer = mutableStateOf(true)
        val downloaded = CountDownLatch(1)
        val downloadListener = object : DownloadManager.Listener {
            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) {
                if (download.request.id == downloadId &&
                    (download.state == Download.STATE_COMPLETED || download.state == Download.STATE_FAILED)) {
                    downloaded.countDown()
                }
            }
        }
        var manager: DownloadManager? = null
        var previousRequirements: Requirements? = null
        var downloadsWerePaused = true
        var graph: AppGraph? = null
        var controllerFuture: Future<MediaController>? = null
        var controller: MediaController? = null
        try {
            compose.waitUntil(TIMEOUT_SECONDS * 1000) { application.graph.value != null }
            val currentGraph = checkNotNull(application.graph.value)
            graph = currentGraph
            val activity = compose.activity
            writeSilentWav(wav)
            instrumentation.runOnMainSync {
                val downloads = OfflineDownloads.manager(context)
                manager = downloads
                previousRequirements = downloads.requirements
                downloadsWerePaused = downloads.downloadsPaused
                downloads.addListener(downloadListener)
                downloads.setRequirements(Requirements(0))
                downloads.resumeDownloads()
                downloads.addDownload(DownloadRequest.Builder(downloadId, Uri.fromFile(wav))
                    .setMimeType("audio/wav")
                    .setData(
                        """{"title":"offline progress","baseTitle":"offline progress","bvid":"$OFFLINE_BVID","cid":$cid,"group":"$downloadId","parts":1,"durationMs":$OFFLINE_DECLARED_DURATION_MS}"""
                            .toByteArray(Charsets.UTF_8),
                    ).build())
            }
            assertTrue("Local WAV download did not finish", downloaded.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
            assertEquals(Download.STATE_COMPLETED, checkNotNull(checkNotNull(manager).downloadIndex.getDownload(downloadId)).state)
            assertTrue("Could not delete the downloaded source WAV", wav.delete())
            preferences.edit().putLong(cidKey, START_POSITION_MS).putLong(mixedKey, OFFLINE_MIXED_POSITION_MS).commit()
            runBlocking {
                currentGraph.progress.write(PlaybackPosition(OFFLINE_BVID, cid, OFFLINE_ROOM_POSITION_MS,
                    OFFLINE_DECLARED_DURATION_MS, "offline progress", ""))
            }
            instrumentation.runOnMainSync {
                activity.setContent {
                    MaterialTheme {
                        if (showPlayer.value) OfflinePlayerScreen(downloadId, currentGraph.videoDanmaku, progressStore = currentGraph.progress)
                    }
                }
                controllerFuture = MediaController.Builder(context,
                    SessionToken(context, ComponentName(context, PiliPlaybackService::class.java)))
                    .setApplicationLooper(Looper.getMainLooper()).buildAsync()
            }
            val player = checkNotNull(controllerFuture).get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            controller = player
            awaitOfflinePlaybackState(player, Player.STATE_READY)
            var pausedPosition = 0L
            instrumentation.runOnMainSync {
                assertEquals(downloadId, player.currentMediaItem?.mediaId)
                pausedPosition = player.currentPosition
                assertTrue("CID progress was not restored: $pausedPosition ms",
                    abs(pausedPosition - START_POSITION_MS) <= POSITION_TOLERANCE_MS)
            }

            preferences.edit().remove(cidKey).commit()
            // Cross two 5 s service ticks with a mounted, paused offline player.
            Thread.sleep(11_000)
            assertFalse("The offline service recreated cleared CID progress", preferences.contains(cidKey))
            assertEquals(OFFLINE_MIXED_POSITION_MS, preferences.getLong(mixedKey, -1))
            assertEquals(OFFLINE_ROOM_POSITION_MS, runBlocking { currentGraph.progress.read(OFFLINE_BVID, cid) } ?: -1)

            instrumentation.runOnMainSync { showPlayer.value = false }
            compose.waitUntil(TIMEOUT_SECONDS * 1000) { preferences.contains(cidKey) }
            val exitedPosition = preferences.getLong(cidKey, -1)
            assertTrue("Exiting the offline screen did not save its paused position",
                abs(exitedPosition - pausedPosition) <= POSITION_TOLERANCE_MS)

            instrumentation.runOnMainSync { showPlayer.value = true }
            awaitOfflinePlaybackState(player, Player.STATE_READY)
            instrumentation.runOnMainSync {
                player.seekTo(19_900)
                player.play()
            }
            awaitOfflinePlaybackState(player, Player.STATE_ENDED)
            assertEquals("Completion must wait for the screen's exit save", exitedPosition, preferences.getLong(cidKey, -1))
            instrumentation.runOnMainSync { showPlayer.value = false }
            compose.waitUntil(TIMEOUT_SECONDS * 1000) {
                preferences.getLong(cidKey, -1) == OFFLINE_DECLARED_DURATION_MS
            }
            // Declared duration deliberately differs from the WAV's 20 s decoder duration.
            assertEquals(OFFLINE_DECLARED_DURATION_MS, preferences.getLong(cidKey, -1))
            assertEquals(OFFLINE_MIXED_POSITION_MS, preferences.getLong(mixedKey, -1))
            assertEquals(OFFLINE_ROOM_POSITION_MS, runBlocking { currentGraph.progress.read(OFFLINE_BVID, cid) } ?: -1)

            instrumentation.runOnMainSync { showPlayer.value = true }
            awaitOfflinePlaybackState(player, Player.STATE_READY)
            instrumentation.runOnMainSync {
                assertTrue("Completed CID progress did not restart at zero: ${player.currentPosition} ms",
                    player.currentPosition <= POSITION_TOLERANCE_MS)
            }
            assertEquals(OFFLINE_DECLARED_DURATION_MS, preferences.getLong(cidKey, -1))

            // Isolate the reset stores but leave the real download installed.
            instrumentation.runOnMainSync { showPlayer.value = false }
            compose.waitForIdle()
            val fixture = "offline-reset-$downloadId"
            val resetFiles = File(context.cacheDir, fixture).apply { check(mkdir()) }
            val resetContext = object : ContextWrapper(context) {
                override fun getApplicationContext(): Context = this
                override fun getFilesDir(): File = resetFiles
                override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                    context.getSharedPreferences(fixture, mode)
            }
            try {
                val database = PiliDatabase.create(context, "$fixture.db")
                try {
                    OfflinePlaybackProgress.save(resetContext, cid, 4_000, OfflinePlaybackProgress.generation)
                    runBlocking { LocalHistoryRepository(database, currentGraph.sessions, currentGraph.settings).clearLocalData(resetContext) }
                    assertNull(OfflinePlaybackProgress.read(resetContext, cid))
                } finally {
                    database.close()
                }
                assertEquals(Download.STATE_COMPLETED, checkNotNull(checkNotNull(manager).downloadIndex.getDownload(downloadId)).state)
                instrumentation.runOnMainSync { showPlayer.value = true }
                awaitOfflinePlaybackState(player, Player.STATE_READY)
            } finally {
                context.deleteDatabase("$fixture.db")
                context.deleteSharedPreferences(fixture)
                resetFiles.deleteRecursively()
            }
        } finally {
            try {
                instrumentation.runOnMainSync { showPlayer.value = false }
                compose.waitForIdle()
            } finally {
                try {
                    instrumentation.runOnMainSync {
                        try {
                            controller?.clearMediaItems()
                        } finally {
                            controllerFuture?.let { MediaController.releaseFuture(it) }
                            context.stopService(Intent(context, PiliPlaybackService::class.java))
                            manager?.let { downloads ->
                                downloads.removeListener(downloadListener)
                                downloads.removeDownload(downloadId)
                                previousRequirements?.let(downloads::setRequirements)
                                if (downloadsWerePaused) downloads.pauseDownloads() else downloads.resumeDownloads()
                            }
                        }
                    }
                } finally {
                    graph?.let { runBlocking { it.history.delete(OFFLINE_BVID, cid) } }
                    preferences.edit().remove(cidKey).remove(mixedKey).commit()
                    wav.delete()
                }
            }
        }
    }

    private fun awaitOfflinePlaybackState(controller: MediaController, state: Int) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val reached = CountDownLatch(1)
        val listener = object : Player.Listener {
            fun checkState() {
                if (controller.playerError != null) reached.countDown()
                else if (controller.playbackState == state &&
                    (state != Player.STATE_READY || controller.playWhenReady)) {
                    if (state == Player.STATE_READY) controller.pause()
                    reached.countDown()
                }
            }
            override fun onEvents(player: Player, events: Player.Events) = checkState()
        }
        instrumentation.runOnMainSync { controller.addListener(listener); listener.checkState() }
        try {
            compose.waitUntil(TIMEOUT_SECONDS * 1000) { reached.count == 0L }
            instrumentation.runOnMainSync {
                assertNull("Offline cache playback failed", controller.playerError)
                assertEquals(state, controller.playbackState)
                if (state == Player.STATE_READY) assertFalse(controller.playWhenReady)
            }
        } finally {
            instrumentation.runOnMainSync { controller.removeListener(listener) }
        }
    }

    private fun writeSilentWav(file: File) {
        val pcmBytes = 20 * 8_000 * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + pcmBytes)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(8_000)
            putInt(16_000)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmBytes)
        }.array()
        file.outputStream().use { output ->
            output.write(header)
            output.write(ByteArray(pcmBytes))
        }
    }

    private companion object {
        const val TIMEOUT_SECONDS = 20L
        const val OFFLINE_BVID = "BV1offlineFixture"
        const val OFFLINE_DECLARED_DURATION_MS = 22_000L
        const val OFFLINE_ROOM_POSITION_MS = 8_000L
        const val OFFLINE_MIXED_POSITION_MS = 1_500L
        const val START_POSITION_MS = 12_000L
        const val POSITION_TOLERANCE_MS = 250L
    }
}
