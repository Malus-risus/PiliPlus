package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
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

private fun JsonObject.dimension(key: String) = str(key).toFloatOrNull()?.takeIf { it.isFinite() && it > 0 } ?: 1f

internal fun replyGrid(available: Float, count: Int, width: Number, height: Number): ReplyGrid {
    val max = available.coerceIn(10f, 525f)
    if (count == 2) return ReplyGrid(2, (max - 5) / 2)
    val cell = (max - 10) / 3
    if (count > 1) return ReplyGrid(if (count == 4) 2 else 3, cell)
    val w = width.toFloat().coerceAtLeast(1f)
    val h = height.toFloat().coerceAtLeast(1f)
    val target = when {
        w / h > 1.45f -> max
        h / w < 1.5f -> cell * 2
        else -> cell * 1.5f
    }
    val size = if (w == 1f) target else minOf(target, w)
    return ReplyGrid(1, size, size * minOf(h / w, 2.6f))
}

@Composable
internal fun MyReplyPictures(content: JsonObject, onPictureAction: ((List<String>, Boolean) -> Unit)?) {
    val pictures = remember(content) {
        content.list("pictures").mapNotNull { pic -> replyImage(pic.str("imgSrc"))?.let { it to pic } }
    }
    if (pictures.isEmpty()) return
    var preview by remember(content) { mutableIntStateOf(-1) }
    val count = pictures.size
    BoxWithConstraints(Modifier.padding(top = 6.dp, bottom = 4.dp)) {
        val first = pictures.first().second
        val grid = replyGrid(maxWidth.value, count, first.dimension("imgWidth"), first.dimension("imgHeight"))
        val cols = grid.columns
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (start in pictures.indices step cols) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (i in start until minOf(start + cols, count)) {
                    val (url, pic) = pictures[i]
                    val width = pic.dimension("imgWidth")
                    val long = width > 100 && pic.dimension("imgHeight") > width * 2.6
                    val left = i == start
                    val right = i == start + cols - 1 || i == count - 1
                    val bottom = i + cols >= count
                    val shape = RoundedCornerShape(
                        topStart = if (start == 0 && left) 10.dp else 0.dp,
                        topEnd = if (start == 0 && right) 10.dp else 0.dp,
                        bottomStart = if (bottom && left) 10.dp else 0.dp,
                        bottomEnd = if (bottom && right) 10.dp else 0.dp,
                    )
                    Box {
                        val image = Modifier.size(grid.width.dp, grid.height.dp).clip(shape)
                        val gestures = if (onPictureAction == null) image.clickable(role = Role.Button) { preview = i } else {
                            var touch by remember(content) { mutableStateOf(IntOffset.Zero) }
                            var open by remember(content) { mutableStateOf(false) }
                            if (open) Box(Modifier.absoluteOffset { touch }) {
                                fun act(urls: List<String>, share: Boolean) {
                                    open = false
                                    onPictureAction(urls, share)
                                }
                                DropdownMenu(expanded = true, onDismissRequest = { open = false }) {
                                    DropdownMenuItem(text = { Text("分享", fontSize = 14.sp) },
                                        onClick = { act(listOf(url), true) }, modifier = Modifier.height(42.dp))
                                    DropdownMenuItem(text = { Text("保存图片", fontSize = 14.sp) },
                                        onClick = { act(listOf(url), false) }, modifier = Modifier.height(42.dp))
                                    if (count > 1) DropdownMenuItem(text = { Text("保存全部", fontSize = 14.sp) },
                                        onClick = { act(pictures.map { it.first }, false) }, modifier = Modifier.height(42.dp))
                                }
                            }
                            // Observe only the anchor. combinedClickable handles long-press haptics and accessibility.
                            image.pointerInput(content) {
                                awaitEachGesture {
                                    touch = awaitFirstDown(false, PointerEventPass.Initial).position.round()
                                }
                            }.combinedClickable(role = Role.Button, onLongClick = { open = true }, onClick = { preview = i })
                        }
                        AsyncImage(url, "图片，第 ${i + 1} 张，共 $count 张", gestures, contentScale = ContentScale.Crop,
                            alignment = if (long) Alignment.TopCenter else Alignment.Center)
                        if (long) FeedBadge("长图", Modifier.align(Alignment.BottomEnd).padding(8.dp))
                    }
                }
            }
        }
    }
    if (preview >= 0) BrowseImagePreview(pictures.map { it.first }, preview) { preview = -1 }
}

@Composable
internal fun BrowseImagePreview(images: List<String>, initialPage: Int, onDismiss: () -> Unit) {
    if (initialPage !in images.indices) return
    val count = images.size
    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val pager = rememberPagerState(initialPage = initialPage) { count }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(pager, Modifier.fillMaxSize()) { index ->
                AsyncImage(images[index], "图片 ${index + 1}/$count",
                    Modifier.fillMaxSize().clickable(onClickLabel = "关闭", onClick = onDismiss), contentScale = ContentScale.Fit)
            }
            if (count > 1) Text("${pager.currentPage + 1}/$count", Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding().padding(16.dp), color = Color.White)
        }
    }
}
