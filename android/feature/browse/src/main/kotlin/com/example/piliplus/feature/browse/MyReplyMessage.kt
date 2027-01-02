package com.example.piliplus.feature.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.piliplus.feature.tools.DeepLinkParser
import com.example.piliplus.feature.tools.DeepLinkTarget
import kotlinx.serialization.json.JsonObject

internal data class ReplySpan(
    val text: String, val target: DeepLinkTarget? = null, val image: String? = null, val size: Int = 0,
)

private val webLink = Regex("https?://[-A-Za-z0-9+&@#/%?=~_|!:,.;]+[-A-Za-z0-9+&@#/%=~_|]")
private val voteToken = Regex("""\{vote:[0-9]+\}""")

internal fun replyLink(value: String): DeepLinkTarget? {
    if (value.isBlank() || value.startsWith("piliplus:", true)) return null
    return DeepLinkParser.parse(value) ?: replyImage(value)?.let { DeepLinkTarget("webview", mapOf("url" to it)) }
}

internal fun replySpans(content: JsonObject, control: JsonObject, wordSearch: Boolean): List<ReplySpan> {
    val message = content.str("message")
    val emotes = content.obj("emotes")
    val topics = content.obj("topics")
    val mentions = content.obj("atNameToMid")
    val urls = content.obj("urls")
    val tokens = emotes.keys + topics.keys.map { "#$it#" } + mentions.keys.map { "@$it" } + urls.keys
    val pattern = Regex((tokens.filter(String::isNotEmpty).map(Regex::escape) + listOf(voteToken.pattern, webLink.pattern)).joinToString("|"))
    val used = mutableSetOf<String>()
    val result = mutableListOf<ReplySpan>()
    var offset = 0
    var note: ReplySpan? = null
    for (match in pattern.findAll(message)) {
        val key = match.value
        if (match.range.first > offset) result += ReplySpan(message.substring(offset, match.range.first))
        offset = match.range.last + 1
        val name = key.drop(1)
        val topic = key.removeSurrounding("#")
        when {
            key in emotes -> {
                val emote = emotes.obj(key)
                val image = firstText(emote.str("webpUrl"), emote.str("gifUrl"), emote.str("url"))
                result += ReplySpan(key, replyLink(emote.str("jumpUrl")), replyImage(image),
                    emote.number("size").coerceIn(1, 4).toInt() * 20)
            }
            key.startsWith('@') && mentions.number(name) > 0 -> result += ReplySpan(key,
                DeepLinkTarget("member", mapOf("mid" to mentions.str(name))))
            voteToken.matches(key) -> {
                val vote = content.obj("vote")
                result += ReplySpan("投票: " + vote.str("title"), DeepLinkTarget("vote", mapOf("voteId" to vote.str("id"))))
            }
            key in urls && used.add(key) -> {
                val url = urls.obj(key)
                val search = url.obj("extra").flag("isWordSearch") == true
                val title = url.str("title", key)
                when {
                    search && !wordSearch -> result += ReplySpan(key)
                    url.str("clickReport").startsWith("{\"cvid") -> note = ReplySpan("[笔记] ", replyLink(key))
                    else -> {
                        val target = if (search && url.str("appUrlSchema").isNotEmpty())
                            DeepLinkTarget("searchResult", mapOf("keyword" to title)) else replyLink(key)
                        replyImage(url.str("prefixIcon"))?.let { result += ReplySpan("图标", target, it, 19) }
                        result += ReplySpan(title, target)
                    }
                }
            }
            topic in topics -> result += ReplySpan(key, DeepLinkTarget("searchResult", mapOf("keyword" to topic)))
            webLink.matches(key) -> result += ReplySpan(key, replyLink(key))
            else -> result += ReplySpan(key)
        }
    }
    if (offset < message.length) result += ReplySpan(message.substring(offset))
    if (note == null && control.flag("isNote") == true && control.flag("isNoteV2") == true) {
        val rich = content.obj("richText")
        val target = replyLink(rich.textAt("note", "clickUrl")) ?: rich.textAt("opus", "opusId").takeIf(String::isNotBlank)?.let {
            DeepLinkTarget("article", mapOf("type" to "opus", "id" to it))
        }
        note = ReplySpan("[笔记] ", target)
    }
    if (note != null) result.add(0, note)
    return result
}

@Composable
internal fun MyReplyMessage(
    content: JsonObject, control: JsonObject, wordSearch: Boolean, enableEmoteTooltip: Boolean,
    navigate: (String, Map<String, String>) -> Unit, maxLines: Int = Int.MAX_VALUE,
    prefix: AnnotatedString = AnnotatedString(""), overflow: TextOverflow = TextOverflow.Clip,
) {
    val spans = remember(content, control, wordSearch) { replySpans(content, control, wordSearch) }
    val inline = mutableMapOf<String, InlineTextContent>()
    val primary = MaterialTheme.colorScheme.primary
    val style = TextLinkStyles(style = SpanStyle(color = primary))
    val message = buildAnnotatedString {
        append(prefix)
        if (control.flag("isUpTop") == true) withStyle(SpanStyle(color = primary, fontSize = 9.sp)) { append("TOP ") }
        spans.forEachIndexed { index, span ->
            val target = span.target
            val id = index.toString()
            fun open() { if (target != null) navigate(target.route.removePrefix("/"), target.arguments) }
            when {
                span.image != null -> {
                    appendInlineContent(id, span.text)
                    inline[id] = InlineTextContent(Placeholder(span.size.sp, span.size.sp, PlaceholderVerticalAlign.Center)) {
                        val image = Modifier.fillMaxSize()
                        if (span.size == 19) {
                            AsyncImage(span.image, span.text, image.clickable { open() })
                            return@InlineTextContent
                        }
                        if (!enableEmoteTooltip) {
                            AsyncImage(span.image, span.text, image)
                            return@InlineTextContent
                        }
                        var show by remember { mutableStateOf(false) }
                        Box {
                            AsyncImage(span.image, span.text, image.clickable { show = true })
                            DropdownMenu(expanded = show, onDismissRequest = { show = false }) {
                                Column(Modifier.padding(horizontal = 8.dp).clickable(enabled = target != null) {
                                    show = false; open()
                                }, horizontalAlignment = Alignment.CenterHorizontally) {
                                    AsyncImage(span.image, null, Modifier.size(80.dp))
                                    Text(span.text + if (target != null) " 〉" else "", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
                target != null -> withLink(LinkAnnotation.Clickable(id, style) { open() }) { append(span.text) }
                else -> append(span.text)
            }
        }
    }
    val preview = prefix.isNotEmpty()
    Text(message, inlineContent = inline, fontSize = 14.sp, lineHeight = if (preview) 22.4.sp else 24.5.sp,
        color = if (preview) MaterialTheme.colorScheme.onSurface.copy(alpha = .85f) else LocalContentColor.current,
        maxLines = maxLines, overflow = overflow)
}
