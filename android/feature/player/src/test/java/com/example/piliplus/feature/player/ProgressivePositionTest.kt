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

    @Test fun onlyNaturalEndOfTheLastKnownWindowStoresTheExactDuration() {
        val single = PlaybackTimeline(declaredDurationMs = 8000)
        for (position in listOf(7999L, 8000L, 8003L, 8009L)) {
            assertEquals(PlaybackProgressSnapshot(8000, 8000), single.progressForPersistence(0, position, ended = true))
        }
        assertEquals(PlaybackProgressSnapshot(7999, 8000), single.progressForPersistence(0, 7999))
        assertEquals(PlaybackProgressSnapshot(8003, 0), PlaybackTimeline().progressForPersistence(0, 8003, ended = true))
        val parts = source().playbackTimeline()
        assertEquals(PlaybackProgressSnapshot(10000, 20000), parts.progressForPersistence(0, 10000, ended = true))
        assertEquals(PlaybackProgressSnapshot(20000, 20000), parts.progressForPersistence(2, 4009, ended = true))
        assertNull(PlaybackTimeline(2).progressForPersistence(1, 4009, ended = true))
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
        val requested = entry.resolve(202, null, 7000, 20000)
        val seek = incomplete.seekPosition(requested)
        assertNull(seek)
        entry.consumeIfConfigured(202, positionAccepted = seek != null)
        assertEquals(12500L, entry.resolve(202, null, 7000, 20000))

        val completeSeek = source().seekPosition(entry.resolve(202, null, 7000, 20000))
        assertEquals(PlaybackSeekPosition(1, 2500), completeSeek)
        entry.consumeIfConfigured(202, positionAccepted = completeSeek != null)
        assertEquals(7000L, entry.resolve(202, null, 7000, 20000))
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
