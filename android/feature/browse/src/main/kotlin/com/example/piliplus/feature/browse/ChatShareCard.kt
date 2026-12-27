package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val chatShareImageShape = RoundedCornerShape(10.dp)
private val chatShareClockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val chatShareDateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)

@Composable
internal fun ChatShareCard(
    card: ChatShareContent,
    onOpen: () -> Unit,
    coverImage: @Composable (String, Modifier, Shape) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val textColor = if (card.isOwner) colors.onSecondaryContainer else colors.onSurface
    val body = MaterialTheme.typography.bodyMedium
    val title = body.copy(
        fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp, lineHeight = 1.5.em,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Proportional, LineHeightStyle.Trim.None),
    )
    Column(Modifier.fillMaxWidth()) {
        Text(chatShareTime(card.timestampSeconds),
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp, bottom = 18.dp),
            style = body, color = colors.outline)
        Box(Modifier.fillMaxWidth(), contentAlignment = if (card.isOwner) Alignment.CenterEnd else Alignment.CenterStart) {
            val shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp,
                bottomStart = if (card.isOwner) 16.dp else 6.dp, bottomEnd = if (card.isOwner) 6.dp else 16.dp)
            Column(Modifier.widthIn(max = 300.dp)
                .background(if (card.isOwner) colors.secondaryContainer else colors.inverseOnSurface, shape)
                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
                horizontalAlignment = if (card.isOwner) Alignment.End else Alignment.Start,
            ) {
                Column(Modifier.clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onOpen)) {
                    coverImage(card.thumb, Modifier.size(220.dp, 123.75.dp), chatShareImageShape)
                    Spacer(Modifier.height(6.dp))
                    Text(card.title, style = title, color = textColor)
                    card.headline?.let {
                        Spacer(Modifier.height(1.dp))
                        Text(it, style = title, color = textColor)
                    }
                    card.authorLine?.let {
                        Spacer(Modifier.height(1.dp))
                        Text(it, style = title.copy(fontWeight = FontWeight.Normal, fontSize = 12.sp),
                            color = textColor.copy(alpha = 0.6f))
                    }
                }
                Spacer(Modifier.height(2.dp))
                if (card.revoked) Text("  已撤回", style = MaterialTheme.typography.labelSmall, color = colors.onErrorContainer)
                if (card.autoReply) {
                    Box(Modifier.fillMaxWidth().height(10.dp), contentAlignment = Alignment.Center) {
                        HorizontalDivider(thickness = 1.dp, color = colors.outline.copy(alpha = 0.2f))
                    }
                    Text("此条消息为自动回复", style = MaterialTheme.typography.labelMedium, color = colors.outline)
                }
            }
        }
    }
}

internal fun chatShareTime(seconds: Long, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): String {
    if (seconds == 0L) return ""
    val date = runCatching { Instant.ofEpochSecond(seconds).atZone(zone) }.getOrNull() ?: return ""
    return when (date.toLocalDate()) {
        today -> chatShareClockFormat.format(date)
        today.minusDays(1) -> "昨天 " + chatShareClockFormat.format(date)
        else -> chatShareDateFormat.format(date)
    }
}
