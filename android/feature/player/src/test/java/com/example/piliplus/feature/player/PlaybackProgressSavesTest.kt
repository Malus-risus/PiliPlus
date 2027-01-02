package com.example.piliplus.feature.player

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackProgressSavesTest {
    private fun position(value: Long) = PlaybackPosition("BV17x411w7KC", 42, value, 60_000, "Video", "")

    private class FakeStore(
        initial: Long? = null,
        private val beforeWrite: suspend (PlaybackPosition) -> Unit = {},
    ) : PlaybackProgressStore {
        private var positionMs = initial
        val writes = mutableListOf<Long>()
        override suspend fun read(bvid: String, cid: Long): Long? = positionMs
        override suspend fun write(progress: PlaybackPosition) {
            beforeWrite(progress)
            writes += progress.positionMs
            positionMs = progress.positionMs
        }
    }

    private fun heartbeatRepository(server: MockWebServer, account: AtomicReference<String>): BiliRepository {
        val session = object : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession {
                val sampledAccount = account.get()
                return object : NetworkSession by AnonymousSession {
                    override fun bind(url: String): NetworkSession = this
                    override fun cookieHeader(url: String) = "SESSDATA=$sampledAccount"
                }
            }
        }
        return BiliRepository(BiliApiClient(session, baseUrl = server.url("/").toString()))
    }

    @Test fun heartbeatStartsWhileLocalSaveIsBlockedAndDoesNotMoveToTheNextAccount() = runTest {
        val releaseSave = CompletableDeferred<Unit>()
        val writing = CompletableDeferred<Unit>()
        val account = AtomicReference("A")
        val store = FakeStore { writing.complete(Unit); releaseSave.await() }
        MockWebServer().use { server ->
            server.start()
            repeat(2) { server.enqueue(MockResponse.Builder().body("""{"code":0,"data":{}}""").build()) }
            val repository = heartbeatRepository(server, account)
            val oldSample = async(start = CoroutineStart.UNDISPATCHED) {
                persistPlaybackSample(PlaybackProgressSaves.save(store, position(12_500))) {
                    repository.heartbeat("BV17x411w7KC", 42, 12)
                }
            }
            writing.await()
            try {
                val oldRequest = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "Heartbeat waited for the local save" }
                assertEquals(BiliEndpoints.heartBeat, oldRequest.url.encodedPath)
                assertEquals("SESSDATA=A", oldRequest.headers["Cookie"])
                assertFalse(oldSample.isCompleted)
                account.set("B")
            } finally { releaseSave.complete(Unit) }
            oldSample.await()
            persistPlaybackSample(PlaybackProgressSaves.save(store, position(15_000))) { repository.heartbeat("BV17x411w7KC", 42, 15) }
            assertEquals("SESSDATA=B", requireNotNull(server.takeRequest(5, TimeUnit.SECONDS)).headers["Cookie"])
            assertEquals(listOf(12_500L, 15_000L), store.writes)
        }
    }

    @Test fun exitBeforePauseSettlesUsesTheSameSecondAndOriginalAccountAsTheSave() = runTest {
        val store = FakeStore()
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body("""{"code":0}""").build())
            val account = AtomicReference("A")
            val repository = heartbeatRepository(server, account)
            val history = PlaybackHistory(store, repository)
            val pause = history.beginPause(1_990)
            val save = history.save(position(1_990), playing = false)
            val seconds = requireNotNull(history.heartbeatSeconds(PlaybackProgressSnapshot(1_960, 60_000)) { clock, progress ->
                clock.leave(progress.positionMs, progress.durationMs)
            })
            val exit = async(start = CoroutineStart.UNDISPATCHED) {
                persistPlaybackSample(save) { repository.heartbeat("BV17x411w7KC", 42, playedSeconds = seconds) }
            }
            account.set("B")
            pause.complete(2_010)
            exit.await()
            assertEquals(listOf(2_010L), store.writes)
            val request = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertTrue("played_time=2" in request.body!!.utf8().split('&'))
            assertEquals("SESSDATA=A", request.headers["Cookie"])
            assertEquals(null, seconds())
        }
    }

    @Test fun failedIdleSampleRetriesWithItsOriginalBindingUntilPlaybackOrSeek() = runTest {
        var fail = true
        val first = FakeStore {
            if (fail) throw IOException("Room unavailable")
        }
        var current = first
        val store = object : PlaybackProgressStore by first {
            override fun bind(): PlaybackProgressStore = current
        }
        val history = PlaybackHistory(store, null)
        val next = FakeStore()
        current = next
        val paused = position(2_500)
        val failure = runCatching { history.save(paused, playing = false)?.await() }
        assertTrue(failure.exceptionOrNull() is IOException)
        fail = false
        val reloaded = PlaybackHistory(store, null, history)
        repeat(2) { reloaded.save(paused, playing = false)?.await() }
        assertEquals(listOf(2_500L), first.writes)
        assertTrue(next.writes.isEmpty())
        val samePosition = PlaybackHistory(store, null, reloaded)
        samePosition.save(paused, playing = false)?.await()
        assertTrue(next.writes.isEmpty())
        samePosition.resumeSampling()
        samePosition.save(paused, playing = false)?.await()
        history.resumeSampling()
        history.save(position(5_000), playing = true)?.await()
        history.save(position(60_000), playing = false)?.await()
        history.save(position(60_000), playing = false)?.await()
        assertEquals(listOf(2_500L, 5_000L, 60_000L), next.writes)
    }

    @Test fun pauseReservesItsWriterAndQueuePositionBeforeThePlayerSettles() = runTest {
        val original = FakeStore()
        val replacement = FakeStore()
        var active = original
        val store = object : PlaybackProgressStore by original {
            override fun bind(): PlaybackProgressStore = active
        }
        val history = PlaybackHistory(store, null)
        history.resumeSampling()
        val paused = history.beginPause(1_520)
        val save = requireNotNull(history.save(position(1_520), playing = false))
        val read = async(start = CoroutineStart.UNDISPATCHED) { PlaybackProgressSaves.read(store, "BV17x411w7KC", 42) }
        active = replacement
        val next = PlaybackProgressSaves.save(store, position(500))
        assertFalse(save.isCompleted)
        assertFalse(read.isCompleted)
        paused.complete(1_564)
        next.await()
        assertEquals(1_564L, read.await())
        val reloaded = PlaybackHistory(store, null, history)
        assertEquals(1_564L, reloaded.pausedMs)
        reloaded.save(position(1_520), playing = false)?.await()
        assertEquals(listOf(1_564L), original.writes)
        assertEquals(listOf(500L), replacement.writes)
        reloaded.resumeSampling()
        assertEquals(null, reloaded.pausedMs)
        reloaded.save(position(700), playing = false)?.await()
        assertEquals(listOf(500L, 700L), replacement.writes)
    }

    @Test fun seekBeforePauseAcknowledgementKeepsTheOriginalSampleAndUnblocksTheNextSave() = runTest {
        val store = FakeStore()
        val history = PlaybackHistory(store, null)
        val pause = history.beginPause(1_520)
        history.save(position(1_520), playing = false)
        val exit = requireNotNull(history.heartbeatSeconds(PlaybackProgressSnapshot(2_010, 60_000)) { clock, progress ->
            clock.leave(progress.positionMs, progress.durationMs)
        })
        history.resumeSampling()
        assertFalse(pause.complete(1_564))
        assertEquals(1L, exit())
        requireNotNull(history.save(position(500), playing = false)).await()
        assertEquals(listOf(1_520L, 500L), store.writes)
    }

    @Test fun releaseBeforeAcknowledgementDoesNotTurnTheControllerEstimateIntoCompletion() = runTest {
        val store = FakeStore()
        val history = PlaybackHistory(store, null)
        val pause = history.beginPause(58_999)
        val save = requireNotNull(history.save(position(58_999), playing = false))
        val exit = requireNotNull(history.heartbeatSeconds(PlaybackProgressSnapshot(59_000, 60_000)) { clock, progress ->
            clock.leave(progress.positionMs, progress.durationMs)
        })
        pause.complete()
        save.await()
        assertEquals(listOf(58_999L), store.writes)
        assertEquals(58L, exit())
        assertEquals(58_999L, PlaybackHistory(store, null, history).pausedMs)
    }

    @Test fun immediateReadWaitsForTheSampledFinalSave() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val store = FakeStore(10_000) { started.complete(Unit); release.await() }
        val saved = PlaybackProgressSaves.save(store, position(12_500))
        started.await()
        val restored = async(start = CoroutineStart.UNDISPATCHED) {
            PlaybackProgressSaves.read(store, "BV17x411w7KC", 42)
        }
        try { assertFalse(restored.isCompleted) }
        finally { release.complete(Unit) }
        saved.await()
        assertEquals(12_500L, restored.await())
    }

    @Test fun queuedSaveAndReadKeepTheirAccountAfterSwitch() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val currentAccount = AtomicReference("A")
        val positions = ConcurrentHashMap(mapOf("A" to 10_000L, "B" to 40_000L))
        val writes = CopyOnWriteArrayList<Pair<String, Long>>()
        val store = object : PlaybackProgressStore {
            override fun bind(): PlaybackProgressStore {
                val accountId = currentAccount.get()
                return object : PlaybackProgressStore {
                    override suspend fun read(bvid: String, cid: Long): Long? = positions[accountId]
                    override suspend fun write(progress: PlaybackPosition) {
                        if (progress.positionMs == 11_000L) { started.complete(Unit); release.await() }
                        writes += accountId to progress.positionMs
                        positions[accountId] = progress.positionMs
                    }
                }
            }
            override suspend fun read(bvid: String, cid: Long): Long? = bind().read(bvid, cid)
            override suspend fun write(progress: PlaybackPosition) = bind().write(progress)
        }
        val first = PlaybackProgressSaves.save(store, position(11_000))
        started.await()
        val finalSave = PlaybackProgressSaves.save(store, position(12_500))
        val restoredA = async(start = CoroutineStart.UNDISPATCHED) {
            PlaybackProgressSaves.read(store, "BV17x411w7KC", 42)
        }
        currentAccount.set("B")
        val restoredB = async(start = CoroutineStart.UNDISPATCHED) {
            PlaybackProgressSaves.read(store, "BV17x411w7KC", 42)
        }
        try {
            assertFalse(finalSave.isCompleted)
            assertFalse(restoredA.isCompleted)
            assertFalse(restoredB.isCompleted)
        } finally { release.complete(Unit) }
        first.await(); finalSave.await()
        assertEquals(listOf("A" to 11_000L, "A" to 12_500L), writes)
        assertEquals(12_500L, restoredA.await())
        assertEquals(40_000L, restoredB.await())
    }

    @Test fun laterBackwardSeekWinsInSamplingOrder() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val store = FakeStore { progress ->
            if (progress.positionMs == 12_500L) { started.complete(Unit); release.await() }
        }
        val first = PlaybackProgressSaves.save(store, position(12_500))
        started.await()
        val second = PlaybackProgressSaves.save(store, position(2_500))
        try { assertFalse(second.isCompleted) }
        finally { release.complete(Unit) }
        first.await(); second.await()
        assertEquals(listOf(12_500L, 2_500L), store.writes)
        assertEquals(2_500L, PlaybackProgressSaves.read(store, "BV17x411w7KC", 42))
    }

    @Test fun blockedStoreDoesNotBlockAnotherStore() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val blocked = FakeStore { started.complete(Unit); release.await() }
        val first = PlaybackProgressSaves.save(blocked, position(12_500))
        started.await()
        try {
            val other = FakeStore()
            PlaybackProgressSaves.save(other, position(2_500)).await()
            assertEquals(2_500L, PlaybackProgressSaves.read(other, "BV17x411w7KC", 42))
            assertFalse(first.isCompleted)
        } finally { release.complete(Unit) }
        first.await()
    }

    @Test fun failedSaveDoesNotPreventAnAlreadyQueuedRetry() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val store = FakeStore { progress ->
            if (progress.positionMs == 12_500L) {
                started.complete(Unit); release.await()
                throw IOException("Failed save")
            }
        }
        val failed = PlaybackProgressSaves.save(store, position(12_500))
        started.await()
        val retry = PlaybackProgressSaves.save(store, position(2_500))
        try { assertFalse(retry.isCompleted) }
        finally { release.complete(Unit) }
        assertTrue(runCatching { failed.await() }.exceptionOrNull() is IOException)
        retry.await()
        assertEquals(listOf(2_500L), store.writes)
        assertEquals(2_500L, PlaybackProgressSaves.read(store, "BV17x411w7KC", 42))
    }
}
