package com.example.piliplus.feature.browse

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import kotlin.math.abs
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

internal const val BROWSE_SCROLL_TOP_DURATION_MS = 500
internal val browseScrollTopEasing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
internal val browseScrollTopSpec: TweenSpec<Float> =
    tween(durationMillis = BROWSE_SCROLL_TOP_DURATION_MS, easing = browseScrollTopEasing)

internal data class BrowseScrollPosition(val pixels: Float, val viewport: Int, val atTop: Boolean)

internal data class BrowseScrollLayout(
    val index: Int, val offset: Int, val spacing: Int, val sizes: List<Pair<Int, Int>>,
)

/** Exact declared grid extents plus measured/declared headers, including restored off-screen rows. */
internal data class BrowseScrollGeometry(
    val prefix: List<Int?>, val rowHeight: Int, val rowSpacing: Int, val rows: Int,
) {
    fun pixels(index: Int, offset: Int): Float? {
        if (index < 0 || index > prefix.size + rows) return null
        var distance = offset.toLong()
        for (header in 0 until minOf(index, prefix.size)) distance += prefix[header] ?: return null
        val precedingRows = (index - prefix.size).coerceAtLeast(0)
        distance += precedingRows.toLong() * rowHeight
        distance += minOf(precedingRows, (rows - 1).coerceAtLeast(0)).toLong() * rowSpacing
        return distance.toFloat()
    }
}

/** Variable-height rows use measured extents; missing rows never become an average-height guess. */
internal fun measuredBrowseScrollPixels(
    index: Int, offset: Int, spacing: Int, sizes: Map<Int, Int>,
): Float? {
    var pixels = offset.toLong() + index.toLong() * spacing
    for (row in 0 until index) pixels += sizes[row] ?: return null
    return pixels.toFloat()
}

internal fun browseShouldJumpToTop(pixels: Float, viewport: Int): Boolean =
    viewport > 0 && abs(pixels.toDouble()) >= viewport.toDouble() * 7

/** collectLatest cancels a reselect's animation before applying the immediately following command. */
internal suspend fun collectBrowseScrollActions(
    actions: Flow<BrowseScrollAction>,
    position: () -> BrowseScrollPosition,
    jumpToTop: suspend () -> Unit,
    animateToTop: suspend (Float, TweenSpec<Float>) -> Unit,
    refresh: () -> Unit,
    clockMillis: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    var lastRefreshAt: Long? = null
    actions.collectLatest { action ->
        val current = position()
        if (action == BrowseScrollAction.REFRESH) {
            // Direct showRefresh (the root's immediate repeat) is not EasyThrottle.topOrRefresh.
            refresh()
        } else if (action == BrowseScrollAction.TOP_OR_REFRESH && current.atTop && current.viewport > 0) {
            val now = clockMillis()
            if (lastRefreshAt == null || now - requireNotNull(lastRefreshAt) >= BROWSE_SCROLL_TOP_DURATION_MS) {
                lastRefreshAt = now
                refresh()
            }
        } else if (!current.atTop && current.viewport > 0) {
            if (browseShouldJumpToTop(current.pixels, current.viewport)) jumpToTop()
            else animateToTop(current.pixels, browseScrollTopSpec)
        }
    }
}
