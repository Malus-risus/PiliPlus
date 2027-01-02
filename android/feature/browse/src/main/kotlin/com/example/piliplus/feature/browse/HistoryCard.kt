package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

internal data class HistoryProgress(val label: String, val fraction: Float?)

internal fun BrowseCardMetadata.historyProgress(): HistoryProgress? {
    if (durationSeconds == 0L) return null
    val seconds = progressSeconds?.toLong() ?: 0L
    if (seconds == -1L) return HistoryProgress("已看完", 1f)
    return HistoryProgress(
        "${browseDuration(seconds)}/${browseDuration(durationSeconds)}",
        if (seconds == 0L) null else (seconds.toFloat() / durationSeconds).coerceIn(0f, 1f),
    )
}

@Composable
internal fun RowScope.HistoryCard(item: BrowseItem, checked: Boolean) {
    val colors = MaterialTheme.colorScheme
    val metadata = item.metadata
    val business = item.arguments["business"]
    Box(Modifier.size(160.dp, 100.dp).clip(RoundedCornerShape(10.dp))) {
        AsyncImage(item.cover, null, Modifier.fillMaxSize().background(colors.inverseOnSurface.copy(alpha = .4f)),
            contentScale = ContentScale.Crop)
        if (metadata.badge.isNotEmpty()) {
            val gray = item.raw.number("is_fav") == 1L || (business == "live" && item.raw.number("live_status") != 1L)
            FeedBadge(metadata.badge, Modifier.align(Alignment.TopEnd).padding(6.dp), gray = gray)
        }
        metadata.historyProgress()?.let { progress ->
            FeedBadge(progress.label, Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 8.dp), gray = true)
            progress.fraction?.let { fraction ->
                LinearProgressIndicator(
                    progress = { fraction }, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp),
                    color = colors.primary, trackColor = colors.secondaryContainer, strokeCap = StrokeCap.Butt,
                    gapSize = 0.dp, drawStopIndicator = {},
                )
            }
        }
        LibrarySelectionMask(checked)
    }
    val spacing = Arrangement.spacedBy(2.dp)
    Column(Modifier.weight(1f).height(100.dp), verticalArrangement = spacing) {
        Column(Modifier.weight(1f), verticalArrangement = spacing) {
            Text(item.title, style = MaterialTheme.typography.bodyMedium, lineHeight = 20.sp, letterSpacing = .3.sp,
                maxLines = if (item.raw.number("videos") > 1) 1 else 2, overflow = TextOverflow.Ellipsis)
            val episode = item.raw.str("show_title")
            if (business == "pgc" && episode.isNotEmpty()) {
                Text(episode, color = colors.outline, fontSize = 13.sp, lineHeight = 16.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        val besideMenu = Modifier.padding(end = 32.dp)
        val label = MaterialTheme.typography.labelMedium
        if (metadata.ownerName.isNotEmpty()) {
            Text(metadata.ownerName, besideMenu, color = colors.outline, style = label,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(historyViewTime(item.raw.number("view_at")), besideMenu, color = colors.outline, style = label,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
