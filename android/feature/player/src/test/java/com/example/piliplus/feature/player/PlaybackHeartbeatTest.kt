package com.example.piliplus.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackHeartbeatTest {
    @Test fun elapsedPlaybackAndResumeUseDifferentThresholds() {
        val clock = PlaybackHeartbeat()
        assertNull(clock.playing(0, resumed = true))
        assertNull(clock.playing(4_999))
        assertEquals(5L, clock.playing(5_000))
        assertNull(clock.playing(6_999, resumed = true))
        assertEquals(7L, clock.playing(7_800, resumed = true))
        assertNull(clock.playing(11_999))
        assertEquals(12L, clock.playing(12_000))
    }

    @Test fun seekRebasesBothDirectionsAndWindowsUseGlobalProgress() {
        val clock = PlaybackHeartbeat()
        val timeline = PlaybackTimeline(2, listOf(6_000L, 60_000L))
        clock.seek(48_000)
        assertNull(clock.playing(48_000, resumed = true))
        assertEquals(53L, clock.playing(53_000))
        clock.seek(2_000)
        assertNull(clock.playing(5_999))
        assertEquals(7L, clock.playing(requireNotNull(timeline.globalPositionMs(1, 1_000))))
        assertEquals(7L, clock.leave(7_100, timeline.durationMs))
    }

    @Test fun manualExitKeepsShortProgressAndOnlyMarksTheLastSecondComplete() {
        assertNull(PlaybackHeartbeat().leave(999, 20_000))
        assertEquals(2L, PlaybackHeartbeat().leave(2_500, 0))
        assertEquals(18L, PlaybackHeartbeat().leave(18_999, 20_000))
        assertEquals(-1L, PlaybackHeartbeat().leave(19_000, 20_000))
        assertEquals(21L, PlaybackHeartbeat().leave(21_001, 20_000))
        val clock = PlaybackHeartbeat()
        assertEquals(3L, clock.leave(3_500, 20_000))
        assertNull(clock.leave(3_500, 20_000))
        assertNull(clock.complete())
    }

    @Test fun backgroundPlaybackContinuesAfterThePageIsCovered() {
        val clock = PlaybackHeartbeat()
        assertEquals(3L, clock.leave(3_500, 20_000, continuePlaying = true))
        assertEquals(5L, clock.playing(5_000))
        assertEquals(-1L, clock.complete())
    }

    @Test fun failedPartSwitchOnlyReopensTheClockWhenTheOriginalMediaResumes() {
        val clock = PlaybackHeartbeat()
        assertEquals(3L, clock.leave(3_200, 20_000))
        assertNull(clock.leave(3_200, 20_000))
        assertNull(clock.playing(5_000))
        assertEquals(3L, clock.playing(3_200, resumed = true))
        assertEquals(8L, clock.playing(8_000))
        assertEquals(9L, clock.leave(9_200, 20_000))
        assertNull(clock.playing(9_200, resumed = true))
        assertEquals(-1L, clock.complete())
        assertNull(clock.complete())
    }

    @Test fun lastSecondExitDoesNotDuplicateCompletionOnResume() {
        val clock = PlaybackHeartbeat()
        assertEquals(-1L, clock.leave(19_200, 20_000))
        assertNull(clock.playing(19_200, resumed = true))
        assertNull(clock.complete())
    }

    @Test fun naturalCompletionReportsOnceUntilReplay() {
        val clock = PlaybackHeartbeat()
        assertEquals(-1L, clock.complete())
        assertNull(clock.complete())
        assertNull(clock.leave(20_000, 20_000))
        clock.seek(0)
        assertEquals(5L, clock.playing(5_000))
        assertEquals(-1L, clock.complete())
    }
}
