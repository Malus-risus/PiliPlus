package com.example.piliplus.feature.browse

import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

private const val galleryRatio = 16.0 / 9.0
private const val longPictureRatio = 2.6

private data class OpusHeaderPic(val url: String, val width: Double?, val height: Double?) {
    val ratio: Double? get() = if (width == null || height == null) null else (width / height).takeIf { it > 0 && it.isFinite() }
    val isLong: Boolean get() = width != null && height != null && height / width > longPictureRatio
}

private fun JsonObject.headerDimension(key: String): Double? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it > 0 && it.isFinite() }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ArticleOpusTop(topPics: JsonArray?, openImage: (List<String>, Int) -> Unit) {
    val pictures = remember(topPics) {
        topPics.orEmpty().mapNotNull { raw ->
            val pic = raw as? JsonObject ?: return@mapNotNull null
            val url = opusHeaderImageUrl(pic.str("url")) ?: return@mapNotNull null
            OpusHeaderPic(url, pic.headerDimension("width"), pic.headerDimension("height"))
        }
    }
    if (pictures.isEmpty()) return
    val urls = remember(pictures) { pictures.map { it.url } }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        val width = maxWidth.value.toDouble()
        if (!width.isFinite() || width <= 0) return@BoxWithConstraints
        val single = pictures.singleOrNull()
        val singleRatio = single?.ratio
        val height = if (single?.width != null && singleRatio != null) {
            minOf(width, single.width) / maxOf(galleryRatio, singleRatio)
        } else width / galleryRatio
        key(pictures) {
            val pager = rememberPagerState { pictures.size }
            Box(Modifier.fillMaxWidth().height(height.toFloat().dp)) {
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.fillMaxSize(),
                    userScrollEnabled = pictures.size > 1,
                    overscrollEffect = null,
                    // shortcut: native drag/decay with Flutter's default snap spring; custom gesture preferences need a shared pager.
                    flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = spring(stiffness = 438.64908f)),
                ) { index ->
                    val pic = pictures[index]
                    Box(Modifier.fillMaxSize().clickable(
                        interactionSource = null, indication = null, role = Role.Button, onClickLabel = "查看图片",
                    ) { openImage(urls, index) }, contentAlignment = Alignment.Center) {
                        val ratio = pic.ratio
                        val size = if (!pic.isLong && ratio != null) {
                            Modifier.size(minOf(width, height * ratio).toFloat().dp, minOf(height, width / ratio).toFloat().dp)
                        } else Modifier.fillMaxSize()
                        OpusHeaderImage(pic.url, "图片 ${index + 1}/${pictures.size}", size, minQuality = 60,
                            contentScale = if (pic.isLong) ContentScale.Crop else ContentScale.Inside)
                        if (pic.isLong) FeedBadge("长图", Modifier.align(AbsoluteAlignment.BottomRight).padding(12.dp))
                    }
                }
                FeedBadge("${pager.currentPage + 1}/${pictures.size}",
                    Modifier.align(AbsoluteAlignment.TopRight).padding(6.dp), gray = true)
            }
        }
    }
}

@Composable
internal fun ArticleOpusMetadata(tribees: JsonArray?, collection: JsonObject?, openLink: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    if (!tribees.isNullOrEmpty()) {
        SelectionContainer {
            Column(Modifier.fillMaxWidth()) {
                for (entry in tribees) {
                    val tribee = entry as? JsonObject ?: continue
                    val jump = tribee.str("jump_url").takeIf(String::isNotBlank)
                    Row(Modifier.padding(bottom = 8.dp).fillMaxWidth()
                        .opusMetadataCard(6, jump?.let { { openLink(it) } })
                        .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OpusHeaderImage(opusHeaderImageUrl(tribee.str("face_url")), null,
                            Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)), minQuality = 10,
                            contentScale = ContentScale.Crop, tile = true)
                        Spacer(Modifier.width(10.dp))
                        Text(tribee.str("name", "null") + tribee.str("suffix"), Modifier.weight(1f, fill = false))
                        Box(Modifier.width(20.dp).height(20.dp), contentAlignment = Alignment.Center) {
                            VerticalDivider(Modifier.fillMaxHeight(), color = colors.outline.copy(alpha = .4f))
                        }
                        Text(tribee.str("dyn_count_text") + " · " + tribee.str("latest_time_text"),
                            fontSize = 13.sp, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (collection != null) {
        // Pass the collection's public URL so the existing link handler opens the native articleList route.
        val id = collection.str("id").toLongOrNull()?.takeIf { it > 0 }
        val openCollection = id?.let { { openLink("https://www.bilibili.com/read/mobile-readlist/rl$it") } }
        DisableSelection {
            Row(Modifier.padding(bottom = 10.dp).fillMaxWidth().opusMetadataCard(8, openCollection).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(collection.str("title"))
                    val label = buildAnnotatedString {
                        appendInlineContent("article")
                        append(collection.str("name", "null") + " · " + collection.str("count", "null"))
                    }
                    val iconSize = with(LocalDensity.current) { 18.dp.toSp() }
                    Text(label, fontSize = 13.sp, color = colors.outline, inlineContent = mapOf(
                        "article" to InlineTextContent(Placeholder(iconSize, iconSize, PlaceholderVerticalAlign.Center)) {
                            Icon(Icons.Outlined.Article, null, Modifier.fillMaxSize(), tint = colors.outline)
                        },
                    ))
                }
                Icon(Icons.Filled.KeyboardArrowRight, null, tint = colors.outline)
            }
        }
    }
}

@Composable
private fun Modifier.opusMetadataCard(radius: Int, onClick: (() -> Unit)?): Modifier {
    val base = clip(RoundedCornerShape(radius.dp)).background(MaterialTheme.colorScheme.onInverseSurface)
    return if (onClick == null) base else base.clickable(role = Role.Button, onClick = onClick)
}

private val opusHeaderHttp = Regex("^(?:https?:)?//", RegexOption.IGNORE_CASE)
private val opusHeaderSuffix = Regex("""(@(?:\d+[a-z]_?)*)(\..*)?$""", RegexOption.IGNORE_CASE)

private fun opusHeaderImageUrl(raw: String): String? = replyImage(raw.trim().replaceFirst(opusHeaderHttp, "https://"))

private fun opusHeaderThumbnail(url: String, quality: Int): String {
    val suffix = opusHeaderSuffix.find(url) ?: return "$url@${quality}q.webp"
    val (options, extension) = suffix.destructured
    return url.replaceRange(suffix.range, "${options}_${quality}q" + extension.ifEmpty { ".webp" })
}

@Composable
private fun OpusHeaderImage(
    url: String?, description: String?, modifier: Modifier, minQuality: Int, contentScale: ContentScale, tile: Boolean = false,
) {
    val context = LocalContext.current
    val quality = maxOf(minQuality, LocalArticleImageQuality.current)
    val request = remember(context, url, quality) {
        url?.let { ImageRequest.Builder(context).data(opusHeaderThumbnail(it, quality)).crossfade(120).build() }
    }
    val loadingId = remember(context) { context.resources.getIdentifier("mine_loading", "drawable", context.packageName) }
    val loading = if (loadingId != 0) painterResource(loadingId) else null
    var previous by remember(url) { mutableStateOf<Painter?>(null) }
    val imageModifier = if (tile && previous == null) {
        modifier.background(MaterialTheme.colorScheme.onInverseSurface.copy(alpha = .4f))
    } else modifier
    AsyncImage(request, description, imageModifier, contentScale = contentScale, placeholder = previous ?: loading,
        error = loading.takeIf { tile }, fallback = loading.takeIf { tile }, onSuccess = { previous = it.painter })
}
