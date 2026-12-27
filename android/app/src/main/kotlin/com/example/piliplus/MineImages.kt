package com.example.piliplus

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

private val thumbRegex = Regex("""(@(?:\d+[a-z]_?)*)(\..*)?$""", RegexOption.IGNORE_CASE)

internal data class MineImages(
    val quality: Int = 10,
    val reduceLuxColor: Long = 0xffffffffL,
)

/** Matches Flutter ImageUtils.thumbnailUrl and http2https. */
internal fun mineThumbnailUrl(src: String, quality: Int = 10): String {
    if (src.isEmpty()) return ""
    val normalized = if (src.startsWith("http://")) "https://${src.removePrefix("http://")}"
    else if (src.startsWith("//")) "https:$src"
    else src
    val q = quality.coerceIn(1, 100)
    if (q == 100) return normalized
    var matched = false
    val updated = thumbRegex.replace(normalized) { match ->
        matched = true
        val suffix = match.groupValues[2].ifEmpty { ".webp" }
        "${match.groupValues[1]}_${q}q$suffix"
    }
    return if (matched) updated else "$normalized@${q}q.webp"
}

@Composable
internal fun MineImage(
    src: String,
    images: MineImages,
    modifier: Modifier = Modifier,
    avatar: Boolean = false,
    shape: Shape = if (avatar) CircleShape else RoundedCornerShape(10.dp),
) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val colorFilter = remember(dark, images.reduceLuxColor) {
        if (dark && images.reduceLuxColor != 0xffffffffL) {
            ColorFilter.tint(Color(images.reduceLuxColor), BlendMode.Modulate)
        } else null
    }
    val placeholder = painterResource(if (avatar) R.drawable.mine_noface else R.drawable.mine_loading)
    val background = MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = 0.4f)
    if (src.isEmpty()) {
        Box(modifier.clip(shape).background(background)) {
            Image(
                painter = placeholder,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                colorFilter = colorFilter,
            )
        }
    } else {
        val url = remember(src, images.quality) { mineThumbnailUrl(src, images.quality) }
        AsyncImage(
            model = url,
            contentDescription = null,
            placeholder = placeholder,
            error = placeholder,
            contentScale = ContentScale.Crop,
            colorFilter = colorFilter,
            modifier = modifier.clip(shape).background(background),
        )
    }
}
