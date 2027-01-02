package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.piliplus.core.designsystem.PiliPlusTheme
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

private fun JsonObject.blockedText(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private val thumbnailSuffix = Regex("""(@(?:\d+[a-z]_?)*)(\..*)?$""", RegexOption.IGNORE_CASE)
private val imageExtension = Regex("""\.(jpg|jpeg|png|webp|gif|avif)$""", RegexOption.IGNORE_CASE)

@Composable
private fun blockedThumbnail(src: String?, buttonIcon: Boolean = false): String? {
    val url = replyImage(src.orEmpty()) ?: return null
    if (buttonIcon && !imageExtension.containsMatchIn(url)) return url
    val quality = maxOf(1, LocalArticleImageQuality.current)
    val match = thumbnailSuffix.find(url) ?: return "$url@${quality}q.webp"
    val (options, suffix) = match.destructured
    return url.replaceRange(match.range, "${options}_${quality}q" + suffix.ifEmpty { ".webp" })
}

@Composable
internal fun ArticleBlockedContent(blocked: JsonObject, openLink: (String) -> Unit) {
    val type = blocked["blocked_type"] as? JsonPrimitive
    val square = if (type?.isString == true) {
        val number = type.content.trim().removePrefix("+")
        if (number.startsWith("0x", ignoreCase = true)) number.drop(2).toIntOrNull(16) == 1
        else number.toIntOrNull() == 1
    } else {
        type?.doubleOrNull?.let { it >= 1.0 && it < 2.0 } == true
    }
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .5f
    val body = MaterialTheme.typography.bodyMedium
    Layout(content = {
        (blocked["bg_img"] as? JsonObject)?.let { background ->
            val border = if (dark) colors.surfaceContainerHighest else colors.surfaceContainerHigh
            AsyncImage(
                model = blockedThumbnail(background.blockedText("img_day")), contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.layoutId("background").drawBehind {
                    val stroke = .8.dp.toPx()
                    inset(stroke / 2) {
                        drawRoundRect(border, cornerRadius = CornerRadius(6.dp.toPx() - stroke / 2), style = Stroke(stroke))
                    }
                },
            )
        }
        (blocked["icon"] as? JsonObject)?.let { icon ->
            BlockedIcon(icon.blockedText(if (dark) "img_dark" else "img_day"), Modifier.layoutId("icon"))
        }
        DisableSelection {
            if (!square) blocked.blockedText("title")?.let {
                Text(it, Modifier.layoutId("title"), style = body, color = colors.onSurface)
            }
            blocked.blockedText("hint_message")?.let {
                Text(
                    it, Modifier.layoutId("hint"), color = colors.outline,
                    textAlign = if (square) TextAlign.Center else null,
                    style = if (square) body else body.copy(fontSize = 13.sp, lineHeight = 1.43.em),
                )
            }
            (blocked["button"] as? JsonObject)?.let { button ->
                BlockedButton(button, square, openLink)
            }
        }
    }) { children, constraints ->
        fun slot(id: String) = children.firstOrNull { it.layoutId == id }
        val available = constraints.maxWidth
        val width = when {
            !constraints.hasBoundedWidth -> 400.dp.roundToPx()
            !square || available <= 255.dp.toPx() -> available
            else -> minOf(400.dp.toPx(), available * .8f).roundToInt()
        }
        val padding = 12.dp.roundToPx()
        val gap = 8.dp.roundToPx()
        val iconSize = if (square) maxOf(40.dp.toPx(), width / 7f).roundToInt() else 42.dp.roundToPx()
        val icon = slot("icon")?.measure(Constraints.fixed(iconSize, iconSize))
        val button = slot("button")?.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val start = padding + if (!square && icon != null) icon.width + gap else 0
        val end = padding + if (!square && button != null) button.width + gap else 0
        val textWidth = (width - start - end).coerceAtLeast(0)
        val textBounds = if (square) Constraints(maxWidth = textWidth) else Constraints.fixedWidth(textWidth)
        val title = slot("title")?.measure(textBounds)
        val hint = slot("hint")?.measure(textBounds)
        val hintGap = if (hint == null) 0 else if (square) 5.dp.roundToPx() else 2.dp.roundToPx()
        val textHeight = (title?.height ?: 0) + hintGap + (hint?.height ?: 0)
        val height = if (square) width else {
            // DynBlockedLayout uses the button's aspect ratio in logical pixels, even for a button alone.
            val ratio = if (button != null && button.height > 0) button.width.toFloat() / button.height else 0f
            2 * padding + maxOf(icon?.height ?: 0, textHeight, ratio.dp.roundToPx())
        }
        val background = slot("background")?.measure(Constraints.fixed(width, height))
        layout(constraints.constrainWidth(width), constraints.constrainHeight(height)) {
            background?.place(0, 0)
            if (square) {
                val iconHeight = icon?.height ?: 0
                val buttonHeight = if (button == null) 0 else gap + button.height
                val top = (height - iconHeight - textHeight - buttonHeight) / 2
                icon?.place((width - icon.width) / 2, top)
                hint?.place((width - hint.width) / 2, top + iconHeight + hintGap)
                button?.place((width - button.width) / 2, top + iconHeight + textHeight + gap)
            } else {
                val top = (height - textHeight) / 2
                icon?.place(padding, (height - icon.height) / 2)
                title?.place(start, top)
                hint?.place(start, top + if (title == null) 0 else title.height + hintGap)
                button?.place(width - padding - button.width, (height - button.height) / 2)
            }
        }
    }
}

@Composable
private fun BlockedIcon(src: String?, modifier: Modifier, buttonIcon: Boolean = false) {
    var previous by remember { mutableStateOf<Painter?>(null) }
    AsyncImage(
        model = blockedThumbnail(src, buttonIcon), contentDescription = null, modifier = modifier,
        contentScale = ContentScale.Fit, colorFilter = if (buttonIcon) ColorFilter.tint(Color.White) else null,
        placeholder = previous, onSuccess = { previous = it.painter },
    )
}

@Composable
private fun BlockedButton(button: JsonObject, square: Boolean, openLink: (String) -> Unit) {
    val device = LocalViewConfiguration.current
    val compact = remember(device) {
        object : ViewConfiguration by device {
            override val minimumTouchTargetSize = DpSize.Zero
        }
    }
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 3f)
    val horizontal = if (!square) 10.dp else if (scale <= 2f) (36 - 12 * scale).dp else (24 - 6 * scale).dp
    val jumpUrl = button.blockedText("jump_url")
    CompositionLocalProvider(LocalViewConfiguration provides compact) {
        Row(
            modifier = Modifier.layoutId("button")
                .clip(if (square) CircleShape else RoundedCornerShape(6.dp))
                .background(PiliPlusTheme.colors.btnColor)
                .clickable(interactionSource = null, indication = ripple(color = Color.White), role = Role.Button) {
                    if (!jumpUrl.isNullOrEmpty()) openLink(jumpUrl)
                }
                .sizeIn(minWidth = if (square) 64.dp else 48.dp, minHeight = if (square) 30.dp else 28.dp)
                .padding(horizontal = horizontal),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            button.blockedText("icon")?.takeIf { it.isNotEmpty() }?.let {
                BlockedIcon(it, Modifier.height(16.dp), buttonIcon = true)
            }
            Text(button.blockedText("text").orEmpty(), color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
    }
}
