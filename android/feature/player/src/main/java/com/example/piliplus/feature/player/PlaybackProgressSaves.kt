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
    save: Deferred<Unit>?, sendHeartbeat: suspend () -> Unit,
) {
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

    fun sample(save: Deferred<Unit>?, heartbeat: suspend () -> Unit) {
        // The heartbeat clock stays on the player thread even after a pending pause.
        scope.launch(Dispatchers.Main.immediate, start = CoroutineStart.UNDISPATCHED) {
            try {
                persistPlaybackSample(save, heartbeat)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Progress is best effort. The next sample uses its own accounts.
            }
        }
    }

    fun save(
        store: PlaybackProgressStore, value: PlaybackPosition, bound: PlaybackProgressStore = store.bind(),
        pausedMs: Deferred<Long?>? = null,
    ): Deferred<Unit> = enqueue(store) {
        val settled = pausedMs?.await()
        bound.write(if (settled == null) value else value.copy(positionMs = settled))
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
