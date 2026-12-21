package com.example.piliplus.feature.player

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProgressivePositionTest {
    private fun source(lengths: List<Long> = listOf(10000, 6000, 4000)) = PlaybackSource(
        bvid = "BV1fixture", cid = 202, title = "fixture", durationMs = 20000,
        video = emptyList(), audio = emptyList(),
        progressive = listOf("https://cdn.example/1.mp4", "https://cdn.example/2.mp4", "https://cdn.example/3.mp4"),
        progressiveDurationsMs = lengths,
    )

    @Test fun globalSeekCrossesSegmentBoundariesAndClampsAtTheLastSegment() {
        val media = source()
        assertEquals(PlaybackSeekPosition(0, 0), media.seekPosition(-1))
        assertEquals(PlaybackSeekPosition(0, 9999), media.seekPosition(9999))
        assertEquals(PlaybackSeekPosition(1, 0), media.seekPosition(10000))
        assertEquals(PlaybackSeekPosition(1, 2500), media.seekPosition(12500))
        assertEquals(PlaybackSeekPosition(2, 0), media.seekPosition(16000))
        assertEquals(PlaybackSeekPosition(2, 3999), media.seekPosition(Long.MAX_VALUE))
    }

    @Test fun currentWindowRestoresTheSameGlobalPositionWhenChangingQuality() {
        val media = source()
        listOf(0 to 9000L, 1 to 2000L, 2 to 500L).forEach { (index, position) ->
            val global = requireNotNull(media.globalPositionMs(index, position))
            assertEquals(PlaybackSeekPosition(index, position), media.seekPosition(global))
        }
        assertEquals(12000L, media.globalPositionMs(1, 2000))
        assertEquals(16500L, media.globalPositionMs(2, 500))
    }

    @Test fun secondSegmentUsesGlobalProgressAndCompleteDurationForHistoryAndHeartbeat() {
        val progress = requireNotNull(source().playbackTimeline().progressForPersistence(1, 2000))
        assertEquals(PlaybackProgressSnapshot(12000, 20000), progress)
        assertEquals(12L, progress.positionMs / 1000)
    }

    @Test fun unknownEarlierLengthDoesNotProduceAmbiguousPersistedProgress() {
        val timeline = source(listOf(0, 6000, 4000)).playbackTimeline()
        assertNull(timeline.globalPositionMs(1, 2000))
        assertNull(timeline.progressForPersistence(1, 2000))
    }

    @Test fun unknownCompleteDurationDoesNotPersistPartialMultiSegmentHistory() {
        val timeline = PlaybackTimeline(3, listOf(10000, 0, 4000))
        assertEquals(12000L, timeline.globalPositionMs(1, 2000))
        assertEquals(0L, timeline.durationMs)
        assertNull(timeline.progressForPersistence(1, 2000))
    }

    @Test fun unknownLengthsPermitKnownBoundariesButRejectAmbiguousSeeksAndHistory() {
        val media = source(listOf(10000, 0, 4000))
        assertEquals(PlaybackSeekPosition(1, 0), media.seekPosition(10000))
        assertNull(media.seekPosition(12500))
        assertEquals(12500L, media.globalPositionMs(1, 2500))
        assertNull(media.globalPositionMs(2, 500))
        assertNull(media.globalPositionMs(-1, 0))
        assertNull(media.globalPositionMs(3, 0))
        assertEquals(PlaybackSeekPosition(0, 0), source(emptyList()).seekPosition(0))
        assertNull(source(emptyList()).seekPosition(12500))
    }

    @Test fun missingLengthsKeepExplicitStartPendingUntilAReliableSeekIsConfigured() {
        val entry = VideoStartPosition().apply { capture(12500); bindTarget(202) }
        val incomplete = source(emptyList())
        val requested = entry.resolve(202, null, 5000, 7000, 20000)
        val seek = incomplete.seekPosition(requested)
        assertNull(seek)
        entry.consumeIfConfigured(202, positionAccepted = seek != null)
        assertEquals(12500L, entry.resolve(202, null, 5000, 7000, 20000))

        val completeSeek = source().seekPosition(entry.resolve(202, null, 5000, 7000, 20000))
        assertEquals(PlaybackSeekPosition(1, 2500), completeSeek)
        entry.consumeIfConfigured(202, positionAccepted = completeSeek != null)
        assertEquals(5000L, entry.resolve(202, null, 5000, 7000, 20000))
    }

    @Test fun filteredUrlsKeepTheirOwnLengthsInServerOrder() {
        val media = PlaybackSource.parse("BV1fixture", 202, "fixture", "", Json.parseToJsonElement("""
            {"durl":[
              {"url":"","length":999},
              {"url":"https://cdn.example/1.mp4","length":10000},
              {"url":"https://cdn.example/2.mp4","length":6000}
            ]}
        """).jsonObject, buildJsonObject {})
        assertEquals(listOf("https://cdn.example/1.mp4", "https://cdn.example/2.mp4"), media.progressive)
        assertEquals(listOf(10000L, 6000L), media.progressiveDurationsMs)
        assertEquals(16000L, media.durationMs)
        assertEquals(PlaybackSeekPosition(1, 2500), media.seekPosition(12500))
    }
}
