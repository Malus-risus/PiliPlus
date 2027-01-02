package com.example.piliplus.feature.browse

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowseScrollToTopTest {
    private class Target(
        var position: BrowseScrollPosition = BrowseScrollPosition(2000f, 1000, false),
    ) {
        val starts = mutableListOf<Pair<Float, Long>>()
        val completions = mutableListOf<Long>()
        val cancellations = mutableListOf<Long>()
        val refreshes = mutableListOf<Long>()
        var jumps = 0
    }

    private fun TestScope.collect(actions: MutableSharedFlow<BrowseScrollAction>, target: Target) =
        backgroundScope.launch {
            collectBrowseScrollActions(
                actions,
                position = { target.position },
                jumpToTop = {
                    target.jumps++
                    target.position = target.position.copy(pixels = 0f, atTop = true)
                },
                animateToTop = { pixels, spec ->
                    target.starts += pixels to testScheduler.currentTime
                    try {
                        delay(spec.durationMillis.toLong())
                        target.completions += testScheduler.currentTime
                        target.position = target.position.copy(pixels = 0f, atTop = true)
                    } catch (cancelled: CancellationException) {
                        target.cancellations += testScheduler.currentTime
                        throw cancelled
                    }
                },
                refresh = { target.refreshes += testScheduler.currentTime },
                clockMillis = { testScheduler.currentTime },
            )
        }

    @Test fun thresholdIncludesExactlySevenViewportsAndUsesAbsolutePixels() {
        assertFalse(browseShouldJumpToTop(6999.5f, 1000))
        assertTrue(browseShouldJumpToTop(7000f, 1000))
        assertTrue(browseShouldJumpToTop(7000.5f, 1000))
        assertTrue(browseShouldJumpToTop(-7000f, 1000))
        assertFalse(browseShouldJumpToTop(0f, 1000))
        assertFalse(browseShouldJumpToTop(7000f, 0))
        assertFalse(browseShouldJumpToTop(7000f, -1))
        assertTrue(browseShouldJumpToTop(30_000_000_000f, Int.MAX_VALUE))
    }

    @Test fun timingAndCurveAreExactlyFlutterEaseInOutForFiveHundredMilliseconds() {
        assertEquals(500, BROWSE_SCROLL_TOP_DURATION_MS)
        assertEquals(500, browseScrollTopSpec.durationMillis)
        assertEquals(0, browseScrollTopSpec.delay)
        assertEquals(0f, browseScrollTopEasing.transform(0f), .00001f)
        assertEquals(.129162f, browseScrollTopEasing.transform(.25f), .0001f)
        assertEquals(.5f, browseScrollTopEasing.transform(.5f), .0001f)
        assertEquals(.870838f, browseScrollTopEasing.transform(.75f), .0001f)
        assertEquals(1f, browseScrollTopEasing.transform(1f), .00001f)
        assertEquals(browseScrollTopEasing, browseScrollTopSpec.easing)
    }

    @Test fun shortScrollFinishesAtFiveHundredMillisecondsAndNotEarlier() = runTest {
        val actions = MutableSharedFlow<BrowseScrollAction>()
        val target = Target()
        collect(actions, target)
        runCurrent()
        actions.emit(BrowseScrollAction.SCROLL_TO_TOP)
        runCurrent()
        assertEquals(listOf(2000f to 0L), target.starts)
        advanceTimeBy(499)
        runCurrent()
        assertTrue(target.completions.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(500L), target.completions)
        assertEquals(0, target.jumps)
    }

    @Test fun thresholdScrollJumpsImmediatelyWithoutStartingAnAnimation() = runTest {
        val actions = MutableSharedFlow<BrowseScrollAction>()
        val target = Target(BrowseScrollPosition(7000f, 1000, false))
        collect(actions, target)
        runCurrent()
        actions.emit(BrowseScrollAction.SCROLL_TO_TOP)
        runCurrent()
        assertEquals(1, target.jumps)
        assertTrue(target.starts.isEmpty())
        assertEquals(0L, testScheduler.currentTime)
        assertTrue(target.position.atTop)
    }

    @Test fun repeatedScrollCancelsImmediatelyAndStartsANewFiveHundredMillisecondAnimation() = runTest {
        val actions = MutableSharedFlow<BrowseScrollAction>()
        val target = Target()
        collect(actions, target)
        runCurrent()
        actions.emit(BrowseScrollAction.SCROLL_TO_TOP)
        runCurrent()
        advanceTimeBy(250)
        target.position = target.position.copy(pixels = 1000f)
        actions.emit(BrowseScrollAction.SCROLL_TO_TOP)
        runCurrent()
        assertEquals(listOf(250L), target.cancellations)
        assertEquals(listOf(2000f to 0L, 1000f to 250L), target.starts)
        advanceTimeBy(499)
        runCurrent()
        assertTrue(target.completions.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(750L), target.completions)
    }

    @Test fun immediateRefreshOverridesTheInFlightScrollAtItsCurrentPosition() = runTest {
        val actions = MutableSharedFlow<BrowseScrollAction>()
        val target = Target()
        collect(actions, target)
        runCurrent()
        actions.emit(BrowseScrollAction.TOP_OR_REFRESH)
        runCurrent()
        advanceTimeBy(100)
        actions.emit(BrowseScrollAction.REFRESH)
        runCurrent()
        assertEquals(listOf(100L), target.cancellations)
        assertEquals(listOf(100L), target.refreshes)
        assertEquals(2000f, target.position.pixels, 0f)
        assertEquals(0, target.jumps)
        advanceTimeBy(1000)
        runCurrent()
        assertTrue(target.completions.isEmpty())
    }

    @Test fun aLongDistanceRepeatCancelsTheAnimationAndJumpsWithoutWaiting() = runTest {
        val actions = MutableSharedFlow<BrowseScrollAction>()
        val target = Target()
        collect(actions, target)
        runCurrent()
        actions.emit(BrowseScrollAction.SCROLL_TO_TOP)
        runCurrent()
        advanceTimeBy(20)
        target.position = target.position.copy(pixels = 7000f)
        actions.emit(BrowseScrollAction.SCROLL_TO_TOP)
        runCurrent()
        assertEquals(listOf(20L), target.cancellations)
        assertEquals(1, target.jumps)
        assertEquals(20L, testScheduler.currentTime)
    }

    @Test fun atTopRefreshIsThrottledForFiveHundredMillisecondsWhileScrollOnlyDoesNotRefresh() = runTest {
        val actions = MutableSharedFlow<BrowseScrollAction>()
        val target = Target(BrowseScrollPosition(0f, 1000, true))
        collect(actions, target)
        runCurrent()
        actions.emit(BrowseScrollAction.SCROLL_TO_TOP)
        actions.emit(BrowseScrollAction.TOP_OR_REFRESH)
        runCurrent()
        advanceTimeBy(499)
        actions.emit(BrowseScrollAction.TOP_OR_REFRESH)
        runCurrent()
        assertEquals(listOf(0L), target.refreshes)
        advanceTimeBy(1)
        actions.emit(BrowseScrollAction.TOP_OR_REFRESH)
        runCurrent()
        assertEquals(listOf(0L, 500L), target.refreshes)
        assertTrue(target.starts.isEmpty())
    }

    @Test fun unattachedScrollIsIgnoredAndAnExplicitRefreshStillReachesTheController() = runTest {
        val actions = MutableSharedFlow<BrowseScrollAction>()
        val target = Target(BrowseScrollPosition(2000f, 0, false))
        collect(actions, target)
        runCurrent()
        actions.emit(BrowseScrollAction.SCROLL_TO_TOP)
        actions.emit(BrowseScrollAction.TOP_OR_REFRESH)
        runCurrent()
        assertTrue(target.starts.isEmpty())
        actions.emit(BrowseScrollAction.REFRESH)
        runCurrent()
        assertEquals(listOf(0L), target.refreshes)
    }

    @Test fun measuredVariableHeightRowsIncludeSpacingAndNeverGuessMissingExtents() {
        assertEquals(318f, measuredBrowseScrollPixels(2, 10, 4, mapOf(0 to 100, 1 to 200))!!, 0f)
        assertEquals(20f, measuredBrowseScrollPixels(0, 20, 10, emptyMap())!!, 0f)
        assertNull(measuredBrowseScrollPixels(2, 10, 4, mapOf(0 to 100)))
        val distance = measuredBrowseScrollPixels(3, 0, 0, mapOf(0 to 1000, 1 to 3000, 2 to 3000))!!
        assertTrue(browseShouldJumpToTop(distance, 1000))
    }

    @Test fun explicitRefreshIsNeverThrottledByAnAtTopRefreshOrAnotherImmediateRepeat() = runTest {
        val actions = MutableSharedFlow<BrowseScrollAction>()
        val target = Target(BrowseScrollPosition(0f, 1000, true))
        collect(actions, target)
        runCurrent()
        for (action in listOf(BrowseScrollAction.TOP_OR_REFRESH, BrowseScrollAction.REFRESH,
                BrowseScrollAction.REFRESH)) {
            actions.emit(action)
            runCurrent()
        }
        advanceTimeBy(499)
        actions.emit(BrowseScrollAction.TOP_OR_REFRESH)
        runCurrent()
        actions.emit(BrowseScrollAction.REFRESH)
        runCurrent()
        assertEquals(listOf(0L, 0L, 0L, 499L), target.refreshes)
        assertTrue(target.starts.isEmpty())
    }

    @Test fun restoredGridGeometryIncludesHeadersRowsAndOnlyTheExistingRowSpacing() {
        val geometry = BrowseScrollGeometry(listOf(40, 200, 30), 110, 2, 3)
        assertEquals(10f, geometry.pixels(0, 10)!!, 0f)
        assertEquals(50f, geometry.pixels(1, 10)!!, 0f)
        assertEquals(270f, geometry.pixels(3, 0)!!, 0f)
        assertEquals(504f, geometry.pixels(5, 10)!!, 0f)
        assertEquals(604f, geometry.pixels(6, 0)!!, 0f)
        assertNull(geometry.pixels(-1, 0))
        assertNull(geometry.pixels(7, 0))
        val unknownHeader = geometry.copy(prefix = listOf(40, null, 30))
        assertEquals(40f, unknownHeader.pixels(1, 0)!!, 0f)
        assertNull(unknownHeader.pixels(2, 0))
    }

    @Test fun restoredFarOffscreenGridUsesDeclaredExtentsRatherThanAnAverageOrIntOverflow() {
        val geometry = BrowseScrollGeometry(listOf(40), 1000, 0, 3_000_000)
        assertFalse(browseShouldJumpToTop(geometry.pixels(7, 0)!!, 1000))
        assertTrue(browseShouldJumpToTop(geometry.pixels(8, 0)!!, 1000))
        assertEquals(3_000_000_000f, geometry.pixels(3_000_001, 0)!!, 256f)
    }
}
