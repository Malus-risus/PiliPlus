package com.example.piliplus.feature.tools

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.example.piliplus.core.designsystem.Dialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun qrMatrix(value: String) = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 1, 1,
    mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.CHARACTER_SET to "UTF-8"))

@Composable
internal fun ToolQr(value: String, modifier: Modifier, color: Color = Color.Black) {
    val matrix by produceState<com.google.zxing.common.BitMatrix?>(null, value) {
        this.value = withContext(Dispatchers.Default) { qrMatrix(value) }
    }
    val code = matrix ?: return
    Canvas(modifier) {
        val cell = size.minDimension / code.width
        for (y in 0 until code.height) for (x in 0 until code.width) {
            if (code[x, y]) drawRect(color, Offset(x * cell, y * cell), Size(cell, cell))
        }
    }
}

@Composable
internal fun MusicReplyPoster(id: String, item: MusicDetail, reply: MusicReply, dismiss: () -> Unit) {
    val uri = remember(id, reply.id) { musicReplyUri(id, item.type, item.oid, reply.id) }
    ReplyPoster(uri, dismiss, item.cover, item.title, item.publish) { ReplyContent(reply) }
}

@Composable
fun ReplyPoster(
    uri: String, dismiss: () -> Unit, cover: String = "", title: String = "", publish: String = "",
    content: @Composable () -> Unit,
) {
    val now = remember { toolDateFormat.format(Instant.now()) }
    val context = LocalContext.current
    var show by remember { mutableStateOf(true) }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val layer = rememberGraphicsLayer()
        val name = remember { "PiliPlus_评论_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")) + ".png" }
        val export = imageAction("poster", name, dismiss) { layer.toImageBitmap() }
        val colors = MaterialTheme.colorScheme
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 525.dp).verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 80.dp)) {
                Column(Modifier.drawWithContent {
                    layer.record { this@drawWithContent.drawContent() }
                    drawLayer(layer)
                }.background(colors.surface, RoundedCornerShape(12.dp))) {
                    content()
                    if (cover.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(81.dp)
                        .background(colors.inverseOnSurface, RoundedCornerShape(8.dp)).padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MusicImage(cover, Modifier.size(65.dp))
                        Column(Modifier.weight(1f)) {
                            Text(title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            runCatching { LocalDate.parse(publish.take(10)) }.getOrNull()?.let {
                                Text(it.toString(), color = colors.outline, fontSize = 13.sp)
                            }
                        }
                    }
                    AnimatedVisibility(show) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("PiliPlus", Modifier.weight(1f), color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleLarge)
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("识别二维码，查看评论", color = colors.onSurfaceVariant, fontSize = 14.sp)
                                Text(now, color = colors.outline, fontSize = 13.sp)
                            }
                            Spacer(Modifier.width(12.dp))
                            ToolQr(uri, Modifier.size(88.dp).clickable(onClickLabel = "复制") { context.copyToolText(uri) }
                                .background(Color.White).padding(3.dp))
                        }
                    }
                    if (!show) Spacer(Modifier.height(12.dp))
                }
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 25.dp),
                horizontalArrangement = Arrangement.spacedBy(40.dp, Alignment.CenterHorizontally)) {
                PosterButton(Icons.Default.Clear, "关闭", dismiss)
                PosterButton(if (show) Icons.Default.VisibilityOff else Icons.Default.Visibility, if (show) "隐藏" else "显示") { show = !show }
                PosterButton(Icons.Default.Share, "分享") { export(true) }
                PosterButton(Icons.Default.SaveAlt, "保存") { export(false) }
            }
        }
    }
}

@Composable
private fun PosterButton(icon: ImageVector, label: String, action: () -> Unit) {
    IconButton(onClick = action, modifier = Modifier.size(42.dp).background(MaterialTheme.colorScheme.inverseOnSurface, CircleShape)) {
        Icon(icon, label, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
