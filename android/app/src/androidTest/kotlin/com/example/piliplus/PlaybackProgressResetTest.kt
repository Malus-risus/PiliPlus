package com.example.piliplus

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.LegacyHiveMigrationCoordinator
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.OfflinePlaybackProgress
import com.example.piliplus.core.data.PiliDatabase
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackProgressResetTest {
    @Test fun fullResetClearsBothProgressStoresWithoutReplayingLegacyOrStaleWrites() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val graph = withTimeout(30_000) { application.graph.filterNotNull().first() }
        val fixture = "progress-reset-${UUID.randomUUID()}"
        val directory = File(application.cacheDir, fixture).apply { check(mkdir()) }
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = directory
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                application.getSharedPreferences("$fixture-$name", mode)
        }
        val database = PiliDatabase.create(application, "$fixture.db")
        try {
            val history = LocalHistoryRepository(database, graph.sessions, graph.settings)
            val migrator = LegacyHiveMigrationCoordinator(context, graph.settings, graph.sessions, history)
            val hive = File(directory, "hive").apply { check(mkdir()) }
            val source = File(hive, "watchprogress.hive").apply { writeBytes(watchProgressFrame()) }
            val marker = File(directory, "legacy-hive-v1.watchprogress")
            assertTrue(migrator.migrate().isEmpty())
            assertEquals(7_500L, OfflinePlaybackProgress.read(context, CID))
            assertTrue(marker.delete())
            OfflinePlaybackProgress.delete(context, CID)
            assertTrue(migrator.migrate().isEmpty())
            assertNull(OfflinePlaybackProgress.read(context, CID))
            val offlineGeneration = OfflinePlaybackProgress.generation
            OfflinePlaybackProgress.save(context, CID, 7_500, offlineGeneration)
            val queued = history.bindPlaybackProgress()
            queued.save(BVID, CID, 3_000, 60_000, "Video", "")
            assertEquals(3_000L, queued.read(BVID, CID)?.positionMs)

            val enteredPreferences = CountDownLatch(1)
            val resumeReset = CountDownLatch(1)
            val resetContext = object : ContextWrapper(context) {
                override fun getApplicationContext(): Context = this
                override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                    enteredPreferences.countDown()
                    check(resumeReset.await(10, TimeUnit.SECONDS))
                    return context.getSharedPreferences(name, mode)
                }
            }
            val reset = async(start = CoroutineStart.UNDISPATCHED) { history.clearLocalData(resetContext) }
            val waiting = try {
                assertTrue(enteredPreferences.await(10, TimeUnit.SECONDS))
                async(start = CoroutineStart.UNDISPATCHED) {
                    queued.save(BVID, CID, 4_000, 60_000, "Queued video", "")
                }.also { assertTrue(!it.isCompleted) }
            } finally {
                resumeReset.countDown()
            }
            reset.await()
            waiting.await()
            assertNull(OfflinePlaybackProgress.read(context, CID))
            assertNull(queued.read(BVID, CID))
            assertTrue(source.isFile)

            // Simulate a reset with a missing external completion marker and the original Hive file.
            assertTrue(marker.delete())
            assertTrue(migrator.migrate().isEmpty())
            queued.save(BVID, CID, 5_000, 60_000, "Video", "")
            OfflinePlaybackProgress.save(context, CID, 5_000, offlineGeneration)
            assertNull(OfflinePlaybackProgress.read(context, CID))
            assertNull(queued.read(BVID, CID))

            val fresh = history.bindPlaybackProgress()
            fresh.save(BVID, CID, 6_000, 60_000, "Video", "")
            OfflinePlaybackProgress.save(context, CID, 8_000, OfflinePlaybackProgress.generation)
            assertEquals(6_000L, fresh.read(BVID, CID)?.positionMs)
            assertEquals(8_000L, OfflinePlaybackProgress.read(context, CID))

            val unreadablePreferences = object : ContextWrapper(context) {
                override fun getApplicationContext(): Context = this
                override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                    throw IOException("Preferences are unavailable")
            }
            val failure = runCatching { history.clearLocalData(unreadablePreferences) }
            assertTrue(failure.exceptionOrNull() is IOException)
            fresh.save(BVID, CID, 9_000, 60_000, "Video", "")
            assertNull(fresh.read(BVID, CID))
            assertEquals(8_000L, OfflinePlaybackProgress.read(context, CID))
        } finally {
            database.close()
            application.deleteDatabase("$fixture.db")
            application.deleteSharedPreferences("$fixture-playback-progress")
            directory.deleteRecursively()
        }
    }

    private fun watchProgressFrame(): ByteArray {
        val frame = ByteBuffer.allocate(21).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(21).put(1).put(2).put('4'.code.toByte()).put('2'.code.toByte())
            .put(1).putDouble(7_500.0)
        val crc = CRC32().apply { update(frame.array(), 0, frame.position()) }
        return frame.putInt(crc.value.toInt()).array()
    }

    private companion object {
        const val BVID = "BV17x411w7KC"
        const val CID = 42L
    }
}
