package com.example.piliplus

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun MineShelf(
    tab: MineTab,
    section: MineSection,
    images: MineImages,
    onDetail: () -> Unit,
    onRefresh: () -> Unit,
    onMore: () -> Unit,
    onOpen: (MineCard) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column {
        Box(Modifier.fillMaxWidth().height(20.dp), contentAlignment = Alignment.Center) {
            HorizontalDivider(color = colors.outline.copy(alpha = .1f))
        }
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onDetail)
                .padding(start = 26.dp, end = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${tab.title}  ", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            section.count?.let { Text("$it  ", fontSize = 13.sp, color = colors.secondary) }
            Icon(Icons.Filled.ArrowForwardIos, null, Modifier.size(18.dp), tint = colors.secondary)
            Spacer(Modifier.weight(1f))
            MineButton("刷新", onRefresh, Modifier.size(48.dp)) {
                Icon(Icons.Default.Refresh, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
            }
        }
        if (section.error != null) {
            Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                Text(section.error, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            }
        } else key(section.scrollReset) {
            LazyRow(
                modifier = Modifier.fillMaxWidth().height(180.dp).testTag("mine-row-${tab.name}"),
                contentPadding = PaddingValues(start = 20.dp, top = 10.dp, end = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                itemsIndexed(section.cards) { index, card ->
                    if (index == section.cards.lastIndex && !section.end) {
                        LaunchedEffect(section.page) { onMore() }
                    }
                    MineShelfCard(tab, card, images) { onOpen(card) }
                }
            }
        }
    }
}

@Composable
private fun MineShelfCard(tab: MineTab, card: MineCard, images: MineImages, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val favorite = tab == MineTab.FAVORITE
    Column(
        Modifier.width(180.dp).fillMaxHeight().clickable(
            interactionSource = null, indication = null, role = Role.Button, onClick = open,
        ),
    ) {
        Box(Modifier.fillMaxWidth().height(110.dp)) {
            if (favorite) {
                Spacer(Modifier.matchParentSize().offset(6.dp, (-8).dp)
                    .background(colors.inverseOnSurface.copy(alpha = .4f), RoundedCornerShape(12.dp)))
            }
            MineImage(card.cover, images, Modifier.matchParentSize())
            card.badge?.let {
                MineLabel(it, card.badgeStyle, Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp))
            }
            card.time?.let {
                val bottom = if (tab == MineTab.LATER && card.progress == null) 6.dp else 8.dp
                MineLabel(it, MineBadge.GRAY, Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = bottom))
            }
            card.progress?.let {
                Box(Modifier.matchParentSize().clip(RoundedCornerShape(10.dp))) {
                    MineProgress(it, colors.primary, colors.secondaryContainer,
                        Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            " ${card.title}", style = MaterialTheme.typography.bodyMedium, lineHeight = 19.88.sp,
            letterSpacing = .3.sp, maxLines = if (favorite) 1 else 2, overflow = TextOverflow.Ellipsis,
        )
        card.subtitle?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = colors.outline) }
    }
}

@Composable
private fun MineLabel(text: String, badge: MineBadge, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val (background, foreground) = when (badge) {
        MineBadge.PRIMARY -> colors.primary to colors.onPrimary
        MineBadge.GRAY -> Color(0x73000000) to Color.White
        MineBadge.ERROR -> if (colors.surface.luminance() < .5f) {
            colors.errorContainer to colors.onErrorContainer
        } else colors.error to colors.onError
    }
    // PBadge's transparent 1 dp border sits outside its 3 x 2 dp padding.
    Text(
        text, modifier.background(background, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 3.dp),
        color = foreground, fontSize = 11.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold,
        letterSpacing = 0.sp,
    )
}
