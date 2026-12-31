package com.example.piliplus.feature.player

import java.util.IdentityHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

internal suspend fun persistPlaybackSample(
    store: PlaybackProgressStore?, position: PlaybackPosition, sendHeartbeat: suspend () -> Unit,
) {
    val save = store?.let { PlaybackProgressSaves.save(it, position) }
    // Bind the heartbeat before a slow local write can move this sample to a different account.
    val heartbeatFailure = try {
        sendHeartbeat()
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        failure
    }
    save?.await()
    if (heartbeatFailure != null) throw heartbeatFailure
}

/** Register snapshots immediately so final saves survive screen disposal and precede later reads. */
internal object PlaybackProgressSaves {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tails = IdentityHashMap<PlaybackProgressStore, Job>()

    fun sample(store: PlaybackProgressStore?, value: PlaybackPosition, heartbeat: suspend () -> Unit) {
        // Capture both owners on the player thread. A slow request must not delay the next sample.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                persistPlaybackSample(store, value, heartbeat)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Progress is best effort. The next sample uses its own accounts.
            }
        }
    }

    fun save(store: PlaybackProgressStore, value: PlaybackPosition): Deferred<Unit> {
        val bound = store.bind()
        return enqueue(store) { bound.write(value) }
    }

    suspend fun write(store: PlaybackProgressStore, value: PlaybackPosition) {
        save(store, value).await()
    }

    suspend fun read(store: PlaybackProgressStore, bvid: String, cid: Long): Long? {
        val bound = store.bind()
        return enqueue(store) { bound.read(bvid, cid) }.await()
    }

    private fun <T> enqueue(store: PlaybackProgressStore, operation: suspend () -> T): Deferred<T> = synchronized(tails) {
        val previous = tails[store]
        val pending = scope.async(start = CoroutineStart.LAZY) {
            previous?.join()
            operation()
        }
        tails[store] = pending
        pending.invokeOnCompletion {
            synchronized(tails) { if (tails[store] === pending) tails.remove(store) }
        }
        pending.start()
        pending
    }
}
