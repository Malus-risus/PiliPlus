package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.example.piliplus.core.designsystem.Dialog
import java.net.URI
import kotlinx.serialization.json.JsonObject

// Imported archives must never resolve a content: or file: URI through Coil.
internal fun replyImage(raw: String): String? {
    val url = secureImage(raw)
    if (!url.startsWith("https://")) return null
    val uri = try { URI(url) } catch (_: java.net.URISyntaxException) { return null }
    return url.takeIf { uri.host != null && uri.userInfo == null }
}

internal data class ReplyGrid(val columns: Int, val width: Float, val height: Float = width)

internal fun replyGrid(available: Float, count: Int, width: Long, height: Long): ReplyGrid {
    val max = available.coerceIn(10f, 525f)
    if (count == 2) return ReplyGrid(2, (max - 5) / 2)
    val cell = (max - 10) / 3
    if (count > 1) return ReplyGrid(if (count == 4) 2 else 3, cell)
    val w = width.coerceAtLeast(1).toFloat()
    val h = height.coerceAtLeast(1).toFloat()
    val target = when {
        w / h > 1.45f -> max
        h / w < 1.5f -> cell * 2
        else -> cell * 1.5f
    }
    val size = if (w == 1f) target else minOf(target, w)
    return ReplyGrid(1, size, size * minOf(h / w, 2.6f))
}

@Composable
internal fun MyReplyPictures(content: JsonObject) {
    val pictures = remember(content) {
        content.list("pictures").mapNotNull { pic -> replyImage(pic.str("imgSrc"))?.let { it to pic } }
    }
    if (pictures.isEmpty()) return
    var preview by remember(content) { mutableIntStateOf(-1) }
    val count = pictures.size
    BoxWithConstraints(Modifier.padding(top = 6.dp, bottom = 4.dp)) {
        val first = pictures.first().second
        val grid = replyGrid(maxWidth.value, count, first.number("imgWidth"), first.number("imgHeight"))
        val cols = grid.columns
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (start in pictures.indices step cols) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (i in start until minOf(start + cols, count)) {
                    val (url, pic) = pictures[i]
                    val long = pic.number("imgWidth") > 100 && pic.number("imgHeight") > pic.number("imgWidth") * 2.6
                    val left = i == start
                    val right = i == start + cols - 1 || i == count - 1
                    val bottom = i + cols >= count
                    val shape = RoundedCornerShape(
                        topStart = if (start == 0 && left) 10.dp else 0.dp,
                        topEnd = if (start == 0 && right) 10.dp else 0.dp,
                        bottomStart = if (bottom && left) 10.dp else 0.dp,
                        bottomEnd = if (bottom && right) 10.dp else 0.dp,
                    )
                    AsyncImage(url, "图片 ${i + 1}/$count", Modifier.size(grid.width.dp, grid.height.dp)
                        .clip(shape).clickable { preview = i }, contentScale = ContentScale.Crop,
                        alignment = if (long) Alignment.TopCenter else Alignment.Center)
                }
            }
        }
    }
    if (preview >= 0) Dialog(onDismissRequest = { preview = -1 },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val pager = rememberPagerState(initialPage = preview) { count }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, Modifier.fillMaxSize()) { index ->
                AsyncImage(pictures[index].first, "图片 ${index + 1}/$count",
                    Modifier.fillMaxSize().clickable(onClickLabel = "关闭") { preview = -1 }, contentScale = ContentScale.Fit)
            }
            if (count > 1) Text("${pager.currentPage + 1}/$count", Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding().padding(16.dp), color = Color.White)
        }
    }
}
