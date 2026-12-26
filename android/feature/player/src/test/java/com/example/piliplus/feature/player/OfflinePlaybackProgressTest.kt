package com.example.piliplus.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OfflinePlaybackProgressTest {
    @Test fun singlePartResumesAndPersistsTheSamePosition() {
        val timeline = offlinePlaybackTimeline(1, emptyList(), 20000)
        assertEquals(PlaybackSeekPosition(0, 12500), offlineStartPosition(timeline, 12500, 0))
        assertEquals(PlaybackProgressSnapshot(12500, 20000), timeline.progressForPersistence(0, 12500))
    }

    @Test fun legacySinglePartCanPersistWithoutDeclaredDuration() {
        val timeline = offlinePlaybackTimeline(1, emptyList(), 0)
        assertEquals(PlaybackSeekPosition(0, 12500), offlineStartPosition(timeline, 12500, 0))
        assertEquals(PlaybackProgressSnapshot(12500, 0), timeline.progressForPersistence(0, 12500))
    }

    @Test fun segmentedDownloadsRestoreGlobalProgressInTheCorrectWindow() {
        val timeline = offlinePlaybackTimeline(3, listOf(10000, 6000, 4000), 0)
        val initial = offlineStartPosition(timeline, 12500, 0)
        assertEquals(PlaybackSeekPosition(1, 2500), initial)
        assertEquals(PlaybackProgressSnapshot(12500, 20000), timeline.progressForPersistence(initial.mediaItemIndex, initial.positionMs))
        assertEquals(PlaybackSeekPosition(1, 0), offlineStartPosition(timeline, 10000, 0))
    }

    @Test fun completedDownloadsUseTheOriginalFourHundredMillisecondBoundaryAndSavedZeroIsHonored() {
        val timeline = offlinePlaybackTimeline(3, listOf(10000, 6000, 4000), 20000)
        assertEquals(PlaybackSeekPosition(2, 999), offlineStartPosition(timeline, 16999, 0))
        assertEquals(PlaybackSeekPosition(2, 1000), offlineStartPosition(timeline, 17000, 2))
        assertEquals(PlaybackSeekPosition(2, 3599), offlineStartPosition(timeline, 19599, 2))
        assertEquals(PlaybackSeekPosition(0, 0), offlineStartPosition(timeline, 19600, 2))
        assertEquals(PlaybackSeekPosition(0, 0), offlineStartPosition(timeline, 0, 2))
    }

    @Test fun absentOrUnusableResumeFallsBackToTheSelectedPart() {
        val complete = offlinePlaybackTimeline(3, listOf(10000, 6000, 4000), 20000)
        val legacy = offlinePlaybackTimeline(3, emptyList(), 20000)
        assertEquals(PlaybackSeekPosition(2, 0), offlineStartPosition(complete, null, 2))
        assertEquals(PlaybackSeekPosition(1, 0), offlineStartPosition(legacy, 12500, 1))
    }

    @Test fun missingOrInvalidSegmentLengthsCannotOverwriteGlobalProgressEvenFromPartZero() {
        listOf(emptyList(), listOf(10000L), listOf(10000L, 0L, 4000L), listOf(10000L, -1L, 4000L)).forEach { lengths ->
            val timeline = offlinePlaybackTimeline(3, lengths, 20000)
            assertEquals(0L, timeline.durationMs)
            for (part in 0 until 3) assertNull(timeline.progressForPersistence(part, 2500))
        }
    }
}
