package com.example.piliplus.feature.browse

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.designsystem.AlertDialog

@Composable
internal fun FavoriteContentGrid(
    section: FavoriteSection, state: BrowseState, selected: Set<String>?,
    model: FavoriteContentViewModel, grid: LazyGridState, smallCardWidth: Float, refreshDisplacement: Float,
    coverImage: @Composable (String, Modifier) -> Unit, navigate: (String, Map<String, String>) -> Unit,
    onSaveCover: (BrowseItem) -> Unit,
) {
    val tab = section.tab
    var remove by remember { mutableStateOf<List<BrowseItem>>(emptyList()) }
    Box(Modifier.fillMaxSize()) {
        FavoriteGrid(state, tab, smallCardWidth, grid, refreshDisplacement, onRefresh = { model.load(section) },
            onLoadMore = { model.load(section, append = true) }) { item ->
            val checked = item.id in selected.orEmpty()
            fun open() { item.destination?.let { navigate(it, item.arguments) } }
            fun select() {
                val next = if (checked) selected.orEmpty() - item.id else selected.orEmpty() + item.id
                model.select(section, next.ifEmpty { null })
            }
            when (tab) {
                FavoriteTab.Anime, FavoriteTab.Cinema -> FavoritePgcCard(
                    item, section.filter, selected != null, checked, ::open, ::select,
                    { status -> model.change(section, listOf(item), status) }, coverImage,
                )
                FavoriteTab.Note -> FavoriteNoteCard(item, selected != null, checked, ::open, ::select, coverImage)
                FavoriteTab.Article -> FavoriteArticleCard(item, ::open, { remove = listOf(item) }, coverImage)
                FavoriteTab.Course -> FavoriteCourseCard(item, ::open, { remove = listOf(item) },
                    { onSaveCover(item.copy(kind = BrowseKind.Video)) }, coverImage)
                FavoriteTab.Topic -> Box(
                    Modifier.fillMaxWidth().height(with(LocalDensity.current) { 30.sp.toDp() })
                        .clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.inverseOnSurface)
                        .combinedClickable(role = Role.Button, onClick = ::open, onLongClickLabel = "取消收藏",
                            onLongClick = { remove = listOf(item) }).padding(horizontal = 11.dp, vertical = 5.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text("# ${item.title}", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FavoriteTab.Video -> error("请使用收藏夹列表")
            }
        }
        if (tab.pgc || tab == FavoriteTab.Note) {
            AnimatedVisibility(selected != null, Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(tween(150)) { it }, exit = slideOutVertically(tween(150)) { it }) {
                val checked = selected.orEmpty()
                val items = state.items.filter { it.id in checked }
                FavoriteSelectionBar(section, items.isNotEmpty() && items.size == state.items.size,
                    onCancel = { model.select(section, null) },
                    onSelectAll = { all -> model.select(section, if (all) state.items.map { it.id }.toSet() else emptySet()) },
                    onChange = { status ->
                        if (items.isNotEmpty() && !state.busy) {
                            if (tab.pgc) model.change(section, items, status, batch = true) else remove = items
                        }
                    })
            }
        }
    }
    if (remove.isNotEmpty()) {
        val title = when (tab) {
            FavoriteTab.Note -> "确定删除已选中的笔记吗？"
            FavoriteTab.Course -> "确定取消收藏该课堂？"
            else -> "确定取消收藏？"
        }
        AlertDialog(
            onDismissRequest = { remove = emptyList() }, title = { Text(title) },
            dismissButton = {
                TextButton(onClick = { remove = emptyList() }) { Text("取消", color = MaterialTheme.colorScheme.outline) }
            },
            confirmButton = {
                TextButton(onClick = {
                    model.change(section, remove, batch = tab == FavoriteTab.Note)
                    remove = emptyList()
                }) { Text("确认") }
            },
        )
    }
}

@Composable
private fun FavoriteSelectionBar(
    section: FavoriteSection, all: Boolean, onCancel: () -> Unit,
    onSelectAll: (Boolean) -> Unit, onChange: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.inverseOnSurface)) {
        HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.5f))
        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.Clear, "取消") }
            Spacer(Modifier.width(12.dp))
            Checkbox(checked = all, onCheckedChange = onSelectAll)
            Text("全选", Modifier.clickable { onSelectAll(!all) }.padding(top = 14.dp, bottom = 14.dp, end = 12.dp))
            Spacer(Modifier.weight(1f))
            if (section.tab == FavoriteTab.Note) {
                FilledTonalButton(onClick = { onChange(0) }) { Text("删除") }
                Spacer(Modifier.width(16.dp))
            } else {
                favoriteStatuses.forEachIndexed { index, title ->
                    if (index + 1 != section.filter) {
                        Spacer(Modifier.width(25.dp))
                        Text("标记为$title", Modifier.clickable { onChange(index + 1) }
                            .padding(vertical = 14.dp, horizontal = 5.dp), color = colors.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.width(20.dp))
            }
        }
    }
}
