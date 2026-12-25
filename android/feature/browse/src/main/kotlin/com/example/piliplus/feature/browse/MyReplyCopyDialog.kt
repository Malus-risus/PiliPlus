package com.example.piliplus.feature.browse

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.replyFilterAddition
import com.example.piliplus.core.designsystem.AlertDialog
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.feature.tools.DeepLinkTarget
import kotlinx.serialization.json.JsonObject

private val selectionScheme = Regex("""^[a-zA-Z0-9_-]+://\S""")

internal fun replySelectionTarget(text: String): DeepLinkTarget? = when {
    text.isEmpty() -> null
    selectionScheme.containsMatchIn(text) -> replyLink(text)
    else -> DeepLinkTarget("searchResult", mapOf("keyword" to text))
}

@Composable
internal fun MyReplyCopyDialog(
    content: JsonObject, preferences: AppPreferences, dismiss: () -> Unit,
    navigate: (String, Map<String, String>) -> Unit, addFilter: (String, String) -> Unit, notice: (String) -> Unit,
) {
    val emotes = content.obj("emotes")
    var showEmotes by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<String, String>?>(null) }
    val handler = LocalUriHandler.current
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val selection = rememberSelectionState()
        val actions = Modifier.appendTextContextMenuComponents {
            if (emotes.isNotEmpty()) item("reply-emotes", if (showEmotes) "文本" else "表情") {
                close()
                selection.clear()
                showEmotes = !showEmotes
            }
            val text = selection.selectedTexts.joinToString("") { it.text }
            if (text.isNotEmpty()) {
                item("reply-launch", if (selectionScheme.containsMatchIn(text)) "打开" else "站内搜索") {
                    close()
                    selection.clear()
                    val target = replySelectionTarget(text)
                    if (target == null) {
                        notice("Could not launch $text")
                    } else {
                        val route = target.route.removePrefix("/")
                        val url = target.arguments["url"]
                        if (route == "webview" && url != null && preferences.bool("openInBrowser")) {
                            try { handler.openUri(url) } catch (_: IllegalArgumentException) { notice("Could not launch $text") }
                        } else {
                            if (route == "searchResult") dismiss()
                            navigate(route, target.arguments)
                        }
                    }
                }
                item("reply-filter", "加入过滤") {
                    close()
                    pending = preferences.banWordForReply to text
                }
            }
        }
        Surface(Modifier.padding(horizontal = 40.dp, vertical = 24.dp).width(380.dp),
            shape = RoundedCornerShape(28.dp), color = PiliPlusTheme.surfaces.dialogBackgroundColor) {
            SelectionContainer(state = selection, modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp).then(actions)) {
                val images = mutableMapOf<String, InlineTextContent>()
                val body = buildAnnotatedString {
                    if (!showEmotes) append(content.str("message")) else emotes.keys.forEachIndexed { i, name ->
                        val emote = emotes.obj(name)
                        val url = emote.str("url")
                        val size = (emote.number("size").coerceIn(1, 4).toInt() * 25).sp
                        if (i != 0) append("\n\n")
                        replyImage(url)?.let { src ->
                            appendInlineContent(name)
                            images[name] = InlineTextContent(Placeholder(size, size, PlaceholderVerticalAlign.AboveBaseline)) {
                                AsyncImage(src, name, Modifier.fillMaxSize())
                            }
                        }
                        append("\n$name\n$url")
                    }
                }
                Text(body, Modifier.verticalScroll(rememberScrollState()), inlineContent = images, fontSize = 15.sp, lineHeight = 25.5.sp)
            }
        }
    }
    pending?.let { (before, selected) ->
        AlertDialog(onDismissRequest = { pending = null }, title = { Text("是否确认评论过滤的变更：") }, text = {
            Text(buildAnnotatedString {
                append(before)
                withStyle(SpanStyle(color = Color(0xff4caf50), fontWeight = FontWeight.Bold)) {
                    append(replyFilterAddition(before, selected))
                }
            }, Modifier.verticalScroll(rememberScrollState()))
        }, dismissButton = {
            TextButton({ pending = null }) { Text("取消", color = MaterialTheme.colorScheme.outline) }
        }, confirmButton = {
            TextButton({ pending = null; addFilter(before, selected) }) { Text("确认") }
        })
    }
}
