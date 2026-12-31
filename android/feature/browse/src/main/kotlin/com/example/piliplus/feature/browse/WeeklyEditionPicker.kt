package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.designsystem.PiliPlusTheme
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

internal fun JsonObject.weeklyEditionNumber(): Long? =
    (get("number") as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

@Composable
internal fun WeeklyEditionHeader(header: BrowseItem, onSelect: (Long) -> Unit) {
    val editions = header.raw.list("series_list")
    val number = header.arguments["number"]?.toLongOrNull()
    val colors = MaterialTheme.colorScheme
    var open by rememberSaveable(number) { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(colors.surface).padding(start = 2.dp, bottom = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.clickable(enabled = editions.isNotEmpty(), role = Role.Button) { open = true },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(header.subtitle, color = colors.onSurfaceVariant, fontSize = 14.sp)
            Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
        }
        header.raw.str("reminder").takeIf { it.isNotEmpty() }?.let {
            Text(it, color = colors.outline, fontSize = 14.sp)
        }
    }
    if (open) WeeklyEditionDialog(editions, number, onDismiss = { open = false }) {
        open = false
        onSelect(it)
    }
}

@Composable
private fun WeeklyEditionDialog(
    editions: List<JsonObject>, current: Long?, onDismiss: () -> Unit, onSelect: (Long) -> Unit,
) {
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeDrawing
    val side = with(density) {
        minOf(
            (window.width - safe.getLeft(density, direction) - safe.getRight(density, direction)).toDp() - 80.dp,
            (window.height - safe.getTop(density) - safe.getBottom(density)).toDp() - 48.dp,
            525.dp,
        ).coerceAtLeast(0.dp)
    }
    val activeIndex = editions.indexOfFirst { current != null && it.weeklyEditionNumber() == current }
    val (index, offset) = with(density) {
        val row = 44.dp.roundToPx()
        val padding = 12.dp.roundToPx()
        val height = side.roundToPx()
        val scroll = (activeIndex * row + padding + row / 2 - height / 2)
            .coerceIn(0, (editions.size * row + padding * 2 - height).coerceAtLeast(0))
        scroll / row to scroll % row
    }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = AlertDialogDefaults.shape, color = PiliPlusTheme.surfaces.dialogBackgroundColor) {
            LazyColumn(Modifier.size(side), state = rememberLazyListState(index, offset),
                contentPadding = PaddingValues(vertical = 12.dp)) {
                items(editions) { edition ->
                    val number = edition.weeklyEditionNumber()
                    val selected = number != null && number == current
                    val enabled = number != null && !selected
                    val color = MaterialTheme.colorScheme.onSurface.let { if (enabled) it else it.copy(alpha = .38f) }
                    Row(
                        Modifier.fillMaxWidth().height(44.dp)
                            .clickable(enabled = enabled, role = Role.Button) { number?.let(onSelect) }
                            .semantics { this.selected = selected }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(edition.str("name"), Modifier.weight(1f), color = color,
                            fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (selected) Icon(Icons.Filled.Check, null, Modifier.size(20.dp), tint = color)
                    }
                }
            }
        }
    }
}
