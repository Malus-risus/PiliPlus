package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Redeem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import java.net.URI
import java.net.URISyntaxException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.floatOrNull

@Composable
internal fun ArticleOpusParagraphs(
    paragraphs: JsonArray,
    opusId: Long,
    openLink: (String) -> Unit,
    openImage: (List<String>, Int) -> Unit,
    openVote: (Long) -> Unit,
) {
    if (paragraphs.isEmpty()) return
    val blocks = remember(paragraphs) { paragraphs.filterIsInstance<JsonObject>() }
    val pictures = remember(blocks) {
        blocks.map { paragraph ->
            if (paragraph.number("para_type") == 2L) {
                (paragraph.obj("pic")["pics"] as? JsonArray).orEmpty().map { item ->
                    (item as? JsonObject)?.let { pic -> replyImage(pic.str("url"))?.let { it to pic } }
                }
            } else emptyList()
        }
    }
    // Single pictures use the first picture of each paragraph. Grids open their own pictures.
    val articlePictures = remember(pictures) { pictures.mapNotNull { it.firstOrNull() } }
    val articleImages = remember(articlePictures) { articlePictures.map { it.first } }
    val colors = MaterialTheme.colorScheme

    SelectionContainer {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            blocks.forEachIndexed { index, paragraph ->
                val type = paragraph.number("para_type", -1)
                val align = when (paragraph.number("align")) {
                    1L -> TextAlign.Center
                    2L -> TextAlign.End
                    else -> TextAlign.Start
                }
                val words = paragraph.obj("text").opusNodes()
                val heading = paragraph.obj("heading").opusNodes().orEmpty()
                val list = paragraph.obj("list")
                val children = list.list("children")
                val items = list.list("items")
                val code = paragraph.obj("code").str("content")
                val card = paragraph.obj("link_card").obj("card")

                when {
                    type == 1L || type == 4L -> {
                        val nodes = words ?: paragraph.obj("blockquote").list("children").flatMap {
                            it.obj("text").opusNodes().orEmpty()
                        }
                        var modifier = Modifier.fillMaxWidth()
                        if (type == 4L) {
                            modifier = modifier.clip(RoundedCornerShape(6.dp)).background(colors.inverseOnSurface)
                                .drawBehind { drawRect(colors.outlineVariant, size = Size(4.dp.toPx(), size.height)) }
                                .absolutePadding(left = 8.dp, top = 4.dp, right = 4.dp, bottom = 4.dp)
                        }
                        ArticleOpusText(listOf(nodes), opusId, openLink, openVote, modifier, align)
                    }
                    type == 2L && pictures[index].any { it != null } -> {
                        val group = pictures[index]
                        val valid = group.filterNotNull()
                        if (group.size == 1) {
                            val (url, pic) = valid.single()
                            val rawUrl = pic.str("url")
                            val page = articlePictures.indexOfFirst { it.second.str("url") == rawUrl }
                            ArticleOpusSinglePicture(url, pic, page, articleImages, openImage)
                        } else {
                            ArticleOpusPictureGrid(valid, openImage)
                        }
                    }
                    type == 3L -> ArticleOpusDivider(paragraph.obj("line").obj("pic"))
                    type == 5L && children.isNotEmpty() -> {
                        val rows = children.map { entry ->
                            entry.list("children").flatMap { it.obj("text").opusNodes().orEmpty() }
                        }
                        ArticleOpusText(rows, opusId, openLink, openVote, mode = OpusTextMode.List)
                    }
                    type == 5L && items.isNotEmpty() -> ArticleOpusText(
                        items.map { it.opusNodes().orEmpty() }, opusId, openLink, openVote, mode = OpusTextMode.LegacyList,
                    )
                    type == 6L && card.str("type").isNotEmpty() -> ArticleOpusLinkCard(card, openLink, openVote)
                    type == 7L && paragraph["code"] is JsonObject -> {
                        // shortcut: plain code, add language highlighting when the module has a highlighter.
                        Text(code, Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .background(colors.inverseOnSurface).padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                    type == 8L && heading.isNotEmpty() -> ArticleOpusText(listOf(heading), opusId, openLink, openVote)
                    !words.isNullOrEmpty() -> ArticleOpusText(
                        listOf(words), opusId, openLink, openVote,
                        align = if (align == TextAlign.Center) align else TextAlign.Start, mode = OpusTextMode.Words,
                    )
                    else -> Text(
                        "不支持的类型 (${paragraph.str("para_type", "null")})",
                        color = Color.Red, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

private fun JsonObject.opusNodes() = (this["nodes"] as? JsonArray)?.filterIsInstance<JsonObject>()

private enum class OpusTextMode { Rich, Words, List, LegacyList }

@Composable
private fun ArticleOpusText(
    rows: List<List<JsonObject>>,
    opusId: Long,
    openLink: (String) -> Unit,
    openVote: (Long) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    align: TextAlign = TextAlign.Start,
    mode: OpusTextMode = OpusTextMode.Rich,
) {
    val colors = MaterialTheme.colorScheme
    val surface = colors.surface.luminance()
    val inline = mutableMapOf<String, InlineTextContent>()
    val text = buildAnnotatedString {
        fun embed(size: Float, alternative: String, vertical: PlaceholderVerticalAlign, content: @Composable () -> Unit) {
            val id = inline.size.toString()
            inline[id] = InlineTextContent(Placeholder(size.sp, size.sp, vertical)) { content() }
            appendInlineContent(id, alternative)
        }

        rows.forEachIndexed { index, nodes ->
            if (index > 0) append('\n')
            if (mode == OpusTextMode.List || mode == OpusTextMode.LegacyList) {
                embed(24f, "•", PlaceholderVerticalAlign.Center) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.FiberManualRecord, null, Modifier.size(14.dp), tint = colors.onSurface)
                    }
                }
            }
            for (node in nodes) {
                val word = node["word"] as? JsonObject
                val rich = node["rich"] as? JsonObject
                val link = node["link"] as? JsonObject
                val formula = node["formula"] as? JsonObject
                val type = node.str("type")
                when {
                    mode == OpusTextMode.Words || (mode == OpusTextMode.LegacyList && word != null) -> {
                        if (word != null) appendOpusWord(word, surface)
                    }
                    mode == OpusTextMode.LegacyList -> if (rich != null) {
                        val jump = rich.str("jump_url")
                        val hasUrl = jump.isNotEmpty()
                        withStyle(SpanStyle(color = if (hasUrl) colors.primary else Color.Unspecified)) {
                            appendOpusLink((if (hasUrl) "🔗" else "") + rich.str("text", "null"), opusLink(jump), openLink)
                        }
                    }
                    type == "TEXT_NODE_TYPE_RICH" && rich != null -> {
                        val kind = rich.str("type")
                        if (kind == "RICH_TEXT_NODE_TYPE_EMOJI") {
                            val emoji = rich.obj("emoji")
                            val alt = rich.str("orig_text").ifEmpty { rich.str("text").ifEmpty { "表情" } }
                            val url = replyImage(firstText(emoji.str("webp_url"), emoji.str("gif_url"), emoji.str("icon_url")))
                            if (url == null) append(alt) else {
                                val size = (emoji.opusDimension("size") ?: 1f).coerceAtMost(4f) * 20f
                                embed(size, alt, PlaceholderVerticalAlign.Bottom) {
                                    ArticleOpusImage(url, alt, Modifier.fillMaxSize(), scale = ContentScale.Crop)
                                }
                            }
                        } else {
                            val color = if (kind == "RICH_TEXT_NODE_TYPE_TEXT") Color.Unspecified else colors.primary
                            val style = rich["style"] as? JsonObject
                            val glyph = opusRichIcon(kind)
                            val label = rich.str("text", "null")
                            withStyle(opusSpanStyle(style, color)) {
                                if (glyph != null) embed(glyph.second, "\uFFFC", PlaceholderVerticalAlign.Center) {
                                    Icon(glyph.first, null, Modifier.fillMaxSize(), tint = color)
                                }
                                if (kind != "RICH_TEXT_NODE_TYPE_TEXT") append(' ')
                                when (kind) {
                                    "RICH_TEXT_NODE_TYPE_AT" -> appendOpusLink(label, opusMemberUrl(rich.str("rid")), openLink)
                                    "RICH_TEXT_NODE_TYPE_VOTE" -> {
                                        val id = rich.str("rid").trim().toLongOrNull()
                                        appendOpusAction(label, id?.let { { openVote(it) } })
                                    }
                                    "RICH_TEXT_NODE_TYPE_LOTTERY" -> appendOpusLink(
                                        label, "https://www.bilibili.com/h5/lottery/result?business_id=$opusId", openLink,
                                    )
                                    else -> appendOpusLink(label, opusLink(rich.str("jump_url")), openLink)
                                }
                            }
                        }
                    }
                    // shortcut: show the LaTeX source until the module can decode the MathJax SVG.
                    type == "TEXT_NODE_TYPE_FORMULA" && formula != null -> append(formula.str("latex_content"))
                    link != null -> withStyle(opusSpanStyle(link["style"] as? JsonObject, colors.primary)) {
                        appendOpusLink(link.str("show_text"), opusLink(link.str("link")), openLink)
                    }
                    word != null -> appendOpusWord(word, surface)
                }
            }
        }
    }
    Text(text, modifier, textAlign = align, inlineContent = inline,
        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = TextUnit.Unspecified))
}

private fun opusRichIcon(kind: String): Pair<ImageVector, Float>? = when (kind) {
    "RICH_TEXT_NODE_TYPE_WEB" -> Icons.Outlined.Link to 17f
    "RICH_TEXT_NODE_TYPE_AV" -> Icons.Outlined.PlayCircleOutline to 17f
    "RICH_TEXT_NODE_TYPE_OPUS" -> Icons.Outlined.Article to 17f
    "RICH_TEXT_NODE_TYPE_VOTE" -> Icons.Rounded.BarChart to 17f
    "RICH_TEXT_NODE_TYPE_LOTTERY" -> Icons.Rounded.Redeem to 17f
    "RICH_TEXT_NODE_TYPE_LIVE" -> Icons.Outlined.LiveTv to 17f
    "RICH_TEXT_NODE_TYPE_COMMENT" -> Icons.Outlined.ChatBubbleOutline to 16f
    "RICH_TEXT_NODE_TYPE_GAME" -> Icons.Outlined.SportsEsports to 19f
    "RICH_TEXT_NODE_TYPE_MUSIC" -> Icons.Outlined.MusicNote to 17f
    "RICH_TEXT_NODE_TYPE_GOODS" -> Icons.Outlined.ShoppingBag to 17f
    "RICH_TEXT_NODE_TYPE_MANGA" -> Icons.Outlined.Newspaper to 17f
    else -> null
}

private fun opusMemberUrl(raw: String) = raw.toLongOrNull()?.let { "https://space.bilibili.com/$it" }

private fun opusLink(raw: String): String? {
    val url = raw.trim().takeIf(String::isNotEmpty) ?: return null
    if (url.any { it.isISOControl() }) return null
    val normalized = when {
        url.startsWith("//") -> "https:$url"
        "://" !in url -> "https://$url"
        else -> url
    }
    val encoded = normalized.replace(" ", "%20")
    val uri = try { URI(encoded) } catch (_: URISyntaxException) { return null }
    if (uri.host == null || uri.userInfo != null) return null
    return when (uri.scheme?.lowercase()) {
        "http", "https", "bilibili" -> encoded
        else -> null
    }
}

private fun AnnotatedString.Builder.appendOpusLink(label: String, url: String?, openLink: (String) -> Unit) =
    appendOpusAction(label, url?.let { { openLink(it) } })

private fun AnnotatedString.Builder.appendOpusAction(label: String, action: (() -> Unit)?) {
    if (label.isEmpty()) return
    if (action == null) append(label)
    else withLink(LinkAnnotation.Clickable("opus-$length", linkInteractionListener = { action() })) { append(label) }
}

private fun AnnotatedString.Builder.appendOpusWord(word: JsonObject, surface: Float) {
    val light = opusColor(word.str("color"))
    val color = (if (surface < .5f) opusColor(word.str("dark_color")) ?: light else light)
        ?.takeIf {
            val tone = it.luminance()
            maxOf(tone, surface) > 3f * minOf(tone, surface) + .1f
        } ?: Color.Unspecified
    val size = word.opusDimension("font_size") ?: opusFontSize(word.str("font_level"))
    withStyle(opusSpanStyle(word["style"] as? JsonObject, color, size)) { append(word.str("words")) }
}

private fun opusColor(raw: String): Color? {
    val hex = if (raw.startsWith("var")) raw.dropLast(1).takeLast(7) else raw
    if (!hex.startsWith('#')) return null
    val rgb = hex.drop(1).toLongOrNull(16) ?: return null
    return Color(0xFF000000L or (rgb and 0xFFFFFF))
}

private fun JsonObject.opusDimension(key: String) =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.floatOrNull?.takeIf { it.isFinite() && it > 0f }

private fun opusFontSize(level: String) = when (level) {
    "small" -> 13f
    "xxLarge" -> 24f
    else -> 16f
}

private fun opusSpanStyle(style: JsonObject?, color: Color, fallbackSize: Float = 16f) = SpanStyle(
    color = color,
    fontSize = (style?.let { opusFontSize(it.str("font_level")) } ?: fallbackSize).sp,
    fontWeight = FontWeight.Bold.takeIf { style?.flag("bold") == true },
    fontStyle = FontStyle.Italic.takeIf { style?.flag("italic") == true },
    textDecoration = TextDecoration.LineThrough.takeIf { style?.flag("strikethrough") == true },
)

@Composable
private fun ArticleOpusSinglePicture(
    url: String, pic: JsonObject, page: Int, images: List<String>, openImage: (List<String>, Int) -> Unit,
) {
    val width = pic.opusDimension("width")
    val height = pic.opusDimension("height")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            val size = if (width != null && height != null) {
                val displayWidth = minOf(maxWidth.value, width)
                Modifier.size(displayWidth.dp, (displayWidth.toDouble() / width * height).opusImageHeight())
            } else Modifier
            ArticleOpusImage(url, "图片，第 ${page + 1} 张，共 ${images.size} 张", size.clickable(role = Role.Button) {
                openImage(images, page)
            }, quality = 60)
        }
        pic.str("comment").takeIf(String::isNotEmpty)?.let {
            Text(it, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.outline,
                textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ArticleOpusPictureGrid(pictures: List<Pair<String, JsonObject>>, openImage: (List<String>, Int) -> Unit) {
    val urls = pictures.map { it.first }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        val first = pictures.first().second
        val grid = replyGrid(maxWidth.value, pictures.size, first.opusDimension("width") ?: 1f, first.opusDimension("height") ?: 1f)
        val columns = grid.columns
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (start in pictures.indices step columns) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (i in start until minOf(start + columns, pictures.size)) {
                        val (url, pic) = pictures[i]
                        val width = pic.opusDimension("width") ?: 1f
                        val long = width > 100f && (pic.opusDimension("height") ?: 1f) / width > 2.6f
                        val left = i == start
                        val right = i == start + columns - 1 || i == pictures.lastIndex
                        val bottom = i + columns >= pictures.size
                        val shape = RoundedCornerShape(
                            topStart = if (start == 0 && left) 10.dp else 0.dp,
                            topEnd = if (start == 0 && right) 10.dp else 0.dp,
                            bottomStart = if (bottom && left) 10.dp else 0.dp,
                            bottomEnd = if (bottom && right) 10.dp else 0.dp,
                        )
                        Box(Modifier.size(grid.width.dp, grid.height.dp).clip(shape)
                            .background(MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = .4f))) {
                            ArticleOpusImage(url, "图片，第 ${i + 1} 张，共 ${pictures.size} 张",
                                Modifier.fillMaxSize().clickable(role = Role.Button) { openImage(urls, i) },
                                scale = ContentScale.Crop, alignment = if (long) Alignment.TopCenter else Alignment.Center)
                            if (long) FeedBadge("长图", Modifier.align(Alignment.BottomEnd).padding(8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArticleOpusDivider(pic: JsonObject) {
    val url = replyImage(pic.str("url"))
    if (url == null) {
        Box(Modifier.fillMaxWidth().height(16.dp), contentAlignment = Alignment.Center) { HorizontalDivider() }
    } else {
        val height = pic.opusDimension("height")
        val modifier = Modifier.fillMaxWidth().then(if (height == null) Modifier else Modifier.height(height.toDouble().opusImageHeight()))
        ArticleOpusImage(url, null, modifier)
    }
}

// Keep extreme remote dimensions within Compose's packed layout constraints.
private fun Double.opusImageHeight() = coerceAtMost(8192.0).toFloat().dp

private val opusThumbnailSuffix = Regex("""(@(?:\d+[a-z]_?)*)(\..*)?$""", RegexOption.IGNORE_CASE)

private fun opusThumbnail(url: String, quality: Int): String {
    val match = opusThumbnailSuffix.find(url) ?: return "$url@${quality}q.webp"
    val (options, suffix) = match.destructured
    return url.replaceRange(match.range, "${options}_${quality}q" + suffix.ifEmpty { ".webp" })
}

@Composable
private fun ArticleOpusImage(
    url: String,
    description: String?,
    modifier: Modifier,
    quality: Int = 10,
    scale: ContentScale = ContentScale.Fit,
    alignment: Alignment = Alignment.Center,
) {
    val context = LocalContext.current
    val effectiveQuality = maxOf(quality, LocalArticleImageQuality.current.coerceIn(1, 100))
    val request = remember(context, url, effectiveQuality) {
        ImageRequest.Builder(context).data(opusThumbnail(url, effectiveQuality)).crossfade(120).build()
    }
    val loadingId = remember(context) { context.resources.getIdentifier("mine_loading", "drawable", context.packageName) }
    val loading = if (loadingId == 0) null else painterResource(loadingId)
    var previous by remember(url) { mutableStateOf<Painter?>(null) }
    AsyncImage(request, description, modifier, alignment = alignment, contentScale = scale,
        placeholder = previous ?: loading, onSuccess = { previous = it.painter })
}

@Composable
private fun ArticleOpusLinkCard(card: JsonObject, openLink: (String) -> Unit, openVote: (Long) -> Unit) {
    val type = card.str("type")
    val colors = MaterialTheme.colorScheme
    val body = MaterialTheme.typography.bodyMedium
    val shape = RoundedCornerShape(8.dp)
    val background = Modifier.fillMaxWidth().clip(shape).background(colors.inverseOnSurface)
    fun link(raw: String): (() -> Unit)? = opusLink(raw)?.let { { openLink(it) } }
    val fields = card.obj(type.removePrefix("LINK_CARD_TYPE_").lowercase())
    val data = if (type.startsWith("LINK_CARD_TYPE_EVA3_")) fields.obj("info") else fields
    val onClick = when (type) {
        "LINK_CARD_TYPE_VOTE", "LINK_CARD_TYPE_EVA3_VOTE" -> {
            val id = data.str("vote_id").trim().toLongOrNull()
                ?: if (type == "LINK_CARD_TYPE_VOTE") card.str("oid").trim().toLongOrNull() else null
            id?.let { { openVote(it) } }
        }
        "LINK_CARD_TYPE_EVA3_USER" -> opusMemberUrl(data.textAt("user", "mid"))?.let { { openLink(it) } }
        "LINK_CARD_TYPE_EVA3_TOY" -> link(data.str("jump_uri"))
        "LINK_CARD_TYPE_EVA3_COMMENT" -> link(fields.str("resource_url"))
        "LINK_CARD_TYPE_GOODS", "LINK_CARD_TYPE_ITEM_NULL" -> null
        else -> link(data.str("jump_url"))
    }
    val modifier = background.opusClickable(onClick).padding(8.dp)
    when (type) {
        "LINK_CARD_TYPE_UGC" -> ArticleOpusCardRow(modifier, data.str("title"), listOf(data.str("desc_second")), data.str("cover"))
        "LINK_CARD_TYPE_ITEM_NULL" -> Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Error, null, Modifier.size(18.dp), tint = colors.outline)
            Text(" ${data.str("text", "null")}(${card.str("oid", "null")})", style = body)
        }
        "LINK_CARD_TYPE_COMMON" -> ArticleOpusCardRow(modifier, data.str("title"),
            listOf(data.str("desc1"), data.str("desc2")), data.str("cover"), titleLines = 1)
        "LINK_CARD_TYPE_LIVE" -> ArticleOpusCardRow(modifier, data.str("title"),
            listOf(data.str("desc_first"), data.str("desc_second")), data.str("cover"), titleLines = 1,
            badge = if (data.number("live_state") == 1L) "直播中" else "直播结束", badgeAtTop = true,
            grayBadge = data.number("live_state") != 1L)
        "LINK_CARD_TYPE_OPUS" -> ArticleOpusCardRow(modifier, data.str("title"),
            listOf("${data.textAt("author", "name").ifEmpty { "null" }} · ${data.obj("stat").number("view")}阅读"), data.str("cover"))
        "LINK_CARD_TYPE_VOTE" -> ArticleOpusCardRow(modifier, data.str("desc"),
            listOf("${data.number("join_num")}人参与"), vote = true)
        "LINK_CARD_TYPE_MUSIC" -> ArticleOpusCardRow(modifier, data.str("title"), listOf(data.str("label")), data.str("cover"))
        "LINK_CARD_TYPE_GOODS" -> Column(modifier) {
            data.list("items").forEach { item ->
                ArticleOpusCardRow(Modifier.opusClickable(link(item.str("jump_url"))), item.str("name"),
                    listOf(item.str("brief"), item.str("price").takeIf(String::isNotEmpty)?.plus("起").orEmpty()),
                    item.str("cover"), titleLines = 1)
            }
        }
        "LINK_CARD_TYPE_EVA3_VIDEO" -> ArticleOpusCardRow(modifier, data.str("title"),
            listOf(data.list("stat_infos").joinToString("    ") { it.str("text") }), data.str("cover"),
            badge = data.textAt("video_ts", "duration_text"))
        "LINK_CARD_TYPE_EVA3_OPUS" -> ArticleOpusCardRow(modifier, data.str("title"),
            listOf(listOf(data.str("badge"), data.str("author_name").takeIf(String::isNotEmpty)?.let { "UP: $it" }.orEmpty(),
                data.str("view"), data.str("reply")).filter(String::isNotEmpty).joinToString(" ")),
            data.list("pics").firstOrNull()?.str("src")?.takeIf(String::isNotEmpty))
        "LINK_CARD_TYPE_EVA3_USER" -> ArticleOpusCardRow(modifier, data.textAt("user", "name"),
            listOf("${data.str("follower")}   ${data.str("like")}", data.str("desc")), data.textAt("user", "face"),
            titleLines = 1, flexible = true, avatar = true)
        "LINK_CARD_TYPE_EVA3_TOY" -> ArticleOpusCardRow(modifier, data.str("title"),
            listOf(data.textAt("up", "name"), data.str("stat_text")), data.str("poster"), titleLines = 1, square = true)
        "LINK_CARD_TYPE_EVA3_VOTE" -> {
            val count = data.str("join_num", "0")
            ArticleOpusCardRow(modifier, data.str("title"), listOf("${count.toLongOrNull()?.let(::shortCount) ?: count}人参与"),
                titleLines = 1, flexible = true, vote = true)
        }
        "LINK_CARD_TYPE_EVA3_COMMENT" -> Text("${data.str("link_show_text")}:\n${data.textAt("source", "desc")}", modifier, style = body)
        else -> Text("错误的类型 $type", color = Color.Red, fontWeight = FontWeight.Bold, style = body)
    }
}

private fun Modifier.opusClickable(onClick: (() -> Unit)?) =
    if (onClick == null) this else clickable(role = Role.Button, onClick = onClick)

@Composable
private fun ArticleOpusCardRow(
    modifier: Modifier,
    title: String,
    details: List<String>,
    cover: String? = null,
    titleLines: Int = 2,
    badge: String = "",
    badgeAtTop: Boolean = false,
    grayBadge: Boolean = true,
    flexible: Boolean = false,
    avatar: Boolean = false,
    square: Boolean = false,
    vote: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val body = MaterialTheme.typography.bodyMedium
    Row(modifier.fillMaxWidth().then(if (flexible) Modifier else Modifier.height(65.dp)),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (vote) {
            Box(Modifier.size(if (flexible) 60.dp else 70.dp, if (flexible) 42.dp else 50.dp)
                .clip(RoundedCornerShape(if (flexible) 8.dp else 6.dp))
                .background(if (flexible) colors.surface else colors.secondaryContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.BarChart, null, tint = colors.onSurfaceVariant)
            }
        } else if (cover != null) {
            val shape = if (avatar) CircleShape else RoundedCornerShape(6.dp)
            val width = when { avatar -> 48.dp; square -> 65.dp; else -> 104.dp }
            Box(Modifier.size(width, if (avatar) 48.dp else 65.dp).clip(shape).background(colors.surface)) {
                replyImage(cover)?.let { ArticleOpusImage(it, null, Modifier.fillMaxSize(), scale = ContentScale.Crop) }
                if (badge.isNotEmpty()) {
                    FeedBadge(badge, Modifier.align(if (badgeAtTop) Alignment.TopEnd else Alignment.BottomEnd)
                        .padding(if (badgeAtTop) 6.dp else 4.dp), gray = grayBadge)
                }
            }
        }
        Column(Modifier.weight(1f).then(if (flexible) Modifier else Modifier.fillMaxHeight())) {
            Text(title, if (flexible) Modifier else Modifier.weight(1f), style = body,
                maxLines = titleLines, overflow = TextOverflow.Ellipsis)
            details.filter(String::isNotEmpty).forEach { detail ->
                Text(detail, fontSize = 13.sp, color = colors.outline, style = body,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
