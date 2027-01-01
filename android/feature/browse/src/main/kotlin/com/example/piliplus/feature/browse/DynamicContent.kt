package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.JsonObject

@Composable
internal fun DynamicContent(
    item: BrowseItem,
    detail: Boolean,
    navigate: (String, Map<String, String>) -> Unit,
    showMore: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val modules = item.raw.obj("modules")
    val dispute = modules.obj("module_dispute")
    val warning = dispute.str("title")
    if (warning.isNotEmpty()) {
        val target = browseUrlDestination(dispute.str("jump_url"))
        val open = if (target == null) Modifier else Modifier.clickable {
            val (route, args) = target
            navigate(route, if (route == "webview") args + ("inApp" to "true") else args)
        }
        val alpha = if (colors.surface.luminance() < .5f) .7f else .5f
        Row(Modifier.fillMaxWidth().background(colors.secondaryContainer.copy(alpha = alpha), RoundedCornerShape(6.dp))
            .then(open).padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Rounded.Warning, null, Modifier.size(15.dp), tint = colors.onSecondaryContainer)
            Text(warning, fontSize = 13.sp, lineHeight = 13.sp, color = colors.onSecondaryContainer)
        }
    }
    val topic = modules.obj("module_dynamic").obj("topic")
    val size = if (detail) 16.sp else 15.sp
    val name = topic.str("name")
    val id = topic.str("id")
    if (name.isNotEmpty() && (id.toLongOrNull() ?: 0) > 0) {
        Row(Modifier.clickable { navigate("topic", mapOf("id" to id, "name" to name)) },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Outlined.Tag, null, Modifier.size(18.dp), tint = colors.primary)
            Text(name, color = colors.primary, fontSize = size)
        }
    }
    if (item.content.isBlank()) return
    if (detail) {
        SelectionContainer { Text(item.content, fontSize = size) }
    } else {
        var overflow by remember(item.content) { mutableStateOf(false) }
        Column {
            Text(item.content, fontSize = size, maxLines = 6, onTextLayout = { overflow = it.didOverflowHeight })
            if (overflow) Text("查看更多", Modifier.clickable(onClick = showMore), color = colors.primary, fontSize = size)
        }
    }
}

@Composable
internal fun DynamicInteraction(modules: JsonObject, navigate: (String, Map<String, String>) -> Unit) {
    val items = modules.obj("module_interaction").list("items")
    if (items.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Column(Modifier.drawBehind {
        drawRect(colors.outline.copy(alpha = .3f), size = Size(1.5.dp.toPx(), size.height))
    }.padding(start = 9.5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        items.forEach { interaction ->
            val text = buildAnnotatedString {
                interaction.obj("desc").list("rich_text_nodes").forEach { node ->
                    val label = node.str("orig_text")
                    val mid = node.str("rid")
                    if (node.str("type") == "RICH_TEXT_NODE_TYPE_AT" && (mid.toLongOrNull() ?: 0) > 0) {
                        withLink(LinkAnnotation.Clickable("member-$length", linkInteractionListener = {
                            navigate("member", mapOf("mid" to mid))
                        })) { append(label) }
                    } else withStyle(SpanStyle(color = colors.onSurfaceVariant)) { append(label) }
                }
            }
            if (text.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val comment = interaction.number("type") == 1L
                Icon(if (comment) Icons.Outlined.ChatBubbleOutline else Icons.Outlined.ThumbUp,
                    null, Modifier.padding(top = 2.dp).size(13.dp), tint = colors.outline)
                Text(text, fontSize = 13.sp, lineHeight = 16.9.sp)
            }
        }
    }
}
