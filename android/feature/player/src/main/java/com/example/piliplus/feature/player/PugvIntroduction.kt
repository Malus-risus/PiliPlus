package com.example.piliplus.feature.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PugvIntroduction(
    detail: JsonObject,
    favorited: Boolean,
    onFavorite: (() -> Unit)?,
    onUploader: (Long) -> Unit,
    image: @Composable (String, Modifier, Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val cover = detail.text("cover")
    var preview by remember(cover) { mutableStateOf(false) }
    if (preview) PlayerArtwork(cover) { preview = false }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box {
            image(cover, Modifier.size(115.dp, 153.dp)
                .clickable(enabled = cover.isNotEmpty(), role = Role.Button, onClickLabel = "封面") { preview = true }, false)
            val label = if (favorited) "取消收藏" else "收藏"
            TooltipBox(
                positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                tooltip = { PlainTooltip { Text(label) } },
                state = rememberTooltipState(),
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
            ) {
                FilledIconButton(
                    onClick = { onFavorite?.invoke() },
                    enabled = onFavorite != null,
                    modifier = Modifier.size(28.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = if (favorited) colors.secondaryContainer else colors.inverseOnSurface,
                        contentColor = if (favorited) colors.onSecondaryContainer else colors.onSurfaceVariant,
                    ),
                ) {
                    Icon(if (favorited) Icons.Rounded.Star else Icons.Rounded.StarBorder, label, Modifier.size(26.dp))
                }
            }
        }
        Column(Modifier.weight(1f)) {
            val cooperators = detail.objects("cooperators")
            val authors = cooperators.ifEmpty { listOf(detail.obj("up_info")) }.filter { it.number("mid") > 0 }
            if (authors.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(25.dp)) {
                    authors.forEach { author ->
                        Row(Modifier.clickable(role = Role.Button) { onUploader(author.number("mid")) },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            image(author.text("avatar"), Modifier.size(35.dp), true)
                            Column {
                                Text(author.text(if (cooperators.isEmpty()) "uname" else "nick_name"))
                                if (cooperators.isNotEmpty() && author.text("role").isNotEmpty()) {
                                    Text(author.text("role"), color = colors.outline, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            Text(detail.text("title"), fontSize = 16.sp)
            val subtitle = detail.text("subtitle")
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(5.dp))
                Text(subtitle, fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
        }
    }
}
