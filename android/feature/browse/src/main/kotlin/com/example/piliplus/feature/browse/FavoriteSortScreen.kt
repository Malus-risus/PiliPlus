package com.example.piliplus.feature.browse

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

internal data class FavoriteSortRow(val key: Int, val item: BrowseItem)

internal class FavoriteSortOrder private constructor(
    val rows: List<FavoriteSortRow>,
    private val moves: List<String>,
) {
    constructor(items: List<BrowseItem>) : this(items.mapIndexed(::FavoriteSortRow), emptyList())

    val items: List<BrowseItem> get() = rows.map { it.item }
    val sort: String get() = moves.joinToString(",")

    fun append(loaded: List<BrowseItem>): FavoriteSortOrder {
        if (loaded.size <= rows.size) return this
        val tail = loaded.drop(rows.size).mapIndexed { index, item -> FavoriteSortRow(rows.size + index, item) }
        return FavoriteSortOrder(rows + tail, moves)
    }

    fun preview(from: Int, to: Int): List<FavoriteSortRow> =
        if (from == to) rows else rows.toMutableList().apply { add(to, removeAt(from)) }

    fun move(from: Int, to: Int): FavoriteSortOrder {
        if (from == to || from !in rows.indices || to !in rows.indices) return this
        val resource = rows[from].item.favoriteSortResource() ?: return this
        // Flutter records the resource that precedes the moved item after insertion.
        val anchor = if (to == 0) "0:0" else {
            rows[if (from > to) to - 1 else to].item.favoriteSortResource() ?: return this
        }
        return FavoriteSortOrder(preview(from, to), moves + "$anchor:$resource")
    }

    fun moveFolder(from: Int, to: Int): FavoriteSortOrder {
        if (isDefaultFolderMove(from, to) || from == to || from !in rows.indices || to !in rows.indices) return this
        return FavoriteSortOrder(preview(from, to), moves)
    }
}

private fun isDefaultFolderMove(from: Int, to: Int): Boolean = from == 0 || to == 0

private fun BrowseItem.favoriteSortResource(): String? {
    val id = raw.number("id")
    val type = raw.number("type")
    return if (id > 0 && type > 0) "$id:$type" else null
}

private val favoriteSortRowHeight = 110.dp
private data class FavoriteSortDrag(val from: Int, val to: Int, val height: Int)
private class FavoriteSortDrop(val key: Int, distance: Float) {
    val offset = Animatable(distance)
}

@Composable
internal fun FavoriteSortScreen(
    title: String,
    items: List<BrowseItem>,
    hasMore: Boolean,
    busy: Boolean,
    onLoadMore: () -> Unit,
    onBack: () -> Unit,
    onSave: (List<BrowseItem>, String) -> Unit,
) {
    FavoriteReorderScreen(
        title = "排序: $title",
        items = items,
        busy = busy,
        onBack = onBack,
        onDone = { result, leave ->
            val sort = result.sort
            if (sort.isEmpty()) leave() else onSave(result.items, sort)
        },
        hasMore = hasMore,
        onLoadMore = onLoadMore,
    ) { item, modifier -> FavoriteMediaCard(item, modifier) }
}

@Composable
internal fun FavoriteFolderSortScreen(
    items: List<BrowseItem>,
    working: Boolean,
    onBack: () -> Unit,
    onSave: (List<BrowseItem>) -> Unit,
    onNotice: (String) -> Unit,
    coverImage: @Composable (String, Modifier) -> Unit,
) {
    FavoriteReorderScreen(
        title = "收藏夹排序",
        items = items,
        busy = working,
        onBack = onBack,
        onDone = { result, _ -> onSave(result.items) },
        onDefaultFolderMove = { onNotice("默认收藏夹不支持排序") },
    ) { item, modifier ->
        Box(modifier.fillMaxWidth().height(favoriteSortRowHeight)) {
            FavoriteFolderCard(item = item, onOpen = null, onSaveCover = null, coverImage = coverImage)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun FavoriteReorderScreen(
    title: String,
    items: List<BrowseItem>,
    busy: Boolean,
    onBack: () -> Unit,
    onDone: (FavoriteSortOrder, () -> Unit) -> Unit,
    hasMore: Boolean = false,
    onLoadMore: () -> Unit = {},
    onDefaultFolderMove: (() -> Unit)? = null,
    card: @Composable (BrowseItem, Modifier) -> Unit,
) {
    val list = rememberLazyListState()
    val loadedItems by rememberUpdatedState(items)
    val canLoadMore by rememberUpdatedState(hasMore && !busy)
    val loadMore by rememberUpdatedState(onLoadMore)
    val working by rememberUpdatedState(busy)
    val defaultFolderMove by rememberUpdatedState(onDefaultFolderMove)
    val sortFolders = onDefaultFolderMove != null
    val loadDistance = with(LocalDensity.current) { 300.dp.toPx() }
    val maxOverdrag = with(LocalDensity.current) { 20.dp.toPx() }
    var order by remember { mutableStateOf(FavoriteSortOrder(items)) }
    val loadedOrder by remember { derivedStateOf { if (sortFolders) order else order.append(loadedItems) } }
    var drag by remember { mutableStateOf<FavoriteSortDrag?>(null) }
    var dragTop by remember { mutableFloatStateOf(0f) }
    var drop by remember { mutableStateOf<FavoriteSortDrop?>(null) }
    var edgeScrolled by remember { mutableStateOf(false) }
    fun previewTarget(target: Int): Int = if (sortFolders) target.coerceAtLeast(1) else target

    val activeDrag = drag
    val previewIndex = activeDrag?.let { previewTarget(it.to) }
    val preview = remember(loadedOrder, activeDrag?.from, previewIndex) {
        if (activeDrag == null || previewIndex == null) loadedOrder.rows
        else loadedOrder.preview(activeDrag.from, previewIndex)
    }

    fun move(current: FavoriteSortOrder, from: Int, to: Int): FavoriteSortOrder {
        if (!sortFolders) return current.move(from, to)
        if (isDefaultFolderMove(from, to)) defaultFolderMove?.invoke()
        return current.moveFolder(from, to)
    }

    fun loadNearEnd() {
        if (!canLoadMore) return
        val layout = list.layoutInfo
        val last = layout.visibleItemsInfo.lastOrNull() ?: return
        val remaining = (layout.totalItemsCount - 1 - last.index) * last.size +
            last.offset + last.size + layout.afterContentPadding - layout.viewportEndOffset
        if (remaining <= loadDistance) loadMore()
    }

    val scrollEnd = remember(list, loadDistance) {
        object : NestedScrollConnection {
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                loadNearEnd()
                return Velocity.Zero
            }
        }
    }

    fun keepScrollPosition() {
        // Preserve the viewport when a reordered key was the first visible row.
        list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
    }

    fun updateDropTarget() {
        val active = drag ?: return
        val visible = list.layoutInfo.visibleItemsInfo
        val first = visible.firstOrNull() ?: return
        val target = (first.index + ((dragTop - first.offset) / active.height).roundToInt())
            .coerceIn(first.index, visible.last().index)
        if (active.to != target) {
            keepScrollPosition()
            drag = active.copy(to = target)
        }
    }

    fun finishDrag(commit: Boolean) {
        val active = drag ?: return
        val current = loadedOrder
        val result = if (commit) move(current, active.from, active.to) else current
        val destination = if (result === current) active.from else active.to
        if (destination != previewTarget(active.to)) keepScrollPosition()
        if (commit) {
            list.layoutInfo.visibleItemsInfo.firstOrNull()?.let { first ->
                val targetTop = first.offset + (destination - first.index) * active.height
                drop = FavoriteSortDrop(current.rows[active.from].key, dragTop - targetTop)
            }
            order = result
        }
        drag = null
        if (edgeScrolled) loadNearEnd()
        edgeScrolled = false
    }

    fun leave() {
        if (drag?.let { it.from != previewTarget(it.to) } == true) keepScrollPosition()
        drag = null
        edgeScrolled = false
        onBack()
    }

    LaunchedEffect(drop) {
        val settling = drop ?: return@LaunchedEffect
        settling.offset.animateTo(0f, tween(250))
        if (drop === settling) drop = null
    }

    LaunchedEffect(drag != null, list, loadDistance, maxOverdrag) {
        if (drag == null) return@LaunchedEffect
        var previousFrame = withFrameNanos { it }
        while (drag != null) {
            val frame = withFrameNanos { it }
            val seconds = ((frame - previousFrame) / 1_000_000_000f).coerceAtMost(0.05f)
            previousFrame = frame
            val active = drag ?: break
            val layout = list.layoutInfo
            val overdrag = when {
                dragTop < layout.viewportStartOffset && list.canScrollBackward -> dragTop - layout.viewportStartOffset
                dragTop + active.height > layout.viewportEndOffset && list.canScrollForward ->
                    dragTop + active.height - layout.viewportEndOffset
                else -> 0f
            }
            if (overdrag != 0f) {
                val delta = overdrag.coerceIn(-maxOverdrag, maxOverdrag) * 50f * seconds
                if (list.scrollBy(delta) != 0f && drag != null) {
                    edgeScrolled = true
                    updateDropTarget()
                }
            } else if (edgeScrolled) {
                edgeScrolled = false
                loadNearEnd()
            }
        }
    }

    BackHandler(onBack = ::leave)
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = ::leave) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                },
                actions = {
                    TextButton(enabled = !busy, onClick = { onDone(loadedOrder, ::leave) }) { Text("完成") }
                    Spacer(Modifier.width(16.dp))
                },
                expandedHeight = 56.dp,
            )
        },
    ) { padding ->
        val direction = LocalLayoutDirection.current
        val proxyColor = MaterialTheme.colorScheme.inverseOnSurface
        Box(
            Modifier.fillMaxSize()
                .padding(
                    start = padding.calculateStartPadding(direction),
                    top = padding.calculateTopPadding(),
                    end = padding.calculateEndPadding(direction),
                )
                .consumeWindowInsets(padding)
                .clipToBounds(),
        ) {
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 100.dp),
                modifier = Modifier.fillMaxSize().nestedScroll(scrollEnd).pointerInput(list, loadDistance) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { position ->
                            if (!working) {
                                list.layoutInfo.visibleItemsInfo.firstOrNull {
                                    position.y >= it.offset && position.y < it.offset + it.size
                                }?.let {
                                    if (sortFolders && it.index == 0) {
                                        defaultFolderMove?.invoke()
                                    } else {
                                        drop = null
                                        dragTop = it.offset.toFloat()
                                        drag = FavoriteSortDrag(it.index, it.index, it.size)
                                    }
                                }
                            }
                        },
                        onDragEnd = { finishDrag(commit = !working) },
                        onDragCancel = { finishDrag(commit = false) },
                        onDrag = { change, amount ->
                            if (drag != null) {
                                change.consume()
                                dragTop += amount.y
                                updateDropTarget()
                            }
                        },
                    )
                },
            ) {
                itemsIndexed(preview, key = { _, row -> row.key }) { index, row ->
                    if (index == previewIndex) {
                        Spacer(Modifier.height(favoriteSortRowHeight))
                    } else {
                        val settling = drop?.takeIf { it.key == row.key }
                        val motion = if (settling == null) {
                            Modifier.animateItem(fadeInSpec = null, placementSpec = tween(250), fadeOutSpec = null)
                        } else {
                            Modifier.zIndex(1f).graphicsLayer { translationY = settling.offset.value }.background(proxyColor)
                        }
                        card(row.item, motion.semantics(mergeDescendants = true) {
                            if (sortFolders && index == 0 && !busy && drag == null) {
                                onLongClick {
                                    defaultFolderMove?.invoke()
                                    true
                                }
                            }
                            customActions = if (busy || drag != null) emptyList() else buildList {
                                fun moveTo(target: Int): Boolean {
                                    val current = loadedOrder
                                    val result = move(current, index, target)
                                    if (result === current) return false
                                    keepScrollPosition()
                                    order = result
                                    return true
                                }
                                if (index > 0) add(CustomAccessibilityAction("上移") { moveTo(index - 1) })
                                if (index < preview.lastIndex) add(CustomAccessibilityAction("下移") { moveTo(index + 1) })
                            }
                        })
                    }
                }
            }
            drag?.let { active ->
                card(
                    loadedOrder.rows[active.from].item,
                    Modifier.graphicsLayer { translationY = dragTop }.background(proxyColor),
                )
            }
        }
    }
}
