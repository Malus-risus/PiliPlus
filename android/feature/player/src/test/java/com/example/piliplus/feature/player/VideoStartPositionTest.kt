package com.example.piliplus.feature.player

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoStartPositionTest {
    private val metadata = Json.parseToJsonElement("""
        {"cid":101,"pages":[{"page":3,"cid":303},{"page":1,"cid":101},{"page":2,"cid":202}]}
    """).jsonObject

    private fun entryPosition(startMs: Long?) = VideoStartPosition().apply {
        capture(startMs)
        bindTarget(202)
    }

    @Test fun explicitCidWinsOverAConflictingPartNumber() {
        assertEquals(999L, selectVideoCid(metadata, cid = 999, page = 2))
        assertEquals(202L, selectVideoCid(metadata, cid = -1, page = 2))
    }

    @Test fun partNumberUsesPageFieldInsteadOfArrayIndex() {
        assertEquals(202L, selectVideoCid(metadata, cid = 0, page = 2))
        assertEquals(303L, selectVideoCid(metadata, cid = 0, page = 3))
    }

    @Test fun missingOrInvalidPartRetainsDefaultAndEpisodeFallbacks() {
        listOf(null, 0, -1, 99).forEach { page ->
            assertEquals(101L, selectVideoCid(metadata, cid = 0, page = page))
        }
        assertEquals(303L, selectVideoCid(Json.parseToJsonElement("""
            {"pages":[{"page":3,"cid":303}]}
        """).jsonObject, cid = 0, page = null))
        assertEquals(44L, selectVideoCid(buildJsonObject {}, cid = 0, page = null, episodeCid = 44))
        assertEquals(0L, selectVideoCid(buildJsonObject {}, cid = 0, page = 2))
    }

    @Test fun explicitStartSurvivesRetryThenDoesNotResetQualityOrPartChanges() {
        val position = entryPosition(1250)
        assertEquals(1250L, position.resolve(202, 5500, 7000, 20000))
        // A failed playback attempt has not consumed the link, and another load cannot replace it.
        position.capture(9000)
        assertEquals(1250L, position.resolve(202, null, 7000, 20000))

        position.consumeIfConfigured(202, positionAccepted = true)
        position.capture(1250)
        assertEquals(7500L, position.resolve(202, 7500, 7000, 20000))
        assertEquals(7000L, position.resolve(303, null, 7000, 20000))
    }

    @Test fun explicitZeroIsHonoredAndNegativeStartFallsBackToHistory() {
        val zero = entryPosition(0)
        assertEquals(0L, zero.resolve(202, null, 7000, 20000))
        val negative = entryPosition(-1)
        assertEquals(7000L, negative.resolve(202, null, 7000, 20000))
    }

    @Test fun omittedStartPreservesCurrentThenServerResumeOrder() {
        val position = entryPosition(null)
        assertEquals(5000L, position.resolve(202, 5000, 7000, 20000))
        assertEquals(7000L, position.resolve(202, null, 7000, 20000))
        assertEquals(0L, position.resolve(202, null, 0, 20000))
    }

    @Test fun currentAndHistoricalPositionsInTheFinalSecondsAreKept() {
        val position = entryPosition(null)
        assertEquals(19000L, position.resolve(202, 19000, 7000, 20000))
        assertEquals(19000L, position.resolve(202, null, 19000, 20000))
        assertEquals(19999L, position.resolve(202, null, 19999, 20000))
    }

    @Test fun explicitStartNearEndIsKeptAndOutOfRangeStartIsClamped() {
        val nearEnd = entryPosition(19000)
        assertEquals(19000L, nearEnd.resolve(202, null, 7000, 20000))
        val beyondEnd = entryPosition(Long.MAX_VALUE)
        assertEquals(19999L, beyondEnd.resolve(202, null, 7000, 20000))
        assertEquals(Long.MAX_VALUE, beyondEnd.resolve(202, null, 7000, 0))
    }

    @Test fun invalidServerPositionsAreBoundedWithoutRestartingValidTailPositions() {
        val position = entryPosition(null)
        assertEquals(0L, position.resolve(202, null, -1, 20000))
        assertEquals(19999L, position.resolve(202, null, Long.MAX_VALUE, 20000))
    }

    @Test fun failedInitialMediaThenManualPartAndRetryNeverReuseAnotherCidsStart() {
        val position = entryPosition(1250)
        assertEquals(1250L, position.resolve(202, null, 7000, 20000))
        // Media construction failed before configuration; the original target remains pending.
        position.bindTarget(303)
        assertEquals(7000L, position.resolve(303, null, 7000, 20000))
        position.consumeIfConfigured(303, positionAccepted = true)
        position.capture(9000)
        assertEquals(7000L, position.resolve(303, null, 7000, 20000))
        assertEquals(1250L, position.resolve(202, null, 7000, 20000))
        position.consumeIfConfigured(202, positionAccepted = true)
        assertEquals(7000L, position.resolve(202, null, 7000, 20000))
    }
}
