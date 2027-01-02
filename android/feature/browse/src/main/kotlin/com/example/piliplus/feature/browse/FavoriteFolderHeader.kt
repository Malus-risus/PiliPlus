package com.example.piliplus.feature.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FavoriteFolderHeader(
    folder: BrowseItem,
    owner: Boolean,
    loaded: Boolean,
    busy: Boolean,
    onFavorite: () -> Unit,
    onMember: (Long) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(110.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box {
            AsyncImage(
                model = folder.cover,
                contentDescription = "封面",
                modifier = Modifier.size(176.dp, 110.dp).clip(RoundedCornerShape(10.dp)),
                contentScale = ContentScale.Crop,
            )
            if (!owner && loaded) {
                val favorite = folder.raw.number("fav_state") == 1L
                val label = if (favorite) "取消收藏" else "收藏"
                TooltipBox(
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp),
                    positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                    tooltip = { PlainTooltip { Text(label) } },
                    state = rememberTooltipState(),
                ) {
                    FilledIconButton(
                        onClick = onFavorite,
                        enabled = !busy,
                        modifier = Modifier.size(28.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = if (favorite) colors.secondaryContainer else colors.inverseOnSurface,
                            contentColor = if (favorite) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        ),
                    ) {
                        Icon(
                            if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = label,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
        if (folder.title.isNotEmpty()) {
            val mid = folder.raw.obj("upper").number("mid")
            val detailStyle = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 12.5.sp, lineHeight = 12.5.sp, color = colors.outline,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    folder.title, Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    folder.metadata.ownerName, Modifier.clickable(enabled = mid > 0) { onMember(mid) },
                    style = MaterialTheme.typography.bodyMedium, color = colors.primary,
                )
                Spacer(Modifier.height(4.dp))
                if (folder.content.isNotEmpty()) {
                    Text(folder.content, style = detailStyle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                }
                Text(folder.subtitle, style = detailStyle)
            }
        }
    }
}
