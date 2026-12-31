package com.example.piliplus.feature.browse

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.feature.tools.DeepLinkTarget

private val noticeToken = Regex(
    """#\{([^}]*)\}\{([^}]*)\}|(?:https?://|www\.)[^\s\p{Z}\uFEFF/$.?#].[^\s\p{Z}\uFEFF]*|【(.*?)】|（([0-9]+)）""",
)
private val noticeBvid = Regex("BV1[1-9A-HJ-NP-Za-km-z]{9}")

private fun noticeVideo(id: String): DeepLinkTarget? {
    if (noticeBvid.matches(id)) return DeepLinkTarget("video", mapOf("bvid" to id))
    val aid = id.trim().toLongOrNull()?.takeIf { it > 0 } ?: return null
    val bvid = try { browseAvToBv(aid) } catch (_: IllegalArgumentException) { return null }
    return DeepLinkTarget("video", mapOf("aid" to aid.toString(), "bvid" to bvid))
}

private fun noticeLink(raw: String): DeepLinkTarget? {
    val value = raw.trim()
    val url = when {
        value.startsWith("//") -> "https:$value"
        "://" !in value -> "https://$value"
        else -> value
    }
    val target = replyLink(url) ?: return null
    // replyLink's external fallback upgrades HTTP for images. Keep the original notice URL.
    return if (target.route == "webview" && url.startsWith("http://")) {
        DeepLinkTarget("webview", mapOf("url" to url))
    } else target
}

internal fun systemNoticeSpans(content: String): List<ReplySpan> = buildList {
    var offset = 0
    for (match in noticeToken.findAll(content)) {
        if (offset < match.range.first) add(ReplySpan(content.substring(offset, match.range.first)))
        val (title, url, video, dynamic) = match.destructured
        when (match.value.first()) {
            '#' -> add(ReplySpan(title, noticeLink(url.replace("\"", ""))))
            '【' -> {
                val target = noticeVideo(video)
                if (target == null) add(ReplySpan(match.value)) else {
                    add(ReplySpan("【"))
                    add(ReplySpan(video, target))
                    add(ReplySpan("】"))
                }
            }
            '（' -> {
                add(ReplySpan("（"))
                add(ReplySpan("查看动态", DeepLinkTarget("dynamicDetail", mapOf("id" to dynamic))))
                add(ReplySpan("）"))
            }
            else -> add(ReplySpan("🔗网页链接", noticeLink(match.value)))
        }
        offset = match.range.last + 1
    }
    if (offset < content.length) add(ReplySpan(content.substring(offset)))
}

@Composable
internal fun SystemNoticeItem(
    item: BrowseItem,
    navigate: (String, Map<String, String>) -> Unit,
    onLongPress: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val spans = remember(item.content) { systemNoticeSpans(item.content) }
    val style = TextLinkStyles(SpanStyle(color = colors.primary))
    val message = buildAnnotatedString {
        spans.forEachIndexed { index, span ->
            val target = span.target
            if (target == null || span.text.isEmpty()) append(span.text) else {
                withLink(LinkAnnotation.Clickable(index.toString(), style) {
                    navigate(target.route.removePrefix("/"), target.arguments)
                }) { append(span.text) }
            }
        }
    }
    val longPress by rememberUpdatedState(onLongPress)
    val haptic = LocalHapticFeedback.current
    val interactions = remember { MutableInteractionSource() }
    val padding = PaddingValues(start = 16.dp, end = 24.dp, top = 8.dp, bottom = 8.dp)
    Column(
        Modifier.fillMaxWidth()
            .semantics(mergeDescendants = true) {
                onLongClick {
                    longPress()
                    true
                }
            }
            .indication(interactions, LocalIndication.current)
            .pointerInput(item) {
                awaitEachGesture {
                    // Inline links consume down. Intercept release only after a long press wins.
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val press = PressInteraction.Press(down.position)
                    interactions.tryEmit(press)
                    try {
                        if (awaitLongPressOrCancellation(down.id) == null) return@awaitEachGesture
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        longPress()
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        interactions.tryEmit(PressInteraction.Release(press))
                    }
                }
            }
            .padding(padding).consumeWindowInsets(padding)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        Text(item.title, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
        Spacer(Modifier.height(4.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, fontSize = 14.sp, color = colors.onSurface.copy(alpha = .85f))
        Spacer(Modifier.height(5.dp))
        Text(item.raw.str("time_at", "null"), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium,
            fontSize = 13.sp, color = colors.outline, textAlign = TextAlign.Right,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
