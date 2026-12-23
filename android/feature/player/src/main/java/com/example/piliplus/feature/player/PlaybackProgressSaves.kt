package com.example.piliplus.feature.player

import android.content.Context
import java.util.IdentityHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/** Register snapshots immediately so final saves survive screen disposal and precede later reads. */
internal object PlaybackProgressSaves {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tails = IdentityHashMap<PlaybackProgressStore, Job>()

    fun save(context: Context, store: PlaybackProgressStore?, value: PlaybackPosition): Deferred<Unit>? {
        context.applicationContext.getSharedPreferences("playback-progress", Context.MODE_PRIVATE)
            .edit().putLong("${value.bvid}-${value.cid}", value.positionMs).apply()
        return store?.let { save(it, value) }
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
