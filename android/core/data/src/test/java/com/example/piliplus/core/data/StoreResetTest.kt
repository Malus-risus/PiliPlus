package com.example.piliplus.core.data

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StoreResetTest {
    @Test fun acceptedResetStartsItsLocalClearBeforeReturningToTheCaller() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val reset = async(start = CoroutineStart.UNDISPATCHED) {
            clearIndependentStores({
                started.complete(Unit)
                release.await()
            })
        }
        try {
            assertTrue(started.isCompleted)
            assertFalse(reset.isCompleted)
        } finally {
            release.complete(Unit)
        }
        reset.await()
    }

    @Test fun leavingAboutDoesNotInterruptAnAcceptedReset() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var committed = false
        val reset = async {
            clearIndependentStores({
                started.complete(Unit)
                withTimeout(10_000) { release.await() }
                committed = true
            })
        }
        withTimeout(5_000) { started.await() }
        reset.cancel()
        release.complete(Unit)
        reset.join()
        assertTrue(committed)
    }

    @Test fun independentCommitsFinishBeforeReportingEachFailedStore() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val room = IOException("Room")
        val accounts = IOException("Accounts")
        var cleared = false
        val reset = async {
            runCatching {
                clearIndependentStores(
                    { throw room },
                    {
                        entered.complete(Unit)
                        withTimeout(10_000) { release.await() }
                        cleared = true
                    },
                    { throw accounts },
                )
            }.exceptionOrNull()
        }
        withTimeout(5_000) { entered.await() }
        assertFalse(reset.isCompleted)
        release.complete(Unit)
        // Coroutine stack-trace recovery can copy the exception and retain the original as its cause.
        val reported = reset.await()
        assertTrue(reported is IOException && (reported === room || reported.cause === room))
        assertTrue(cleared)
        assertSame(accounts, room.suppressed.single())
        clearIndependentStores({ cleared = false })
        assertFalse(cleared)
    }
}
