package com.example.piliplus.feature.browse

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Subtitles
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun FavoriteMediaCard(
    item: BrowseItem,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val body = MaterialTheme.typography.bodyMedium
    val metadata = item.metadata
    val type = item.raw.number("type")
    val audio = type == 12L
    val ogv = type == 24L
    val badge = if (audio) "音频" else item.raw.textAt("ogv", "type_name")
    val intro = item.raw.str("intro")
    val date = browsePubdate(item.raw.str("fav_time").toLongOrNull())
    val owner = item.raw.obj("upper").str("name", "null")
    val detail = onClick != null
    val checked = detail && selected
    val gestures = if (onClick != null) Modifier.combinedClickable(
        role = Role.Button,
        onClickLabel = if (checked) "取消选择" else null,
        onClick = onClick,
        onLongClick = onLongClick,
    ) else Modifier
    val selectionSemantics = if (checked) Modifier.semantics { this.selected = true } else Modifier
    Row(
        modifier.fillMaxWidth().height(110.dp).then(gestures).then(selectionSemantics)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(160.dp, 100.dp).clip(RoundedCornerShape(10.dp))) {
            AsyncImage(
                model = item.cover,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().background(colors.inverseOnSurface.copy(alpha = .4f)),
                contentScale = ContentScale.Crop,
            )
            FeedBadge(
                browseDuration(metadata.durationSeconds),
                Modifier.align(Alignment.BottomEnd).padding(6.dp),
                gray = true,
            )
            if (badge.isNotEmpty()) {
                FeedBadge(badge, Modifier.align(Alignment.TopEnd).padding(6.dp), gray = audio)
            }
            if (detail) FavoriteMediaSelectionMask(checked)
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    item.title, style = body, letterSpacing = 0.3.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (ogv && intro.isNotEmpty()) {
                    Text(
                        intro, style = body, color = colors.outline, fontSize = 13.sp, lineHeight = 18.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "$date $owner", style = body, color = colors.outline, fontSize = 12.sp, lineHeight = 12.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (!ogv) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FeedStat(Icons.Outlined.PlayCircleOutline, "播放", metadata.views)
                        FeedStat(Icons.Outlined.Subtitles, "弹幕", metadata.danmaku)
                    }
                }
            }
            if (detail && onRemove != null) {
                TooltipBox(
                    modifier = Modifier.align(Alignment.BottomEnd).offset(y = 8.dp),
                    positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                    tooltip = { PlainTooltip { Text("取消收藏") } },
                    state = rememberTooltipState(),
                ) {
                    IconButton(onClick = onRemove, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Outlined.Clear, "取消收藏", Modifier.size(18.dp), tint = colors.outline)
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteMediaSelectionMask(selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    val opacity by animateFloatAsState(if (selected) 1f else 0f, tween(200, easing = LinearEasing))
    val scale by animateFloatAsState(
        if (selected) 1f else 0f, tween(250, easing = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)),
    )
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = opacity }.background(Color.Black.copy(alpha = .6f)),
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
