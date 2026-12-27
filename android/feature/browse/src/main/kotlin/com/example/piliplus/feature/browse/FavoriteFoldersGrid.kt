package com.example.piliplus.feature.browse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil

private val FolderRowHeight = 110.dp

/**
 * Owns vertical scrolling. Hoist gridState for tab retention and scroll-to-top.
 * onSaveCover receives the folder title and original cover as used by the preview dialog.
 */
@Composable
internal fun FavoriteFoldersGrid(
    state: BrowseState,
    smallCardWidth: Float,
    onOpen: (BrowseItem) -> Unit,
    onSaveCover: (BrowseItem) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    coverImage: @Composable (String, Modifier) -> Unit,
    modifier: Modifier = Modifier,
    gridState: LazyGridState = rememberLazyGridState(),
    refreshDisplacement: Float = 20f,
) {
    FavoriteGrid(state, FavoriteTab.Video, smallCardWidth, gridState, refreshDisplacement, onRefresh,
        onLoadMore, modifier) { item ->
        FavoriteFolderCard(
            item,
            onOpen = { onOpen(item) },
            onSaveCover = { onSaveCover(favoriteFolderCoverItem(item)) },
            coverImage = coverImage,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FavoriteGrid(
    state: BrowseState, tab: FavoriteTab, smallCardWidth: Float, gridState: LazyGridState,
    refreshDisplacement: Float, onRefresh: () -> Unit, onLoadMore: () -> Unit,
    modifier: Modifier = Modifier, card: @Composable (BrowseItem) -> Unit,
) {
    var pullingFrom by remember(gridState) { mutableStateOf<BrowseState?>(null) }
    LaunchedEffect(state.loading) {
        if (!state.loading) pullingFrom = null
    }
    val isRefreshing = state.loading && pullingFrom != null
    val visible = if (isRefreshing) pullingFrom ?: state else state
    val canRefresh = !state.loading && !state.loadingMore && !state.busy
    val refreshState = rememberPullToRefreshState()
    val topic = tab == FavoriteTab.Topic
    val horizontal = if (topic) 12.dp else 0.dp
    val top = when {
        topic -> 12.dp
        tab.pgc || tab == FavoriteTab.Note -> 0.dp
        else -> 7.dp
    }

    BoxWithConstraints(
        modifier.fillMaxSize().pullToRefresh(
            isRefreshing = isRefreshing,
            state = refreshState,
            enabled = canRefresh || isRefreshing,
            threshold = favoriteFoldersRefreshThreshold(refreshDisplacement).dp,
            onRefresh = {
                if (canRefresh) {
                    pullingFrom = state
                    onRefresh()
                }
            },
        ),
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(favoriteFoldersColumnCount(maxWidth.value, smallCardWidth, topic)),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = horizontal, top = top, end = horizontal, bottom = 100.dp),
            horizontalArrangement = Arrangement.spacedBy(horizontal),
            verticalArrangement = Arrangement.spacedBy(if (topic) 12.dp else 2.dp),
        ) {
            when {
                visible.loading && topic -> item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().height(125.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
                }
                visible.loading -> items(10) {
                    BrowseFeedSkeleton(horizontal = true, modifier = Modifier.fillMaxWidth().height(FolderRowHeight),
                        type = if (tab.pgc) "media_bangumi" else "")
                }
                visible.error != null || visible.items.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                    BrowseFeedError(visible.error, includeNavigationBar = false, onRetry = {
                        if (canRefresh) {
                            gridState.requestScrollToItem(0)
                            pullingFrom = null
                            onRefresh()
                        }
                    })
                }
                else -> itemsIndexed(visible.items) { index, item ->
                    if (index == visible.items.lastIndex && state.hasMore && !state.loading) {
                        // A failed append can retry when the last cell is composed again or after a refresh.
                        LaunchedEffect(gridState, index, item.id, state.page, state.cursor) {
                            if (!state.loadingMore) onLoadMore()
                        }
                    }
                    card(item)
                }
            }
        }
        val fraction = if (isRefreshing) 1f else refreshState.distanceFraction.coerceIn(0f, 1.5f)
        if (fraction > 0f) {
            Box(Modifier.matchParentSize().clipToBounds(), contentAlignment = Alignment.TopCenter) {
                Box(
                    Modifier.size(49.dp).graphicsLayer {
                        translationY = ((refreshDisplacement + 49f) * fraction - 49f).dp.toPx()
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    val colors = MaterialTheme.colorScheme
                    Surface(shape = CircleShape, modifier = Modifier.size(41.dp), shadowElevation = 2.dp) {
                        Box(contentAlignment = Alignment.Center) {
                            val ring = Modifier.size(28.dp)
                            if (isRefreshing) {
                                CircularProgressIndicator(ring, color = colors.primary, strokeWidth = 2.5.dp)
                            } else {
                                CircularProgressIndicator(
                                    progress = { fraction * 0.5f }, modifier = ring,
                                    color = colors.primary.copy(alpha = fraction.coerceAtMost(1f)),
                                    trackColor = Color.Transparent, strokeWidth = 2.5.dp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// Flutter arms at displacement plus its 49dp indicator. Compose halves the drag distance.
internal fun favoriteFoldersRefreshThreshold(displacement: Float): Float = (displacement + 49f) / 2f

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FavoriteFolderCard(
    item: BrowseItem,
    onOpen: (() -> Unit)? = null,
    onSaveCover: (() -> Unit)? = null,
    coverImage: @Composable (String, Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val body = MaterialTheme.typography.bodyMedium
    val label = MaterialTheme.typography.labelMedium
    val detail = body.copy(fontSize = label.fontSize, lineHeight = label.lineHeight, color = colors.outline)
    val intro = item.raw.str("intro")
    val gestures = when {
        onOpen != null -> Modifier.combinedClickable(
            role = Role.Button, onClick = onOpen, onLongClick = onSaveCover, onLongClickLabel = "封面图",
        )
        onSaveCover != null -> {
            val save by rememberUpdatedState(onSaveCover)
            Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { save() }) }
                .semantics(mergeDescendants = true) { onLongClick("封面图") { save(); true } }
        }
        else -> Modifier
    }
    Row(
        modifier.fillMaxWidth().height(FolderRowHeight).then(gestures).padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        coverImage(favoriteFolderCoverUrl(item), Modifier.size(160.dp, 100.dp))
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text(item.raw.str("title"), style = body, letterSpacing = 0.3.sp)
            if (intro.isNotEmpty()) Text(intro, style = detail, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(favoriteFolderCountText(item), style = detail)
            Spacer(Modifier.weight(1f))
            Text(favoriteFolderVisibilityText(item), style = detail)
        }
    }
}

internal fun favoriteFolderCoverItem(item: BrowseItem): BrowseItem =
    item.copy(title = item.raw.str("title"), cover = favoriteFolderCoverUrl(item))

private fun favoriteFolderCoverUrl(item: BrowseItem): String = secureImage(item.raw.str("cover"))

internal fun favoriteFoldersColumnCount(width: Float, smallCardWidth: Float, topic: Boolean = false): Int {
    val cardWidth = smallCardWidth.takeIf { it.isFinite() && it > 0f } ?: 240f
    val count = if (topic) (width - 24.0) / (cardWidth + 12.0) else width / (2.0 * cardWidth)
    return ceil(count).toInt().coerceAtLeast(1)
}

internal fun favoriteFolderCountText(item: BrowseItem): String = "${item.raw.number("media_count")}个内容"

internal fun favoriteFolderVisibilityText(item: BrowseItem): String =
    if (isPublicFavoriteFolder(item.raw.number("attr").toInt())) "公开" else "私密"
