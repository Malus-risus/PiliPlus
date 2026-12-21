package com.example.piliplus

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
        const val START_POSITION_MS = 12_000L
        const val POSITION_TOLERANCE_MS = 250L
    }
}
