package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.data.AppPreferences
import kotlinx.serialization.json.JsonObject

internal data class ReplyPreviewData(
    val children: List<JsonObject>, val count: Long, val upReply: Boolean,
) {
    val visible get() = count > 0
    val hasMore get() = count > children.size
}

internal fun replyPreviewData(item: BrowseItem): ReplyPreviewData {
    val children = item.raw.list("replies")
    val count = item.raw.number("rcount", item.raw.number("count", children.size.toLong()))
    return ReplyPreviewData(children, count, item.raw.obj("reply_control").flag("up_reply") == true)
}

internal fun replyPreviewIsUp(child: JsonObject, item: BrowseItem): Boolean {
    if (child.obj("member").flag("is_up") == true) return true
    val owner = firstText(item.raw.str("up_mid"), item.arguments["upMid"].orEmpty())
    val member = child.obj("member")
    return owner.isNotBlank() && child.str("mid", member.str("mid")) == owner
}

@Composable
internal fun ReplyPreview(
    item: BrowseItem, preferences: AppPreferences, navigate: (String, Map<String, String>) -> Unit,
    onOpenThread: (String?) -> Unit, onMore: ((BrowseItem) -> Unit)?,
) {
    val data = replyPreviewData(item)
    if (!data.visible) return
    val colors = MaterialTheme.colorScheme
    val length = data.children.size + if (data.hasMore) 1 else 0
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(colors.inverseOnSurface)) {
        data.children.forEachIndexed { index, child ->
            val childItem = BrowseParsers.reply(child, item.arguments)
            val padding = when {
                length == 1 -> PaddingValues(start = 8.dp, top = 5.dp, end = 8.dp, bottom = 5.dp)
                index == 0 -> PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 4.dp)
                index == length - 1 -> PaddingValues(start = 8.dp, top = 4.dp, end = 8.dp, bottom = 8.dp)
                else -> PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            }
            val member = child.obj("member")
            val mid = member.str("mid", child.str("mid"))
            val isUp = replyPreviewIsUp(child, item)
            val prefix = buildAnnotatedString {
                withLink(LinkAnnotation.Clickable("reply-author-${childItem.id}", TextLinkStyles(SpanStyle(color = colors.primary))) {
                    if ((mid.toLongOrNull() ?: 0) > 0) navigate("member", mapOf("mid" to mid))
                }) { append(childItem.title) }
                if (isUp) {
                    append(" ")
                    withStyle(SpanStyle(color = colors.onPrimary, background = colors.primary, fontSize = 9.sp)) { append(" UP ") }
                    append(" ")
                }
                val root = child.str("root_str", child.str("root"))
                val parent = child.str("parent_str", child.str("parent"))
                if (root == parent) append(": ") else if (!isUp) append(" ")
            }
            Column(Modifier.fillMaxWidth().combinedClickable(
                onClickLabel = "回复 ${childItem.title}",
                onLongClickLabel = if (onMore != null) "更多" else null,
                onClick = { onOpenThread(childItem.id) },
                onLongClick = onMore?.let { more -> { more(childItem) } },
            ).padding(padding)) {
                ReplyDetailContent(childItem, navigate, preferences, maxLines = 2, prefix = prefix,
                    includeExtras = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
        if (data.hasMore) {
            Column(Modifier.fillMaxWidth().combinedClickable(onClickLabel = "查看全部回复", onClick = { onOpenThread(null) })
                .padding(start = 8.dp, top = if (length == 1) 6.dp else 5.dp, end = 8.dp, bottom = if (length == 1) 6.dp else 8.dp)) {
                Text(buildAnnotatedString {
                    if (data.upReply) withStyle(SpanStyle(color = colors.onSurface.copy(alpha = .85f))) { append("UP主等人 ") }
                    withStyle(SpanStyle(color = colors.primary)) { append("共${data.count}条回复") }
                }, fontSize = 12.sp)
            }
        }
    }
}
