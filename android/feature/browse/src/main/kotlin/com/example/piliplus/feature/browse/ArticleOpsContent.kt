package com.example.piliplus.feature.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

internal val LocalArticleImageQuality = compositionLocalOf { 10 }

private val cardKeys = listOf("article-card", "live-card", "goods-card", "video-card", "mall-card", "vote-card")
private val thumbnailSuffix = Regex("""(@(?:\d+[a-z]_?)*)(\..*)?$""", RegexOption.IGNORE_CASE)
private val httpPrefix = Regex("^(http:)?//", RegexOption.IGNORE_CASE)

private fun articleThumbnail(src: String, imageQuality: Int): String {
    val url = src.replaceFirst(httpPrefix, "https://")
    val quality = maxOf(60, imageQuality)
    val match = thumbnailSuffix.find(url) ?: return "$url@${quality}q.webp"
    val (options, suffix) = match.destructured
    return url.replaceRange(match.range, "${options}_${quality}q" + suffix.ifEmpty { ".webp" })
}

private fun JsonElement?.opString() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.dimension(key: String) =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it > 0 && it.isFinite() }

private fun String.voteId(): Long? {
    val value = trim()
    val unsigned = if (value.startsWith('+') || value.startsWith('-')) value.drop(1) else value
    if (!unsigned.startsWith("0x", ignoreCase = true)) return value.toLongOrNull()
    val hex = unsigned.drop(2)
    if (hex.startsWith('+') || hex.startsWith('-')) return null
    val id = hex.toULongOrNull(16)?.toLong() ?: return null
    return if (value.startsWith('-')) -id else id
}

@Composable
internal fun ArticleOpsContent(
    ops: JsonArray?,
    openArticle: (String) -> Unit,
    openVideo: (String) -> Unit,
    openVote: (Long) -> Unit,
) {
    if (ops.isNullOrEmpty()) return
    val textStyle = MaterialTheme.typography.bodyMedium
    SelectionContainer {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (element in ops) {
                val op = element as? JsonObject
                val insert = op?.get("insert")
                val text = insert.opString()
                if (text != null) {
                    Text(text, style = textStyle)
                    continue
                }
                val attributes = op?.get("attributes") as? JsonObject
                val card = (insert as? JsonObject)?.let { fields ->
                    cardKeys.firstNotNullOfOrNull { fields[it]?.takeUnless { value -> value == JsonNull } } as? JsonObject
                }
                val url = card?.get("url").opString()
                if (card == null || url.isNullOrEmpty()) {
                    // Dart's Attributes has no toString override.
                    Text(
                        if (attributes == null) "null" else "Instance of 'Attributes'",
                        style = textStyle,
                    )
                    continue
                }
                val id = card["id"].opString()?.takeIf { it.isNotEmpty() }
                val onTap: (() -> Unit)? = when (attributes?.get("class").opString()) {
                    "article-card card" -> id?.takeIf { it.length >= 2 }?.let { { openArticle(it.drop(2)) } }
                    "video-card card" -> id?.let { { openVideo(it) } }
                    "vote-card card" -> id?.voteId()?.let { { openVote(it) } }
                    else -> null
                }
                ArticleOpImage(card, url, onTap)
            }
        }
    }
}

@Composable
private fun ArticleOpImage(card: JsonObject, url: String, onTap: (() -> Unit)?) {
    val width = card.dimension("width")
    val height = card.dimension("height")
    var modifier = Modifier.fillMaxWidth()
    if (width != null && height != null) {
        val ratio = (width / height).toFloat()
        if (ratio > 0 && ratio.isFinite()) modifier = modifier.aspectRatio(ratio)
    }
    if (onTap != null) {
        modifier = modifier.clickable(interactionSource = null, indication = null, onClick = onTap)
    }
    val quality = LocalArticleImageQuality.current
    var previous by remember { mutableStateOf<Painter?>(null) }
    AsyncImage(
        model = remember(url, quality) { articleThumbnail(url, quality) },
        contentDescription = card["alt"].opString(),
        modifier = modifier.clip(RoundedCornerShape(10.dp)),
        contentScale = ContentScale.Inside,
        placeholder = previous,
        onSuccess = { previous = it.painter },
    )
}
