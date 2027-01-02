package com.example.piliplus.feature.browse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Composable
internal fun FavoriteArticleCard(
    item: BrowseItem,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    coverImage: @Composable (String, Modifier) -> Unit,
) {
    val body = MaterialTheme.typography.bodyMedium
    val outline = MaterialTheme.colorScheme.outline
    val detail = body.copy(fontSize = 13.sp, lineHeight = 13.sp, color = outline)
    Box {
        FavoriteContentRow(Modifier.clickable(role = Role.Button, onClick = onOpen)) {
            if (item.raw["cover"] is JsonObject) coverImage(item.cover, Modifier.size(160.dp, 100.dp))
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Text(
                    item.title, Modifier.weight(1f).fillMaxWidth(),
                    style = body.copy(lineHeight = 1.42.em, letterSpacing = 0.3.sp),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(item.raw.textAt("author", "name"), style = detail, maxLines = 1)
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.ThumbUp, "点赞", Modifier.size(13.dp), tint = outline)
                    Text(favoriteArticleLikeText(item), Modifier.padding(start = 2.dp),
                        style = body, color = outline, fontSize = 12.sp, lineHeight = 1.43.em, maxLines = 1)
                    val pubTime = item.raw.str("pub_time", "null")
                    Text("  ·  $pubTime", style = detail, maxLines = 1)
                }
            }
        }
        FavoriteContentRemove(
            "取消收藏", onRemove,
            Modifier.align(AbsoluteAlignment.BottomRight).absoluteOffset(x = (-12).dp, y = 6.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun FavoriteCourseCard(
    item: BrowseItem,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    onSaveCover: () -> Unit,
    coverImage: @Composable (String, Modifier) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val body = MaterialTheme.typography.bodyMedium
    Box {
        FavoriteContentRow(
            Modifier.combinedClickable(role = Role.Button, onClick = onOpen,
                onLongClick = onSaveCover, onLongClickLabel = "封面图"),
        ) {
            Box(Modifier.size(160.dp, 100.dp)) {
                coverImage(item.cover, Modifier.matchParentSize())
                val marks = favoriteCourseMarksText(item)
                if (marks.isNotEmpty()) {
                    Text(
                        marks,
                        Modifier.align(AbsoluteAlignment.TopRight).absoluteOffset(x = (-6).dp, y = 6.dp)
                            .background(colors.primary, RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 3.dp),
                        color = colors.onPrimary, fontSize = 11.sp, lineHeight = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Text(item.title, style = body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                (item.raw["status"] as? JsonPrimitive)?.contentOrNull?.let { status ->
                    Spacer(Modifier.height(6.dp))
                    Text(status, style = body, fontSize = 13.sp, lineHeight = 1.43.em, color = colors.onSurfaceVariant)
                }
                item.raw.str("ctime").toLongOrNull()?.let { seconds ->
                    Spacer(Modifier.weight(1f))
                    val date = browsePubdate(seconds)
                    Text("收藏于$date", style = body, fontSize = 12.sp, lineHeight = 1.43.em, color = colors.outline)
                }
            }
        }
        TooltipBox(
            modifier = Modifier.align(AbsoluteAlignment.BottomRight).absoluteOffset(x = (-12).dp, y = 3.dp),
            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = { PlainTooltip { Text("移除") } },
            state = rememberTooltipState(),
        ) {
            FavoriteContentRemove("移除", onRemove)
        }
    }
}

@Composable
private fun FavoriteContentRow(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(110.dp).then(modifier).padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
private fun FavoriteContentRemove(label: String, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onRemove, modifier = modifier.size(36.dp)) {
        Icon(Icons.Outlined.Clear, label, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
    }
}

internal fun favoriteArticleLikeText(item: BrowseItem): String {
    val like = item.raw.obj("stat").str("like", "0")
    return like.toLongOrNull()?.let(::shortCount) ?: like
}

internal fun favoriteCourseMarksText(item: BrowseItem): String =
    (item.raw["marks"] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        .joinToString("|")
