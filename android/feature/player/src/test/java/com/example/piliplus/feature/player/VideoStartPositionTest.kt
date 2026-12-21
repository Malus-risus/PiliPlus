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
        val position = VideoStartPosition()
        position.capture(1250)
        assertEquals(1250L, position.resolve(5500, 6000, 7000, 20000))
        // A failed playback attempt has not consumed the link, and another load cannot replace it.
        position.capture(9000)
        assertEquals(1250L, position.resolve(null, 6000, 7000, 20000))

        position.consume()
        position.capture(1250)
        assertEquals(7500L, position.resolve(7500, 6000, 7000, 20000))
        assertEquals(4000L, position.resolve(null, 4000, 7000, 20000))
    }

    @Test fun explicitZeroIsHonoredAndNegativeStartFallsBackToHistory() {
        val zero = VideoStartPosition().apply { capture(0) }
        assertEquals(0L, zero.resolve(null, 6000, 7000, 20000))
        val negative = VideoStartPosition().apply { capture(-1) }
        assertEquals(6000L, negative.resolve(null, 6000, 7000, 20000))
    }

    @Test fun omittedStartPreservesCurrentLocalThenServerResumeOrder() {
        val position = VideoStartPosition().apply { capture(null) }
        assertEquals(5000L, position.resolve(5000, 6000, 7000, 20000))
        assertEquals(6000L, position.resolve(null, 6000, 7000, 20000))
        assertEquals(7000L, position.resolve(null, null, 7000, 20000))
        assertEquals(0L, position.resolve(null, 19000, 7000, 20000))
    }

    @Test fun explicitStartNearEndIsKeptAndOutOfRangeStartIsClamped() {
        val nearEnd = VideoStartPosition().apply { capture(19000) }
        assertEquals(19000L, nearEnd.resolve(null, 5000, 7000, 20000))
        val beyondEnd = VideoStartPosition().apply { capture(Long.MAX_VALUE) }
        assertEquals(19999L, beyondEnd.resolve(null, 5000, 7000, 20000))
        assertEquals(Long.MAX_VALUE, beyondEnd.resolve(null, 5000, 7000, 0))
    }
}
