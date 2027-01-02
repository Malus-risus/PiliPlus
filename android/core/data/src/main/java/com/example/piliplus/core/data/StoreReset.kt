package com.example.piliplus.core.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

/** Like GStorage.clear, finish all started clears even if the user leaves About. */
suspend fun clearIndependentStores(vararg clears: suspend () -> Unit): Unit = withContext(NonCancellable) {
    val failures = clears.map { clear ->
        async(start = CoroutineStart.UNDISPATCHED) {
            try {
                clear()
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failure
            }
        }
    }.awaitAll().filterNotNull()
    val first = failures.firstOrNull() ?: return@withContext
    for (failure in failures.drop(1)) if (failure !== first) first.addSuppressed(failure)
    throw first
}
