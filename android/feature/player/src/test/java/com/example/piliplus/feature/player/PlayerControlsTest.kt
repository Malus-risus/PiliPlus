package com.example.piliplus.feature.player

import org.junit.Assert.*
import org.junit.Test

class PlayerControlsTest {
    @Test fun doubleTapKeepsTheOriginalQuarterScreenZones() {
        assertEquals(DoubleTapAction.BACKWARD, doubleTapAction(0.24f, false, false, true))
        assertEquals(DoubleTapAction.TOGGLE, doubleTapAction(0.25f, false, false, true))
        assertEquals(DoubleTapAction.FORWARD, doubleTapAction(0.75f, false, false, true))
        assertEquals(DoubleTapAction.TOGGLE, doubleTapAction(0.1f, false, false, false))
        assertEquals(DoubleTapAction.NONE, doubleTapAction(0.9f, true, false, true))
        assertEquals(DoubleTapAction.NONE, doubleTapAction(0.9f, false, true, true))
    }

    @Test fun seekUsesEitherSecondsOrTheConfiguredPercentageAndBoundsBothEnds() {
        assertEquals(50_000L, horizontalSeekPosition(5000, 50f, 100f, 100_000))
        assertEquals(15_000L, horizontalSeekPosition(5000, 50f, 100f, 100_000, true, 20))
        assertEquals(0L, horizontalSeekPosition(5000, -100f, 100f, 100_000))
        assertEquals(100_000L, horizontalSeekPosition(90_000, 100f, 100f, 100_000))
        assertEquals(5000L, horizontalSeekPosition(5000, Float.NaN, 100f, 100_000))
        assertEquals(5000L, horizontalSeekPosition(5000, 50f, 0f, 100_000))
        assertTrue(cancelsHorizontalSeek(10f, 10f, 100f, 100f))
        assertFalse(cancelsHorizontalSeek(50f, 10f, 100f, 100f))
    }

    @Test fun repeatAppliesToTheWholePageAndNeverInventsAnIndex() {
        assertEquals(PlaybackCompletion(), playbackCompletion(0, 0, 3, true))
        assertEquals(PlaybackCompletion(index = 1), playbackCompletion(1, 0, 3, false))
        assertEquals(PlaybackCompletion(), playbackCompletion(1, 2, 3, false))
        assertEquals(PlaybackCompletion(replay = true), playbackCompletion(2, 1, 3, false))
        assertEquals(PlaybackCompletion(index = 0), playbackCompletion(3, 2, 3, false))
        assertEquals(PlaybackCompletion(replay = true), playbackCompletion(3, 0, 1, false))
        assertEquals(PlaybackCompletion(related = true), playbackCompletion(4, 2, 3, true))
        assertEquals(PlaybackCompletion(), playbackCompletion(4, 2, 3, false))
        assertEquals(PlaybackCompletion(), playbackCompletion(3, -1, 3, false))
        assertEquals(PlaybackCompletion(), playbackCompletion(3, 0, 0, false))
        assertNull(adjacentPlaybackIndex(0, 3, -1, false))
        assertEquals(2, adjacentPlaybackIndex(0, 3, -1, true))
    }

    @Test fun lifecycleOnlyResumesPlaybackItPausedItself() {
        val lifecycle = BackgroundPlayback()
        assertFalse(lifecycle.stop(false, false, false, true))
        assertFalse(lifecycle.start(true))
        assertFalse(lifecycle.stop(true, true, false, true))
        assertFalse(lifecycle.stop(true, false, true, true))
        assertFalse(lifecycle.stop(true, false, false, false))
        assertTrue(lifecycle.stop(true, false, false, true))
        assertTrue(lifecycle.start(true))
        assertFalse(lifecycle.start(true))
        assertTrue(lifecycle.stop(true, false, false, true))
        assertFalse(lifecycle.start(false))
        assertFalse(lifecycle.start(true))
    }

    @Test fun gesturesRespectTheLockAndConfiguredFullscreenDirection() {
        val preferences = PlayerPreferences(longPressSpeed = 3f)
        assertEquals(3f, longPressPlaybackSpeed(1f, true, false, false, preferences))
        assertEquals(3f, longPressPlaybackSpeed(1.5f, true, false, false, preferences.copy(autoLongPressSpeed = true)))
        assertNull(longPressPlaybackSpeed(1f, true, true, false, preferences))
        assertNull(longPressPlaybackSpeed(1f, true, false, true, preferences))
        assertEquals(true, gestureFullscreen(-3f, false))
        assertEquals(false, gestureFullscreen(-3f, true))
        assertNull(gestureFullscreen(2f, false))
        assertNull(fullscreenOrientation(1, 1920, 1080, 2f))
        assertNull(fullscreenOrientation(5, 1920, 1080, 2f))
        assertNull(fullscreenExitOrientation(1))
        assertEquals(1, fullscreenExitOrientation(0))
        assertEquals(1, fullscreenOrientation(0, 1080, 1920, 2f))
        assertEquals(0, fullscreenOrientation(0, 1920, 1080, 2f))
    }
}
