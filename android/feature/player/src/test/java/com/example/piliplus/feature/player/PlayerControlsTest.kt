package com.example.piliplus.feature.player

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.*
import org.junit.Test

class PlayerControlsTest {
    @Test fun portraitHeaderShrinksBeforeTheListAndExpandsOnlyAfterItReachesTheTop() {
        val header = VideoHeaderScroll(100f)
        val drag = NestedScrollSource.UserInput
        assertEquals(Offset(0f, -100f), header.onPreScroll(Offset(24f, -130f), drag))
        assertEquals(Offset.Zero, header.onPreScroll(Offset(0f, 80f), drag))
        assertEquals(Offset(0f, 50f), header.onPostScroll(Offset(0f, 30f), Offset(0f, 50f), drag))
        assertEquals(50f, header.collapsed, 0f)
        header.expand()
        assertEquals(0f, header.collapsed, 0f)
        assertEquals(Offset.Zero, VideoHeaderScroll(0f).onPreScroll(Offset(0f, -30f), drag))
    }

    @Test fun portraitVideoHeightUsesMediaRatioAndViewportCap() {
        assertEquals(225f, portraitVideoHeight(400f, 800f, 16f / 9f), 0.01f)
        assertEquals(300f, portraitVideoHeight(400f, 800f, 4f / 3f), 0.01f)
        assertEquals(520f, portraitVideoHeight(400f, 800f, 9f / 16f), 0.01f)
    }

    @Test fun playbackOnlyExpandsAHeaderThatWouldOverlapTheContent() {
        val header = VideoHeaderScroll(300f)
        val drag = NestedScrollSource.UserInput
        header.onPreScroll(Offset(0f, -40f), drag)
        header.updateLimit(100f, shouldExpand = collapsedVideoOverlaps(300f, 200f, header.collapsed))
        assertEquals(40f, header.collapsed, 0f)
        header.updateLimit(300f, shouldExpand = false)
        assertEquals(40f, header.collapsed, 0f)
        header.onPreScroll(Offset(0f, -100f), drag)
        header.updateLimit(100f, shouldExpand = collapsedVideoOverlaps(300f, 200f, header.collapsed))
        assertEquals(0f, header.collapsed, 0f)
        assertFalse(collapsedVideoOverlaps(300f, 200f, 100.004f))
        assertTrue(collapsedVideoOverlaps(300f, 200f, 100.006f))
    }

    @Test fun mediaRatioChangeWhileFullscreenPreservesThePreviousHeaderOffset() {
        val header = VideoHeaderScroll(200f)
        header.onPreScroll(Offset(0f, -40f), NestedScrollSource.UserInput)
        header.updateRatio(4f / 3f, fullscreen = true)
        header.updateRatio(4f / 3f, fullscreen = false)
        assertEquals(40f, header.collapsed, 0f)
        header.updateRatio(9f / 16f, fullscreen = false)
        assertEquals(0f, header.collapsed, 0f)
    }

    @Test fun videoUsesHorizontalLayoutOnlyForEnabledWideWindows() {
        assertFalse(videoUsesHorizontalLayout(false, 900, 600))
        assertFalse(videoUsesHorizontalLayout(true, 599, 400))
        assertFalse(videoUsesHorizontalLayout(true, 600, 600))
        assertTrue(videoUsesHorizontalLayout(true, 600, 599))
    }

    @Test fun videoPanelWidthMatchesTheOriginalRatioAndWideWindowLimits() {
        assertEquals(350f, videoLeftPanelWidth(700f, 300f), 0.01f)
        assertEquals(432f, videoLeftPanelWidth(700f, 400f), 0.01f)
        assertEquals(490f, videoLeftPanelWidth(700f, 600f), 0.01f)
        assertEquals(360f, videoLeftPanelWidth(720f, 600f), 0.01f)
        assertEquals(575f, videoLeftPanelWidth(1000f, 400f), 0.01f)
    }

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
        assertNull(fullscreenOrientation(1, isVertical = false, 2f))
        assertNull(fullscreenOrientation(5, isVertical = false, 2f))
        assertNull(fullscreenExitOrientation(1))
        assertEquals(1, fullscreenExitOrientation(0))
        assertEquals(1, fullscreenOrientation(0, isVertical = true, 2f))
        assertEquals(0, fullscreenOrientation(0, isVertical = false, 2f))
    }
}
