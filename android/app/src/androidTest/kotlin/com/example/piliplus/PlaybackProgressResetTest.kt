package com.example.piliplus

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.LegacyHiveMigrationCoordinator
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.OfflinePlaybackProgress
import com.example.piliplus.core.data.PiliDatabase
import com.example.piliplus.core.data.WatchHistory
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackProgressResetTest {
    @Test fun nativeArchiveSnapshotInvalidatesOldProgressWritesOnlyOnCommit() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val graph = withTimeout(30_000) { application.graph.filterNotNull().first() }
        val name = "archive-progress-${UUID.randomUUID()}.db"
        val roles = graph.sessions.roleAccounts.value
        val accountId = roles[AccountRole.HEARTBEAT]?.id ?: roles[AccountRole.MAIN]?.id ?: "guest"
        // Flutter ZIPs omit watch_history. Older native snapshots can contain it.
        val restored = WatchHistory(accountId, BVID, CID, "Restored video", "", 20_000, 60_000, 1)
        try {
            val database = PiliDatabase.create(application, name)
            try {
                val history = LocalHistoryRepository(database, graph.sessions, graph.settings)
                val old = history.bindPlaybackProgress()
                old.save(BVID, CID, 5_000, 60_000, "Video", "")
                assertEquals(5_000L, database.historyDao().progress(accountId, BVID, CID)?.positionMs)

                coroutineScope {
                    val snapshotWritten = CompletableDeferred<Unit>()
                    val allowCommit = CompletableDeferred<Unit>()
                    val operation = history.acceptOperation()
                    val restore = async {
                        history.replaceArchiveSnapshot(operation) { db ->
                            db.historyDao().clearAll()
                            db.historyDao().save(restored)
                            snapshotWritten.complete(Unit)
                            allowCommit.await()
                        }
                    }
                    val queuedWrite = try {
                        withTimeout(10_000) { snapshotWritten.await() }
                        async(start = CoroutineStart.UNDISPATCHED) {
                            old.save(BVID, CID, 40_000, 60_000, "Stale video", "")
                        }
                    } finally {
                        allowCommit.complete(Unit)
                    }
                    assertEquals(Unit, restore.await())
                    queuedWrite.await()
                }
                assertEquals(listOf(restored), database.historyDao().history(accountId).first())

                val fresh = history.bindPlaybackProgress()
                val failure = IOException("Interrupt native snapshot restore after writing")
                val failedRestore = runCatching {
                    history.replaceArchiveSnapshot<Unit>(history.acceptOperation()) { db ->
                        db.historyDao().clearAll()
                        db.historyDao().save(restored.copy(positionMs = 10_000))
                        throw failure
                    }
                }
                assertSame(failure, failedRestore.exceptionOrNull())
                assertEquals(listOf(restored), database.historyDao().history(accountId).first())
                fresh.save(BVID, CID, 25_000, 60_000, "Fresh video", "")
                assertEquals(25_000L, fresh.read(BVID, CID)?.positionMs)
            } finally {
                database.close()
            }
            val reopened = PiliDatabase.create(application, name)
            try {
                assertEquals(25_000L, reopened.historyDao().progress(accountId, BVID, CID)?.positionMs)
            } finally {
                reopened.close()
            }
        } finally {
            application.deleteDatabase(name)
        }
    }

    @Test fun oldProgressCompletionPreventsADeletedCidFromReturningAfterMarkerLoss() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val graph = withTimeout(30_000) { application.graph.filterNotNull().first() }
        val fixture = "progress-upgrade-${UUID.randomUUID()}"
        val directory = File(application.cacheDir, fixture).apply { check(mkdir()) }
        val context = progressContext(application, fixture, directory)
        val database = PiliDatabase.create(application, "$fixture.db")
        try {
            val history = LocalHistoryRepository(database, graph.sessions, graph.settings)
            val source = File(File(directory, "hive").apply { check(mkdir()) }, "watchprogress.hive")
            source.writeBytes(watchProgressFrame())
            val marker = File(directory, "legacy-hive-v1.watchprogress").apply { check(createNewFile()) }
            OfflinePlaybackProgress.save(context, CID, 9_000, OfflinePlaybackProgress.generation)
            assertTrue(LegacyHiveMigrationCoordinator(context, graph.settings, graph.sessions, history).migrate().isEmpty())
            assertEquals(9_000L, OfflinePlaybackProgress.read(context, CID))
            OfflinePlaybackProgress.delete(context, CID)
            assertTrue(marker.delete())
            val reopened = progressContext(application, fixture, directory)
            val migrator = LegacyHiveMigrationCoordinator(reopened, graph.settings, graph.sessions, history)
            assertTrue(migrator.migrate().isEmpty())
            assertNull(OfflinePlaybackProgress.read(reopened, CID))
            source.writeBytes(byteArrayOf(1, 2, 3))
            assertTrue(migrator.migrate().isEmpty())
            OfflinePlaybackProgress.save(reopened, CID, 2_000, OfflinePlaybackProgress.generation)
            assertEquals(2_000L, OfflinePlaybackProgress.read(reopened, CID))
        } finally {
            database.close()
            application.deleteDatabase("$fixture.db")
            application.deleteSharedPreferences("$fixture-playback-progress")
            directory.deleteRecursively()
        }
    }

    private fun progressContext(application: Context, fixture: String, directory: File): Context =
        object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = directory
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                application.getSharedPreferences("$fixture-$name", mode)
        }

    @Test fun twoQueuedResetsRetainOnlyOfflineSamplesFromTheLastConfirmation() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val fixture = "overlapping-progress-" + UUID.randomUUID()
        val directory = File(app.cacheDir, fixture).apply { check(mkdir()) }
        val context = progressContext(app, fixture, directory)
        try {
            val client = okhttp3.OkHttpClient.Builder().addInterceptor { throw IOException("Unexpected network request") }.build()
            withIsolatedAppGraph(client) { graph -> coroutineScope {
                val history = graph.history
                val entered = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                val archive = async {
                    history.withArchiveTransaction(history.acceptOperation()) {
                        entered.complete(Unit)
                        release.await()
                    }
                }
                val resets = try {
                    withTimeout(10_000) { entered.await() }
                    val first = async(start = CoroutineStart.UNDISPATCHED) { history.clearLocalData(context) }
                    val between = OfflinePlaybackProgress.generation
                    OfflinePlaybackProgress.save(context, CID, 2_000, between)
                    assertEquals(2_000L, OfflinePlaybackProgress.read(context, CID))
                    val second = async(start = CoroutineStart.UNDISPATCHED) { history.clearLocalData(context) }
                    assertNull(OfflinePlaybackProgress.read(context, CID))
                    OfflinePlaybackProgress.save(context, CID + 1, 6_000, OfflinePlaybackProgress.generation)
                    assertTrue(!first.isCompleted && !second.isCompleted)
                    listOf(first, second)
                } finally {
                    release.complete(Unit)
                }
                withTimeout(10_000) {
                    archive.await()
                    resets.forEach { it.await() }
                }
                assertNull(OfflinePlaybackProgress.read(context, CID))
                assertEquals(6_000L, OfflinePlaybackProgress.read(context, CID + 1))
            } }
        } finally {
            app.deleteSharedPreferences("$fixture-playback-progress")
            directory.deleteRecursively()
        }
    }

    @Test fun fullResetClearsBothProgressStoresWithoutReplayingLegacyOrStaleWrites() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PiliPlusApplication
        val graph = withTimeout(30_000) { application.graph.filterNotNull().first() }
        val fixture = "progress-reset-${UUID.randomUUID()}"
        val directory = File(application.cacheDir, fixture).apply { check(mkdir()) }
        val context = progressContext(application, fixture, directory)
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
            // The persisted receipt skipped the original file. Recreate the old marker for the reset case below.
            assertTrue(marker.createNewFile())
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
            val beforeFailure = OfflinePlaybackProgress.generation
            val failure = runCatching { history.clearLocalData(unreadablePreferences) }
            assertTrue(failure.exceptionOrNull() is IOException)
            fresh.save(BVID, CID, 9_000, 60_000, "Video", "")
            assertNull(fresh.read(BVID, CID))
            assertEquals(8_000L, OfflinePlaybackProgress.read(context, CID))
            OfflinePlaybackProgress.save(context, CID, 9_000, beforeFailure)
            assertEquals(9_000L, OfflinePlaybackProgress.read(context, CID))
        } finally {
            database.close()
            application.deleteDatabase("$fixture.db")
            application.deleteSharedPreferences("$fixture-playback-progress")
            directory.deleteRecursively()
        }
    }

    private companion object {
        const val BVID = "BV17x411w7KC"
        const val CID = 42L
    }
}

internal fun watchProgressFrame(): ByteArray {
    val frame = ByteBuffer.allocate(21).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(21).put(1).put(2).put('4'.code.toByte()).put('2'.code.toByte())
        .put(1).putDouble(7_500.0)
    val crc = CRC32().apply { update(frame.array(), 0, frame.position()) }
    return frame.putInt(crc.value.toInt()).array()
}
