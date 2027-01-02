package com.example.piliplus

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal const val HOME_SEARCH_HEADER_HEIGHT = 52f

@Immutable
internal data class RootBarSnapshot(val offsetDp: Float = 0f, val shown: Boolean = true)

@Stable
internal class RootBarState(initial: RootBarSnapshot = RootBarSnapshot()) {
    var value by mutableStateOf(initial)
        private set
    val offset: Float get() = value.offsetDp
    val shown: Boolean get() = value.shown

    fun drag(deltaDp: Float): Float {
        val before = offset
        value = value.copy(offsetDp = (before - deltaDp).coerceIn(0f, HOME_SEARCH_HEADER_HEIGHT))
        return before - offset
    }

    fun direction(delta: Float) {
        if (delta != 0f) value = value.copy(shown = delta > 0f)
    }

    fun reset() {
        value = RootBarSnapshot()
    }

    companion object {
        val Saver = listSaver<RootBarState, Any>(
            save = { listOf(it.offset, it.shown) },
            restore = { RootBarState(RootBarSnapshot(it[0] as Float, it[1] as Boolean)) },
        )
    }
}

/** CommonPageState correctBy is represented by consuming only the header's change in height. */
internal fun rootScrollConnection(
    bars: RootBarState,
    density: Float,
    enabled: Boolean,
    synchronize: Boolean,
    collapseHeader: Boolean,
    canScrollBackward: () -> Boolean = { true },
): NestedScrollConnection {
    require(density > 0f)
    return object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (!enabled || source != NestedScrollSource.UserInput || !synchronize || !collapseHeader) {
                return Offset.Zero
            }
            // At the top, let the refresh indicator receive the overscroll before expanding the header.
            if (available.y > 0f && !canScrollBackward()) return Offset.Zero
            return Offset(0f, bars.drag(available.y / density) * density)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (!enabled) return Offset.Zero
            if (synchronize) {
                val delta = if (!collapseHeader && source == NestedScrollSource.UserInput) {
                    consumed.y + available.y
                } else available.y
                bars.drag(delta / density)
            } else if (source == NestedScrollSource.UserInput) {
                bars.direction(consumed.y + available.y)
            }
            return Offset.Zero
        }
    }
}

@Immutable
internal data class RootHeaderState(
    val loggedIn: Boolean = false,
    val avatarUrl: String = "",
    val searchHint: String = "",
    val unreadMessages: String? = null,
)

internal fun homeSearchArguments(enableSearchWord: Boolean, hint: String): Map<String, String> =
    if (enableSearchWord) mapOf("hintText" to hint) else emptyMap()

@Composable
internal fun HomeOffsetHeader(
    bars: RootBarState,
    header: RootHeaderState,
    hideSearchBar: Boolean,
    barHideType: Int,
    messageBadgeMode: Int,
    onSearch: () -> Unit,
    onMine: () -> Unit,
    onMessage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val synchronized = hideSearchBar && barHideType == 1
    val animatedHeight by animateFloatAsState(
        targetValue = if (!hideSearchBar || bars.shown) HOME_SEARCH_HEADER_HEIGHT else 0f,
        animationSpec = tween(500, easing = emphasizedBarEasing),
        label = "home-search-height",
    )
    val animatedOpacity by animateFloatAsState(
        targetValue = if (!hideSearchBar || bars.shown) 1f else 0f,
        animationSpec = tween(300, easing = LinearEasing),
        label = "home-search-opacity",
    )
    val height = if (synchronized) HOME_SEARCH_HEADER_HEIGHT - bars.offset else animatedHeight
    val opacity = if (synchronized) 1f else animatedOpacity
    Layout(
        modifier = modifier.fillMaxWidth().clipToBounds().testTag("home-search-header"),
        content = {
            Row(
                Modifier.fillMaxWidth().height(HOME_SEARCH_HEADER_HEIGHT.dp)
                    .graphicsLayer { alpha = opacity }
                    .padding(start = 14.dp, top = 6.dp, end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).height(44.dp)
                        .background(
                            MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.05f),
                            RoundedCornerShape(25.dp),
                        )
                        .testTag("home-search")
                        .clickable(role = Role.Button, onClick = onSearch)
                        .semantics { contentDescription = "搜索" },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Spacer(Modifier.width(14.dp))
                    Icon(Icons.Default.Search, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        header.searchHint,
                        Modifier.weight(1f),
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Spacer(Modifier.width(4.dp))
                RootMessageButton(header, messageBadgeMode, onMessage)
                Spacer(Modifier.width(8.dp))
                RootAvatar(header, onMine)
            }
        },
    ) { measurables, constraints ->
        val fullHeight = HOME_SEARCH_HEADER_HEIGHT.dp.roundToPx()
        val child = measurables.single().measure(Constraints.fixed(constraints.maxWidth, fullHeight))
        val visibleHeight = (height * density).roundToInt().coerceIn(0, fullHeight)
        layout(constraints.maxWidth, visibleHeight) {
            val translation = if (synchronized) -(bars.offset * density).roundToInt()
            else (visibleHeight - fullHeight) / 2
            child.placeRelative(0, translation)
        }
    }
}
