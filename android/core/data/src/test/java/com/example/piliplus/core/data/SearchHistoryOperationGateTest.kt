package com.example.piliplus.core.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHistoryOperationGateTest {
    @Test fun lateReplacementCannotOverwriteNewerCommittedEdit() = runBlocking {
        val gate = SearchHistoryOperationGate()
        val olderImport = gate.accept()
        val newerEdit = gate.accept()
        assertTrue(gate.write(newerEdit) { true })
        assertFalse(gate.write(olderImport, replaces = true) { error("stale replacement ran") })

        val olderEdit = gate.accept()
        assertTrue(gate.write(gate.accept(), replaces = true) { true })
        assertFalse(gate.write(olderEdit) { error("stale edit ran") })
        assertTrue(gate.write(gate.accept()) { true })
    }

    @Test fun discardedCancelledFailedAndUnchangedOperationsDoNotBlockReplacement() = runBlocking {
        val gate = SearchHistoryOperationGate()
        val validImport = gate.accept()
        gate.accept() // Preview dismissed or parsing failed before writing.
        val entered = CompletableDeferred<Unit>()
        val cancelled = async {
            gate.write(gate.accept()) {
                entered.complete(Unit)
                CompletableDeferred<Boolean>().await()
            }
        }
        entered.await()
        cancelled.cancelAndJoin()
        assertTrue(gate.write(gate.accept()) { false })
        assertTrue(runCatching { gate.write(gate.accept()) { error("write rolled back") } }.isFailure)
        assertTrue(gate.write(validImport, replaces = true) { true })
    }

    @Test fun failedResetDoesNotInvalidateAnAcceptedReplacement() = runBlocking {
        val gate = SearchHistoryOperationGate()
        val beforeReset = gate.accept()
        assertTrue(runCatching { gate.reset { error("reset rolled back") } }.isFailure)
        assertTrue(gate.write(beforeReset, replaces = true) { true })
    }

    @Test fun secondResetQueuedBehindFirstUsesItsOwnConfirmationBoundary() = runBlocking {
        val gate = SearchHistoryOperationGate()
        val release = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val first = async(start = CoroutineStart.UNDISPATCHED) { gate.reset { release.await() } }
        val between = gate.accept()
        val second = async(start = CoroutineStart.UNDISPATCHED) { gate.reset { order += "reset" } }
        val after = gate.accept()
        val write = async(start = CoroutineStart.UNDISPATCHED) {
            gate.write(after) { order += "write"; true }
        }
        release.complete(Unit)
        first.await()
        second.await()
        assertTrue(write.await())
        assertEquals(listOf("reset", "write"), order)
        assertEquals(null, gate.run(between) { "stale" })
        assertEquals("fresh", gate.run(after) { "fresh" })
    }

    @Test fun postResetOperationWaitsUntilResetMutationIsFinished() = runBlocking {
        val gate = SearchHistoryOperationGate()
        val beforeReset = gate.accept()
        val oldEntered = CompletableDeferred<Unit>()
        val releaseOld = CompletableDeferred<Unit>()
        val oldWrite = async { gate.run(beforeReset) { oldEntered.complete(Unit); releaseOld.await() } }
        oldEntered.await()

        val resetEntered = CompletableDeferred<Unit>()
        val releaseReset = CompletableDeferred<Unit>()
        val reset = async { gate.reset { resetEntered.complete(Unit); releaseReset.await() } }
        yield() // Queue the reset behind the in-flight operation.
        val afterReset = gate.accept()
        var newWriteRan = false
        val newWrite = async { gate.run(afterReset) { newWriteRan = true } }

        releaseOld.complete(Unit)
        resetEntered.await()
        assertFalse(newWriteRan)
        releaseReset.complete(Unit)
        oldWrite.await()
        reset.await()
        newWrite.await()
        assertTrue(newWriteRan)
    }

    @Test fun queuedPreResetWriteIsRejectedAfterResetCompletes() = runBlocking {
        val gate = SearchHistoryOperationGate()
        val inFlightTicket = gate.accept()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val inFlight = async {
            gate.run(inFlightTicket) {
                entered.complete(Unit)
                release.await()
            }
        }
        entered.await()

        // This operation is accepted before reset but does not reach the serialized owner until later.
        val staleTicket = gate.accept()
        val resetFinished = CompletableDeferred<Unit>()
        val reset = async { gate.reset { resetFinished.complete(Unit) } }
        yield()
        var staleWriteRan = false
        val staleWrite = async { gate.run(staleTicket) { staleWriteRan = true } }

        release.complete(Unit)
        inFlight.await()
        reset.await()
        staleWrite.await()

        assertTrue(resetFinished.isCompleted)
        assertFalse(staleWriteRan)
        assertEquals(null, staleWrite.await())
    }

    @Test fun legacyImportRecordsRetainDuplicatesAndTheirInputOrder() {
        val records = legacySearchRecords(listOf("same", "middle", "same", "last"), before = 100L)

        assertEquals(listOf("same", "middle", "same", "last"), records.map { it.term })
        assertEquals(listOf(99L, 98L, 97L, 96L), records.map { it.searchedAt })
        assertEquals(listOf("same", "middle", "same", "last"), searchRecords(records.map { it.term }, 200L).map { it.term })
    }
}
