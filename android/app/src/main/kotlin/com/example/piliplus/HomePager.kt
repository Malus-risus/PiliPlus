package com.example.piliplus

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.piliplus.feature.browse.BrowseHomeTab
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

private val homeTabEasing = CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)

@Immutable
internal data class HomePagerSnapshot(
    val page: Double,
    val selectedIndex: Int,
    val previousIndex: Int = selectedIndex,
    val controllerPage: Double = page,
    val indexIsChanging: Boolean = false,
    val isScrollInProgress: Boolean = false,
    val warpFrom: Int = -1,
    val warpSlot: Int = -1,
    val visited: Set<Int> = setOf(selectedIndex),
)

@Stable
internal class HomePagerState(initialPage: Int, visited: Set<Int> = setOf(initialPage)) {
    var value by mutableStateOf(HomePagerSnapshot(initialPage.toDouble(), initialPage, visited = visited))
        private set
    val selectedIndex: Int get() = value.selectedIndex
    private var motion: Job? = null
    private var dragOrigin: Double? = null

    fun slotFor(index: Int): Int = when (index) {
        value.warpFrom -> value.warpSlot
        value.warpSlot -> value.warpFrom
        else -> index
    }

    private fun keepVisible(snapshot: HomePagerSnapshot, count: Int): HomePagerSnapshot {
        val slots = setOf(floor(snapshot.page).toInt(), ceil(snapshot.page).toInt())
        val pages = slots.filter { it in 0 until count }.map {
            when (it) {
                snapshot.warpFrom -> snapshot.warpSlot
                snapshot.warpSlot -> snapshot.warpFrom
                else -> it
            }
        }
        return snapshot.copy(visited = snapshot.visited + pages)
    }

    fun hold() {
        motion?.cancel()
        motion = null
        if (value.warpFrom >= 0) {
            value = value.copy(page = selectedIndex.toDouble(), controllerPage = selectedIndex.toDouble())
        }
        value = value.copy(
            indexIsChanging = false, isScrollInProgress = false,
            warpFrom = -1, warpSlot = -1, controllerPage = value.page,
        )
    }

    fun snapToPage(index: Int) {
        hold()
        dragOrigin = null
        value = HomePagerSnapshot(index.toDouble(), index, visited = value.visited + index)
    }

    fun startDrag() {
        hold()
        dragOrigin = value.page
    }

    fun dragBy(delta: Double, viewport: Double, pageCount: Int) {
        if (viewport <= 0.0 || pageCount <= 0) return
        val origin = dragOrigin ?: value.page.also { dragOrigin = it }
        val minimum = maxOf(0.0, origin - 1.0)
        val maximum = minOf((pageCount - 1).toDouble(), origin + 1.0)
        val page = (value.page + delta / viewport).coerceIn(minimum, maximum)
        val index = if (abs(page - selectedIndex) > 1.0) floor(page + 0.5).toInt() else selectedIndex
        value = keepVisible(value.copy(
            page = page, controllerPage = page, selectedIndex = index,
            previousIndex = if (index != selectedIndex) selectedIndex else value.previousIndex,
            isScrollInProgress = true,
        ), pageCount)
    }

    /** TabBarView moves the old child next to a nonadjacent destination before animating one page. */
    suspend fun animateToPage(index: Int, pageCount: Int, durationMillis: Int = 300) {
        require(index in 0 until pageCount)
        if (index == selectedIndex) return
        val previous = selectedIndex
        hold()
        dragOrigin = null
        val warpSlot = if (abs(index - previous) > 1) {
            if (index > previous) index - 1 else index + 1
        } else -1
        val start = if (warpSlot >= 0) warpSlot.toDouble() else value.page
        val job = currentCoroutineContext()[Job]
        motion = job
        value = keepVisible(value.copy(
            page = start, selectedIndex = index, previousIndex = previous,
            controllerPage = previous.toDouble(), indexIsChanging = true,
            isScrollInProgress = true, warpFrom = if (warpSlot >= 0) previous else -1,
            warpSlot = warpSlot, visited = value.visited + index,
        ), pageCount)
        try {
            animate(0f, 1f, animationSpec = tween(durationMillis, easing = homeTabEasing)) { fraction, _ ->
                value = keepVisible(value.copy(
                    page = start + (index - start) * fraction,
                    controllerPage = previous + (index - previous) * fraction.toDouble(),
                ), pageCount)
            }
            value = HomePagerSnapshot(index.toDouble(), index, previousIndex = previous, visited = value.visited)
        } finally {
            if (motion === job) {
                motion = null
                value = value.copy(
                    indexIsChanging = false, isScrollInProgress = false,
                    warpFrom = -1, warpSlot = -1,
                )
            }
        }
    }

    suspend fun settle(
        velocity: Double,
        viewport: Double,
        pageCount: Int,
        spring: HomeSpringDescription,
        tolerance: HomeMotionTolerance,
    ) {
        if (viewport <= 0.0 || pageCount <= 0) return
        hold()
        dragOrigin = null
        val simulation = HomePageScrollPhysics(spring, tolerance)
            .simulation(value.page * viewport, viewport, velocity, pageCount)
        if (simulation == null) {
            snapToPage(floor(value.page + 0.5).toInt().coerceIn(0, pageCount - 1))
            return
        }
        val job = currentCoroutineContext()[Job]
        motion = job
        value = value.copy(isScrollInProgress = true)
        try {
            val startNanos = withFrameNanos { it }
            var done: Boolean
            do {
                val seconds = withFrameNanos { (it - startNanos) / 1_000_000_000.0 }
                val pixels = simulation.position(seconds)
                val clamped = pixels.coerceIn(0.0, (pageCount - 1) * viewport)
                val page = clamped / viewport
                val index = if (abs(page - selectedIndex) > 1.0) floor(page + 0.5).toInt() else selectedIndex
                value = keepVisible(value.copy(page = page, controllerPage = page, selectedIndex = index), pageCount)
                done = simulation.isDone(seconds) || pixels != clamped
            } while (!done)
            val index = floor(value.page + 0.5).toInt().coerceIn(0, pageCount - 1)
            value = HomePagerSnapshot(index.toDouble(), index, previousIndex = selectedIndex, visited = value.visited)
        } finally {
            if (motion === job) {
                motion = null
                value = value.copy(isScrollInProgress = false)
            }
        }
    }

    companion object {
        val Saver = listSaver<HomePagerState, Int>(
            save = { listOf(it.selectedIndex) + it.value.visited.sorted() },
            restore = { HomePagerState(it.first(), it.drop(1).toSet()) },
        )
    }
}

@Composable
internal fun rememberHomePagerState(initialPage: Int = 0): HomePagerState =
    rememberSaveable(saver = HomePagerState.Saver) { HomePagerState(initialPage) }

private class HomePageLifecycleOwner : LifecycleOwner {
    override val lifecycle = LifecycleRegistry(this)
    var active = false

    fun update(parentState: Lifecycle.State) {
        lifecycle.currentState = if (active) parentState else minOf(parentState, Lifecycle.State.CREATED)
    }
}

@Composable
private fun HomePageLifecycle(active: Boolean, content: @Composable () -> Unit) {
    val parent = LocalLifecycleOwner.current
    val owner = remember(parent) { HomePageLifecycleOwner() }
    DisposableEffect(parent, owner) {
        val observer = LifecycleEventObserver { _, _ -> owner.update(parent.lifecycle.currentState) }
        parent.lifecycle.addObserver(observer)
        onDispose {
            parent.lifecycle.removeObserver(observer)
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
        }
    }
    SideEffect {
        owner.active = active
        owner.update(parent.lifecycle.currentState)
    }
    CompositionLocalProvider(LocalLifecycleOwner provides owner, content = content)
}

/** Visited pages retain composition, list state and ViewModels; only visible pages are placed. */
@Composable
internal fun HomePager(
    state: HomePagerState,
    pageKeys: List<Int>,
    spring: HomeSpringDescription,
    touchSlop: Double,
    modifier: Modifier = Modifier,
    userScrollEnabled: Boolean = true,
    vertical: Boolean = false,
    active: Boolean = true,
    content: @Composable (Int, Boolean) -> Unit,
) {
    val density = LocalDensity.current.density.toDouble()
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1.0 else -1.0
    val scope = rememberCoroutineScope()
    val count = pageKeys.size
    LaunchedEffect(state, count) {
        if (count > 0 && state.selectedIndex !in pageKeys.indices) state.snapToPage(0)
    }
    if (count == 0) {
        Box(modifier.fillMaxSize())
        return
    }
    val drag = if (userScrollEnabled && count > 1 && !vertical) {
        Modifier.pointerInput(state, count, density, direction, spring, touchSlop) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                state.startDrag()
                val trackers = mutableMapOf<PointerId, HomeVelocityTracker>()
                var pointer = down.id
                var initial = down.position
                var distance = Offset.Zero
                var dragging = false
                var cancelled = false
                trackers[pointer] = HomeVelocityTracker().also {
                    it.addPosition(down.uptimeMillis, down.position.x / density, down.position.y / density)
                }
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    event.changes.forEach { change ->
                        if (change.pressed && !change.previousPressed) {
                            trackers[change.id] = HomeVelocityTracker().also {
                                it.addPosition(change.uptimeMillis, change.position.x / density, change.position.y / density)
                            }
                            pointer = change.id
                            initial = change.position
                            distance = Offset.Zero
                        } else if (change.pressed && change.position != change.previousPosition) {
                            change.historical.forEach { historical ->
                                trackers[change.id]?.addPosition(
                                    historical.uptimeMillis, historical.position.x / density, historical.position.y / density,
                                )
                            }
                            trackers[change.id]?.addPosition(
                                change.uptimeMillis, change.position.x / density, change.position.y / density,
                            )
                        }
                    }
                    val change = event.changes.firstOrNull { it.id == pointer } ?: break
                    if (!change.pressed) {
                        val remaining = event.changes.lastOrNull { it.pressed }
                        if (remaining == null) {
                            if (dragging) change.consume()
                            break
                        }
                        pointer = remaining.id
                        initial = remaining.position
                        distance = Offset.Zero
                        continue
                    }
                    if (change.isConsumed) {
                        cancelled = true
                        break
                    }
                    val delta = change.position - change.previousPosition
                    distance += Offset(delta.x, 0f)
                    if (!dragging && homeAcceptsHorizontalDrag(
                            distance.x / density,
                            (change.position.y - initial.y) / density,
                            touchSlop, change.type == PointerType.Mouse,
                        )) {
                        dragging = true
                        // Flutter DragStartBehavior.start discards the movement that wins the arena.
                        change.consume()
                    } else if (dragging) {
                        change.consume()
                        state.dragBy(-delta.x / density * direction, size.width / density, count)
                    }
                }
                val velocity = if (dragging && !cancelled) {
                    -homeHorizontalFlingVelocity(trackers[pointer]?.estimate()) * direction
                } else 0.0
                scope.launch {
                    state.settle(velocity, size.width / density, count, spring, HomeMotionTolerance.forDensity(density))
                }
            }
        }
    } else Modifier
    val pages = state.value.visited.filter { it in pageKeys.indices }.sorted()
    Layout(
        modifier = modifier.fillMaxSize().clipToBounds().then(drag),
        content = {
            pages.forEach { index ->
                key(pageKeys[index]) {
                    val visible = abs(state.slotFor(index) - state.value.page) < 1.0
                    val selected = active && state.selectedIndex == index
                    HomePageLifecycle(selected) {
                        Box(if (visible) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearAndSetSemantics {}) {
                            content(index, selected)
                        }
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val children = measurables.map { it.measure(Constraints.fixed(width, height)) }
        layout(width, height) {
            children.forEachIndexed { childIndex, child ->
                val offset = state.slotFor(pages[childIndex]) - state.value.page
                if (abs(offset) < 1.0) {
                    if (vertical) child.placeRelative(0, (offset * height).roundToInt())
                    else child.placeRelative((offset * width).roundToInt(), 0)
                }
            }
        }
    }
}

@Immutable
internal data class HomeTabIndicatorBounds(val left: Float, val right: Float)

/** The two edges follow material_ui's elastic primary-tab indicator. */
internal fun homeTabIndicatorBounds(
    widths: List<Int>,
    labelPadding: Float,
    minimumWidth: Float,
    pager: HomePagerSnapshot,
): HomeTabIndicatorBounds {
    if (widths.isEmpty()) return HomeTabIndicatorBounds(0f, 0f)
    fun bounds(index: Int): HomeTabIndicatorBounds {
        val width = widths[index].toFloat()
        val center = widths.take(index).sum() + width / 2f
        val indicatorWidth = maxOf(minimumWidth, width - 2f * labelPadding)
        return HomeTabIndicatorBounds(center - indicatorWidth / 2f, center + indicatorWidth / 2f)
    }
    val page = pager.controllerPage.coerceIn(0.0, widths.lastIndex.toDouble())
    val progress = abs(pager.selectedIndex - page)
    val to = if (progress == 0.0 || !pager.indexIsChanging) ceil(page).toInt() else pager.selectedIndex
    val from = if (progress == 0.0 || !pager.indexIsChanging) (to - 1).coerceAtLeast(0) else pager.previousIndex
    val start = bounds(from.coerceIn(widths.indices))
    val end = bounds(to.coerceIn(widths.indices))
    val fraction = if (pager.indexIsChanging) {
        1.0 - (progress / abs(pager.selectedIndex - pager.previousIndex).coerceAtLeast(1)).coerceIn(0.0, 1.0)
    } else progress.coerceIn(0.0, 1.0)
    val accelerate = (1.0 - cos(fraction * PI / 2.0)).toFloat()
    val decelerate = sin(fraction * PI / 2.0).toFloat()
    val forward = if (pager.indexIsChanging) pager.selectedIndex > page else page > pager.selectedIndex
    fun interpolate(left: Float, right: Float, t: Float) = left + (right - left) * t
    return when {
        pager.indexIsChanging -> HomeTabIndicatorBounds(
            interpolate(start.left, end.left, if (forward) accelerate else decelerate),
            interpolate(start.right, end.right, if (forward) decelerate else accelerate),
        )
        forward -> HomeTabIndicatorBounds(
            interpolate(start.left, end.left, accelerate), interpolate(start.right, end.right, decelerate),
        )
        else -> HomeTabIndicatorBounds(
            interpolate(end.left, start.left, decelerate), interpolate(end.right, start.right, accelerate),
        )
    }
}

@Composable
internal fun HomeTabsPager(
    tabs: List<BrowseHomeTab>,
    state: HomePagerState,
    spring: HomeSpringDescription,
    touchSlop: Double,
    onReselect: () -> Unit,
    onTabFeedback: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    content: @Composable (Int, Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val density = LocalDensity.current.density
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var widths by remember(tabs) { mutableStateOf(List(tabs.size) { 0 }) }
    var viewport by remember { mutableIntStateOf(0) }
    val indicatorColor = MaterialTheme.colorScheme.primary
    fun scrollTarget(page: Double): Int {
        if (widths.isEmpty()) return 0
        val from = floor(page).toInt().coerceIn(widths.indices)
        val to = ceil(page).toInt().coerceIn(widths.indices)
        fun center(index: Int) = widths.take(index).sum() + widths[index] / 2.0
        val center = center(from) + (center(to) - center(from)) * (page - from)
        return (center - viewport / 2.0).roundToInt().coerceIn(0, scroll.maxValue)
    }
    LaunchedEffect(state.selectedIndex, widths, viewport) {
        if (state.value.indexIsChanging) {
            scroll.animateScrollTo(scrollTarget(state.selectedIndex.toDouble()), tween(300, easing = homeTabEasing))
        } else scroll.scrollTo(scrollTarget(state.value.controllerPage))
    }
    LaunchedEffect(state, scroll, tabs) {
        snapshotFlow { if (!state.value.indexIsChanging) state.value.controllerPage else null }.collect { page ->
            if (page != null) scroll.scrollTo(scrollTarget(page))
        }
    }
    Column(modifier.fillMaxSize()) {
        if (tabs.size > 1) {
            Box(Modifier.fillMaxWidth().padding(top = 4.dp).height(42.dp)
                .testTag("home-tabs").onSizeChanged { viewport = it.width }) {
                Row(
                    Modifier.align(Alignment.Center).horizontalScroll(scroll).selectableGroup()
                        .drawBehind {
                            val bounds = homeTabIndicatorBounds(widths, 16f * density, 24f * density, state.value)
                            val left = if (rtl) size.width - bounds.right else bounds.left
                            drawRoundRect(
                                indicatorColor, Offset(left, size.height - 3.dp.toPx()),
                                Size((bounds.right - bounds.left).coerceAtLeast(0f), 3.dp.toPx()),
                                CornerRadius(3.dp.toPx()),
                            )
                        },
                ) {
                    tabs.forEachIndexed { index, tab ->
                        val selection = (1.0 - abs(state.value.controllerPage - index)).coerceIn(0.0, 1.0).toFloat()
                        Box(
                            Modifier.height(42.dp).clip(RoundedCornerShape(8.dp))
                                .testTag("home-tab-" + tab.name.lowercase())
                                .selectable(state.selectedIndex == index, role = Role.Tab, onClick = {
                                    onTabFeedback()
                                    if (state.selectedIndex == index && !state.value.indexIsChanging) onReselect()
                                    else scope.launch { state.animateToPage(index, tabs.size) }
                                })
                                .onSizeChanged { size ->
                                    if (widths[index] != size.width) {
                                        widths = widths.mapIndexed { item, width -> if (item == index) size.width else width }
                                    }
                                }.padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(tab.label, color = lerp(
                                MaterialTheme.colorScheme.onSurfaceVariant,
                                MaterialTheme.colorScheme.primary, selection,
                            ), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        } else Box(Modifier.height(6.dp))
        HomePager(
            state = state, pageKeys = tabs.map(BrowseHomeTab::ordinal), spring = spring,
            touchSlop = touchSlop, modifier = Modifier.weight(1f).testTag("home-pager"),
            active = active, content = content,
        )
    }
}
