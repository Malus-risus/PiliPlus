package com.example.piliplus.feature.browse

import android.text.Html
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision

// The shared article API supplies openLink, but Flutter's HTML anchors only change text styling.
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun ArticleHtmlContent(
    html: String,
    openLink: (String) -> Unit,
    openImage: (List<String>, Int) -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val blocks = remember(html, primary) {
        val body = articleBody(html)
        val elements = body.children.filter { it.tag != "#text" }
        elements.ifEmpty { listOf(body) }.map { HtmlFlow(primary).render(it) }
    }
    SelectionContainer {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (block in blocks) Column {
                for (paragraph in block) ArticleHtmlParagraph(paragraph, openImage)
            }
        }
    }
}

private data class HtmlPicture(
    val original: String, val url: String, val alt: String?, val height: Float?, val contained: Boolean, val emote: Boolean,
)

private val maxImageHeight = Regex("""max-height:(\d+)px""")
private val imageScheme = Regex("^(?:https?:)?//", RegexOption.IGNORE_CASE)

private fun HtmlNode.picture(): HtmlPicture? {
    val src = (attrs["src"] ?: attrs["data-src"])?.trim() ?: return null
    val original = src.substringBefore('@')
    if ("/mall/" in original) return null
    // Validate before stripping thumbnail options so a URL containing user info cannot change hosts.
    val url = replyImage(src.replaceFirst(imageScheme, "https://"))?.substringBefore('@') ?: return null
    val height = maxImageHeight.find(attrs["style"].orEmpty())?.groupValues?.get(1)
    val contained = height != null || attrs["class"]?.contains("cut-off") == true
    return HtmlPicture(original, url, attrs["alt"]?.takeIf(String::isNotBlank),
        height?.toDoubleOrNull()?.coerceAtMost(8192.0)?.toFloat(), contained, !contained && "/emote/" in original)
}

@Composable
private fun ArticleHtmlPicture(
    picture: HtmlPicture, modifier: Modifier, openImage: (List<String>, Int) -> Unit,
    decodeWidth: Int? = null, onSize: ((IntSize) -> Unit)? = null,
) {
    val context = LocalContext.current
    val quality = maxOf(if (picture.contained) 1 else 60, LocalArticleImageQuality.current)
    val request = remember(context, picture.url, picture.contained, quality, decodeWidth) {
        ImageRequest.Builder(context).data("${picture.url}@${quality}q.webp").apply {
            if (!picture.contained) crossfade(120)
            // Keep the request independent of the inline slot it is about to resize.
            if (decodeWidth != null) size(decodeWidth).precision(Precision.INEXACT)
        }.build()
    }
    val loadingId = remember(context) { context.resources.getIdentifier("mine_loading", "drawable", context.packageName) }
    val loading = if (!picture.contained && loadingId != 0) painterResource(loadingId) else null
    var previous by remember(picture.url) { mutableStateOf<Painter?>(null) }
    val target = if (picture.emote || picture.contained) modifier else modifier.clickable(
        interactionSource = null, indication = null, role = Role.Button, onClickLabel = "查看图片",
    ) { openImage(listOf(picture.original), 0) }
    AsyncImage(request, picture.alt ?: if (picture.emote) "表情" else "图片", target.heightIn(max = 8192.dp),
        placeholder = previous ?: loading, contentScale = ContentScale.Fit, onSuccess = {
            previous = it.painter
            val result = it.result.image
            if (result.width > 0 && result.height > 0) onSize?.invoke(IntSize(result.width, result.height))
        })
}

@Composable
private fun ArticleHtmlParagraph(line: HtmlParagraph, openImage: (List<String>, Int) -> Unit) {
    val modifier = Modifier.fillMaxWidth().padding(start = line.indent.dp, bottom = line.bottom.dp)
    if (line.rule) {
        HorizontalDivider(modifier.padding(vertical = 4.dp))
        return
    }
    val single = line.runs.singleOrNull()?.picture
    if (single != null) {
        val alignment = when (line.align) {
            TextAlign.Center -> Alignment.TopCenter
            TextAlign.End -> Alignment.TopEnd
            else -> Alignment.TopStart
        }
        Box(modifier.padding(vertical = 4.dp), contentAlignment = alignment) {
            val size = when {
                single.emote -> Modifier.size(22.dp)
                single.height != null -> Modifier.height(single.height.dp)
                else -> Modifier
            }
            ArticleHtmlPicture(single, size, openImage)
        }
        return
    }
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val available = maxWidth.value.coerceAtMost(2048f)
        if (available <= 0f) return@BoxWithConstraints
        val requestWidth = with(density) { available.dp.roundToPx().coerceAtLeast(1) }
        val measured = remember(line, requestWidth) { mutableStateMapOf<Int, IntSize>() }
        val inline = mutableMapOf<String, InlineTextContent>()
        val text = buildAnnotatedString {
            line.runs.forEachIndexed { index, run ->
                val picture = run.picture
                if (picture == null) {
                    withStyle(run.style) { append(run.text) }
                } else {
                    val intrinsic = measured[index]
                    val ratio = intrinsic?.let { it.width.toFloat() / it.height } ?: 1f
                    val width = when {
                        picture.emote -> 22f
                        picture.height != null -> picture.height * ratio
                        intrinsic != null -> with(density) { intrinsic.width.toDp().value }
                        else -> 22f
                    }.coerceAtLeast(1f).coerceAtMost(available)
                    val height = if (picture.emote) 22f else picture.height ?: (width / ratio).coerceAtMost(8192f)
                    val id = index.toString()
                    appendInlineContent(id, picture.alt ?: "\uFFFC")
                    val slot = with(density) {
                        Placeholder(width.dp.toSp(), (height + 8f).dp.toSp(), PlaceholderVerticalAlign.Bottom)
                    }
                    inline[id] = InlineTextContent(slot) {
                        ArticleHtmlPicture(picture, Modifier.fillMaxSize().padding(vertical = 4.dp), openImage,
                            decodeWidth = requestWidth.takeUnless { picture.emote }, onSize = { measured[index] = it })
                    }
                }
            }
        }
        Text(text, modifier = Modifier.fillMaxWidth(), inlineContent = inline, textAlign = line.align,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = line.font.sp, letterSpacing = 0.3.sp, lineHeight = (line.font * 1.92f).sp,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Proportional, LineHeightStyle.Trim.None),
            ))
    }
}

private data class HtmlNode(
    val tag: String,
    val attrs: Map<String, String> = emptyMap(),
    val text: String = "",
    val children: MutableList<HtmlNode> = mutableListOf(),
)

private val htmlToken = Regex("""<!--[\s\S]*?(?:-->|\z)|<![^>]*>|</?[A-Za-z][\w:-]*(?:"[^"]*"|'[^']*'|[^"'<>]++){0,128}+>""")
private val htmlTag = Regex("""^</?([A-Za-z][\w:-]*)""")
private val htmlAttr = Regex("""([^\s=<>/"']+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+)))?""")
private val htmlEntity = Regex("""&(?:#[0-9]+|#[xX][0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]+);""")
private val htmlSpaces = Regex("[ \\t\\r\\n\\u000C]+")
private val htmlVoid = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr")
private val htmlRaw = setOf("script", "style", "iframe", "title", "textarea", "xmp", "noembed", "noscript")
private val htmlBlocks = setOf("p", "div", "figure", "figcaption", "blockquote", "pre", "ul", "ol", "li", "dl", "dt", "dd",
    "h1", "h2", "h3", "h4", "h5", "h6", "hr", "section", "article", "header", "footer", "main", "aside",
    "table", "thead", "tbody", "tfoot", "tr", "td", "th")
private val htmlLists = setOf("ol", "ul")

private fun decodeHtmlEntities(text: String): String = htmlEntity.replace(text) {
    // Decode only entities; the sentinels keep Android's converter from trimming whitespace entities.
    Html.fromHtml("x${it.value}x", Html.FROM_HTML_MODE_COMPACT).toString().drop(1).dropLast(1)
}

// shortcut: this is an article fragment parser, not an HTML5 tree builder; upgrade for malformed tables or full recovery.
private fun articleBody(html: String): HtmlNode {
    val body = HtmlNode("body")
    val stack = mutableListOf(body)
    var offset = 0
    fun appendText(end: Int) {
        if (offset < end) stack.last().children += HtmlNode("#text", text = decodeHtmlEntities(html.substring(offset, end)))
    }
    fun close(tag: String, boundary: Set<String> = emptySet()) {
        for (index in stack.lastIndex downTo 1) {
            val open = stack[index].tag
            if (open == tag) {
                stack.subList(index, stack.size).clear()
                return
            }
            if (open in boundary) return
        }
    }
    while (offset < html.length) {
        val match = htmlToken.find(html, offset) ?: break
        appendText(match.range.first)
        offset = match.range.last + 1
        val token = match.value
        val name = htmlTag.find(token) ?: continue
        val tag = name.groupValues[1].lowercase()
        if (tag == "html" || tag == "body") {
            if (tag == "body") close("head")
            continue
        }
        if (token.startsWith("</")) {
            close(tag)
            continue
        }
        if (tag in htmlRaw) {
            offset = Regex("</$tag\\s*>", RegexOption.IGNORE_CASE).find(html, offset)?.range?.last?.plus(1) ?: html.length
            continue
        }
        if (tag in htmlBlocks) close("p", htmlLists)
        if (tag == "li") close("li", htmlLists)
        val attrs = buildMap {
            for (attr in htmlAttr.findAll(token, name.range.last + 1)) {
                val key = attr.groupValues[1].lowercase()
                if (key !in this) put(key, decodeHtmlEntities(attr.groups[2]?.value ?: attr.groups[3]?.value
                    ?: attr.groups[4]?.value.orEmpty()))
            }
        }
        val node = HtmlNode(tag, attrs)
        stack.last().children += node
        // Bound the recursive layout walk on untrusted fragments.
        if (tag !in htmlVoid && !token.endsWith("/>") && stack.size < 64) stack += node
    }
    appendText(html.length)
    body.children.removeAll { it.tag == "head" }
    return body
}

private data class HtmlRun(val text: String = "", val style: SpanStyle = SpanStyle(), val picture: HtmlPicture? = null)
private data class HtmlParagraph(
    val runs: List<HtmlRun>, val align: TextAlign, val font: Float, val indent: Int, val bottom: Int, val rule: Boolean = false,
)

private class HtmlFlow(private val primary: Color) {
    private val paragraphs = mutableListOf<HtmlParagraph>()
    private val runs = mutableListOf<HtmlRun>()
    private var pendingSpace: SpanStyle? = null
    private var align = TextAlign.Start
    private var font = 16f
    private var indent = 0
    private var marker: String? = null

    fun render(node: HtmlNode): List<HtmlParagraph> {
        visit(node, SpanStyle())
        flush()
        return paragraphs
    }

    private fun add(run: HtmlRun) {
        marker?.let { runs += HtmlRun(it); marker = null }
        pendingSpace?.let { runs += HtmlRun(" ", it); pendingSpace = null }
        runs += run
    }

    private fun flush(bottom: Int = 0) {
        if (runs.isNotEmpty()) {
            paragraphs += HtmlParagraph(runs.toList(), align, font, indent, bottom)
            runs.clear()
        }
        pendingSpace = null
    }

    private fun visit(node: HtmlNode, inherited: SpanStyle, pre: Boolean = false, parent: String = "") {
        val tag = node.tag
        if (tag == "#text") {
            if (pre) add(HtmlRun(node.text, inherited)) else {
                val text = node.text.replace(htmlSpaces, " ")
                val content = text.trim(' ')
                if (text.startsWith(' ') && runs.isNotEmpty() && runs.last().text != "\n") pendingSpace = inherited
                if (content.isNotEmpty()) add(HtmlRun(content, inherited))
                if (text.endsWith(' ') && runs.isNotEmpty() && runs.last().text != "\n") pendingSpace = inherited
            }
            return
        }
        if (tag == "head" || tag == "template" || tag == "object" || "hidden" in node.attrs) return
        // shortcut: support article typography in inline styles, not stylesheet cascade or CSS box layout.
        val css = node.attrs["style"].orEmpty().split(';').mapNotNull { rule ->
            val colon = rule.indexOf(':')
            if (colon < 0) null else rule.substring(0, colon).trim().lowercase() to rule.substring(colon + 1).trim().lowercase()
        }.toMap()
        if (css["display"] == "none") return
        if (tag == "img") {
            node.picture()?.let {
                if (css["display"] == "block") flush()
                add(HtmlRun(picture = it))
                if (css["display"] == "block") flush()
            }
            return
        }
        if (tag == "br") {
            pendingSpace = null
            add(HtmlRun("\n", inherited))
            return
        }
        val block = css["display"] == "block" || (tag in htmlBlocks && !(tag == "p" && parent == "li") && css["display"] != "inline")
        val heading = when (tag) { "h1", "h2" -> 21f; "h3", "h4", "h5" -> 16f; "h6" -> 12f; else -> null }
        val size = css["font-size"]?.removeSuffix("px")?.toFloatOrNull()?.takeIf { it in 1f..128f }
            ?: heading ?: 15.75f.takeIf { tag == "span" || tag == "figcaption" }
        val previousAlign = align
        val previousFont = font
        val previousIndent = indent
        if (block) {
            flush()
            align = when (css["text-align"] ?: node.attrs["align"]?.lowercase()) {
                "center" -> TextAlign.Center; "left" -> TextAlign.Left; "right" -> TextAlign.Right
                "start" -> TextAlign.Start; "end" -> TextAlign.End; "justify" -> TextAlign.Justify
                else -> when (tag) { "figcaption" -> TextAlign.Center; "li" -> TextAlign.Justify; else -> align }
            }
            font = size ?: font
            if (tag == "blockquote" || tag in htmlLists || tag == "dd") indent += 16
        }
        val decoration = when {
            tag == "a" || css["text-decoration"] == "none" -> TextDecoration.None
            css["text-decoration"]?.contains("underline") == true && css["text-decoration"]?.contains("line-through") == true ->
                TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
            tag in setOf("u", "ins") || css["text-decoration"]?.contains("underline") == true -> TextDecoration.Underline
            tag in setOf("s", "strike", "del") || css["text-decoration"]?.contains("line-through") == true -> TextDecoration.LineThrough
            else -> null
        }
        val span = inherited.merge(SpanStyle(
            color = if (tag == "a") primary else htmlColor(css["color"] ?: node.attrs["color"]),
            background = htmlColor(css["background-color"]),
            fontSize = size?.sp ?: when (tag) { "small", "sub", "sup" -> 12.sp; "big" -> 19.sp; else -> inherited.fontSize },
            fontWeight = when (css["font-weight"]) {
                "normal", "400" -> FontWeight.Normal
                "bold", "bolder", "600", "700", "800", "900" -> FontWeight.Bold
                else -> FontWeight.Bold.takeIf { heading != null || tag in setOf("b", "strong", "th") }
            },
            fontStyle = when (css["font-style"]) {
                "normal" -> FontStyle.Normal
                "italic", "oblique" -> FontStyle.Italic
                else -> FontStyle.Italic.takeIf { tag == "i" || tag == "em" || tag == "cite" }
            },
            fontFamily = FontFamily.Monospace.takeIf { tag in setOf("code", "tt", "pre", "kbd", "samp") },
            textDecoration = decoration,
            baselineShift = when (tag) { "sup" -> BaselineShift.Superscript; "sub" -> BaselineShift.Subscript; else -> null },
        ))
        if (tag == "hr") paragraphs += HtmlParagraph(emptyList(), align, font, indent, 0, rule = true)
        var ordinal = node.attrs["start"]?.toIntOrNull() ?: 1
        for (child in node.children) {
            if (tag in htmlLists && child.tag == "li") {
                ordinal = child.attrs["value"]?.toIntOrNull() ?: ordinal
                marker = if (tag == "ol") "$ordinal.\u00a0" else "•\u00a0"
                ordinal++
            }
            visit(child, span, pre || tag == "pre" || css["white-space"] in setOf("pre", "pre-wrap"), tag)
            if (child.tag == "li") marker = null
        }
        if (block) {
            flush(when (tag) { "h1", "h2" -> 8; "h3", "h4", "h5", "p", "li" -> 4; else -> 0 })
            align = previousAlign
            font = previousFont
            indent = previousIndent
        }
    }
}

private fun htmlColor(raw: String?): Color {
    val value = raw?.trim()?.lowercase() ?: return Color.Unspecified
    val hex = if (value.startsWith('#') && value.length == 4) {
        "#" + value.drop(1).map { "$it$it" }.joinToString("")
    } else value
    return try { Color(android.graphics.Color.parseColor(hex)) } catch (_: IllegalArgumentException) { Color.Unspecified }
}
