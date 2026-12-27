package com.example.piliplus.feature.browse

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.designsystem.PiliPlusTheme
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private val PgcCoverShape = RoundedCornerShape(4.dp)
private val NoteCoverShape = RoundedCornerShape(10.dp)
private val FavoriteLineHeight = LineHeightStyle(LineHeightStyle.Alignment.Proportional, LineHeightStyle.Trim.None)

@Composable
internal fun FavoritePgcCard(
    item: BrowseItem,
    status: Int,
    selecting: Boolean,
    selected: Boolean,
    onOpen: () -> Unit,
    onSelect: () -> Unit,
    onStatus: (Int) -> Unit,
    coverImage: @Composable (String, Modifier) -> Unit,
) {
    assert(status in 0..3)
    val colors = MaterialTheme.colorScheme
    val body = MaterialTheme.typography.bodyMedium.copy(lineHeightStyle = FavoriteLineHeight)
    val detail = body.copy(fontSize = 13.sp, lineHeight = 1.43.em, color = colors.onSurfaceVariant)
    val episode = (item.raw.at("new_ep", "index_show") as? JsonPrimitive)?.contentOrNull
    val renewal = item.raw.str("renewal_time")
    val progress = item.raw.str("progress")
    val badge = item.raw.str("badge")
    var showStatus by rememberSaveable(item.id) { mutableStateOf(false) }

    Box(Modifier.fillMaxWidth().height(110.dp)) {
        Row(
            Modifier.fillMaxSize().favoriteSelectionGestures(selecting, selected, onOpen, onSelect)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(75.dp, 100.dp)) {
                coverImage(item.cover, Modifier.matchParentSize().clip(PgcCoverShape))
                if (badge.isNotEmpty()) {
                    Text(
                        badge,
                        Modifier.align(AbsoluteAlignment.TopRight).padding(4.dp)
                            .background(colors.primary, RoundedCornerShape(3.dp))
                            // PBadge adds its transparent 1 dp border to its 2/1 padding.
                            .padding(horizontal = 3.dp, vertical = 2.dp),
                        style = body, fontSize = 10.sp, lineHeight = 1.em,
                        color = colors.onPrimary, fontWeight = FontWeight.Bold,
                    )
                }
                FavoriteSelectionMask(selected, PgcCoverShape, Modifier.matchParentSize())
            }
            Column(Modifier.weight(1f)) {
                Text(item.title, style = body)
                if (episode != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (item.raw["is_finish"] == JsonPrimitive(0) && renewal.isNotEmpty()) "$episode，$renewal" else episode,
                        style = detail,
                    )
                }
                if (progress.isNotEmpty()) {
                    Spacer(Modifier.height(if (episode != null) 2.dp else 6.dp))
                    Text(progress, style = detail)
                }
            }
        }
        IconButton(
            onClick = { showStatus = true },
            modifier = Modifier.align(AbsoluteAlignment.BottomRight).absolutePadding(right = 12.dp).size(36.dp),
        ) {
            Icon(Icons.Outlined.MoreVert, "更新状态", Modifier.size(18.dp), tint = colors.outline)
        }
    }
    if (showStatus) {
        FavoritePgcStatusDialog(status, onDismiss = { showStatus = false }, onStatus = { next ->
            showStatus = false
            onStatus(next)
        })
    }
}

@Composable
internal fun FavoriteNoteCard(
    item: BrowseItem,
    selecting: Boolean,
    selected: Boolean,
    onOpen: () -> Unit,
    onSelect: () -> Unit,
    coverImage: @Composable (String, Modifier) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val body = MaterialTheme.typography.bodyMedium.copy(lineHeightStyle = FavoriteLineHeight)
    Row(
        Modifier.fillMaxWidth().height(110.dp).favoriteSelectionGestures(
            selecting, selected, onOpen = { if (item.raw.str("web_url").isNotEmpty()) onOpen() }, onSelect = onSelect,
        ).padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (item.cover.isNotEmpty()) {
            Box(Modifier.size(160.dp, 100.dp)) {
                coverImage(item.cover, Modifier.matchParentSize())
                FavoriteSelectionMask(selected, NoteCoverShape, Modifier.matchParentSize())
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text(item.title, style = body, fontSize = 14.sp, lineHeight = 1.4.em,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            Text(item.raw.str("summary"), style = body, color = colors.outline,
                fontSize = 14.sp, lineHeight = 1.em, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text(item.raw.str("message"), style = body, color = colors.outline,
                fontSize = 13.sp, lineHeight = 1.em, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.favoriteSelectionGestures(
    selecting: Boolean,
    selected: Boolean,
    onOpen: () -> Unit,
    onSelect: () -> Unit,
): Modifier = combinedClickable(
    role = Role.Button,
    onClickLabel = if (!selecting) null else if (selected) "取消选择" else "选择",
    onClick = if (selecting) onSelect else onOpen,
    onLongClickLabel = if (selecting) null else "多选",
    // Consume the long press in selection mode too so release doesn't toggle the row.
    onLongClick = { if (!selecting) onSelect() },
).semantics {
    if (selecting || selected) this.selected = selected
}

@Composable
private fun FavoriteSelectionMask(checked: Boolean, shape: Shape, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val opacity by animateFloatAsState(if (checked) 1f else 0f, tween(200, easing = LinearEasing))
    val scale by animateFloatAsState(
        if (checked) 1f else 0f, tween(250, easing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)),
    )
    Box(
        modifier.graphicsLayer { alpha = opacity }.background(Color.Black.copy(alpha = .6f), shape),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(34.dp).graphicsLayer { scaleX = scale; scaleY = scale }
                .background(colors.surface.copy(alpha = .8f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.DoneAll, null, Modifier.size(24.dp), tint = colors.primary)
        }
    }
}

@Composable
private fun FavoritePgcStatusDialog(status: Int, onDismiss: () -> Unit, onStatus: (Int) -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = AlertDialogDefaults.shape, color = PiliPlusTheme.surfaces.dialogBackgroundColor) {
            Column(Modifier.widthIn(min = 280.dp, max = 420.dp).width(IntrinsicSize.Max)
                .verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
                FavoritePgcStatusRow("标记为 看过", status == 3) { onStatus(3) }
                FavoritePgcStatusRow("标记为 在看", status == 2) { onStatus(2) }
                FavoritePgcStatusRow("标记为 想看", status == 1) { onStatus(1) }
                // Both /fav tabs pass a nonzero type to Flutter's dialog.
                FavoritePgcStatusRow("取消追剧", false) { onStatus(0) }
            }
        }
    }
}

@Composable
private fun FavoritePgcStatusRow(text: String, current: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val color = if (current) colors.onSurface.copy(alpha = 0.38f) else colors.onSurface
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(enabled = !current, role = Role.Button, onClick = onClick)
            .semantics { if (current) selected = true }
            .padding(start = 26.dp, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = color, fontSize = 14.sp)
        if (current) Icon(Icons.Filled.Check, null, Modifier.size(22.dp), tint = color)
    }
}
