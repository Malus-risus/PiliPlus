package com.example.piliplus.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject

private val chatTimeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

internal fun superChatColor(hex: String, fallback: Color, medal: Boolean = false): Color {
    val digits = hex.removePrefix("#")
    if (digits.length != 6 && digits.length != 8) return fallback
    val n = digits.toLongOrNull(16) ?: return fallback
    return if (medal && digits.length == 8) Color((((n and 255) shl 24) or (n shr 8)).toInt())
        else Color((n or 0xff000000).toInt())
}

internal fun superChatFileName(item: LiveSuperChat): String {
    val name = item.userInfo.name.map { if (it.isISOControl() || it in "/\\:*?\"<>|") '_' else it }
        .joinToString("").take(40)
    return "Bili_SuperChat_${item.roomId}_${name}_￥${item.price}_${item.id}.png"
}

@Composable
internal fun LiveMedalBadge(medal: JsonObject) {
    val name = medal.text("name")
    val level = medal.number("level")
    if (name.isEmpty() || level <= 0) return
    val background = superChatColor(medal.text("v2_medal_color_start"), Color.Transparent, medal = true)
    val foreground = superChatColor(medal.text("v2_medal_color_text"), Color.White)
    Text(buildAnnotatedString {
        append(name)
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(" $level") }
    }, Modifier.background(background, RoundedCornerShape(10.dp)).padding(horizontal = 6.dp, vertical = 3.dp),
        color = foreground, fontSize = 10.sp, lineHeight = 1.em, maxLines = 1)
}

@Composable
internal fun LiveSuperChatCard(
    item: LiveSuperChat, persistent: Boolean, onRemove: () -> Unit, onReport: () -> Unit,
    onUploader: (Long) -> Unit, onNotice: (String) -> Unit, onSave: (LiveSuperChat) -> Unit,
    navigate: (String, Map<String, String>) -> Unit,
) = key(item, persistent) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val remove by rememberUpdatedState(onRemove)
    var open by remember { mutableStateOf(false) }
    var position by remember { mutableStateOf(Offset.Zero) }
    var seconds by remember {
        mutableStateOf(if (persistent) null else (item.endTime - System.currentTimeMillis() / 1000).takeIf { it > 0 })
    }
    LaunchedEffect(open) {
        if (persistent || open) return@LaunchedEffect
        while (true) {
            delay(1000)
            val remaining = seconds ?: 0L
            if (remaining <= 0) {
                remove()
                break
            }
            seconds = remaining - 1
        }
    }
    fun copy(text: String) {
        open = false
        context.copyPlayerText(text)
        onNotice("已复制")
    }
    val gesture = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull() ?: continue
                if (change.changedToUpIgnoreConsumed()) position = change.position
            }
        }
    }.clickable { open = true }
    SuperChatContent(item, seconds, gesture, navigate) {
        DropdownMenu(open, { open = false }, offset = with(density) {
            DpOffset(position.x.toDp(), position.y.toDp() - 61.dp)
        }) {
            DropdownMenuItem({ Text("访问: ${item.userInfo.name}", fontSize = 13.sp) },
                { open = false; onUploader(item.uid) }, Modifier.height(38.dp))
            DropdownMenuItem({ Text("复制 SC 文本", fontSize = 13.sp) }, { copy(item.message) }, Modifier.height(38.dp))
            DropdownMenuItem({ Text("复制 SC 信息", fontSize = 13.sp) }, { copy(item.copyJson()) }, Modifier.height(38.dp))
            DropdownMenuItem({ Text("保存为图片", fontSize = 13.sp) }, { open = false; onSave(item) }, Modifier.height(38.dp))
            DropdownMenuItem({ Text("举报", fontSize = 13.sp) }, { open = false; onReport() }, Modifier.height(38.dp))
        }
    }
}

@Composable
private fun SuperChatContent(
    item: LiveSuperChat, seconds: Long?, gesture: Modifier = Modifier,
    navigate: ((String, Map<String, String>) -> Unit)? = null,
    menu: @Composable () -> Unit = {},
) {
    val user = item.userInfo
    val bottom = superChatColor(item.backgroundBottomColor, Color(0xff2a60b2))
    val top = superChatColor(item.backgroundColor, Color(0xffedf5ff))
    val foreground = superChatColor(item.messageFontColor, Color.White)
    val shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(61.dp).clip(shape).background(top).border(1.dp, bottom, shape).then(gesture)) {
            item.backgroundImage?.let { image ->
                AsyncImage(liveEmoteImageUrl(image, 10, LocalLiveEmotePreferences.current.int("defaultPicQa", 10)),
                    null, Modifier.matchParentSize(), contentScale = ContentScale.Inside, alignment = AbsoluteAlignment.TopRight)
            }
            Row(Modifier.fillMaxSize().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(45.dp), contentAlignment = Alignment.Center) {
                    LiveEmoteImage(user.face, null, Modifier.fillMaxSize().clip(CircleShape), fit = ContentScale.Crop)
                    user.faceFrame?.takeIf { it.isNotEmpty() }?.let {
                        AsyncImage(https(it), null, Modifier.requiredSize(52.2.dp))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        item.medal?.let { LiveMedalBadge(it) }
                        Text(user.name, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = superChatColor(user.nameColor, Color(0xff666666)), style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                        Text("￥${item.price}", color = bottom, style = MaterialTheme.typography.bodyMedium)
                        if (seconds == null) {
                            val date = remember(item.startTime) {
                                val time = Instant.ofEpochSecond(item.startTime.coerceIn(-62135596800L, 253402300799L))
                                chatTimeFormat.format(time.atZone(ZoneId.systemDefault()))
                            }
                            Text(date, color = bottom, fontSize = 13.5.sp, maxLines = 1)
                        }
                    }
                }
                if (seconds != null) Text(seconds.toString(), fontSize = 14.sp, color = Color(0xff9e9e9e))
            }
            menu()
        }
        Box(Modifier.fillMaxWidth().background(bottom, RoundedCornerShape(bottomStart = 8.dp, bottomEnd = 8.dp)).padding(8.dp)) {
            if (navigate == null) Text(item.message, color = foreground, style = MaterialTheme.typography.bodyMedium)
            else SuperChatMessage(item.message, foreground, bottom, navigate)
        }
    }
}

@Composable
private fun SuperChatMessage(text: String, color: Color, background: Color, navigate: (String, Map<String, String>) -> Unit) {
    val selection = rememberSelectionState()
    val actions = Modifier.appendTextContextMenuComponents {
        val value = selection.selectedTexts.joinToString("") { it.text }
        if (value.isNotEmpty()) {
            item("sc-video", "视频") {
                close()
                selection.clear()
                navigate("video", mapOf("bvid" to value))
            }
            item("sc-search", "搜索") {
                close()
                selection.clear()
                navigate("searchResult", mapOf("keyword" to value))
            }
        }
    }
    val colors = TextSelectionColors(lerp(background, Color.White, 0.26f), lerp(background, Color.Black, 0.26f))
    CompositionLocalProvider(LocalTextSelectionColors provides colors) {
        SelectionContainer(state = selection, modifier = actions) {
            Text(text, color = color, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

// Render the time-stamped card separately so a countdown, menu or fullscreen scale never enters the PNG.
@Composable
internal fun SuperChatExport(
    item: LiveSuperChat,
    save: (String, suspend () -> ImageBitmap) -> Unit,
    notice: (String) -> Unit,
    done: () -> Unit,
) {
    val layer = rememberGraphicsLayer()
    val fontScale = LocalDensity.current.fontScale
    CompositionLocalProvider(LocalDensity provides Density(3f, fontScale)) {
        Layout(content = {
            Box(Modifier.drawWithContent { layer.record { this@drawWithContent.drawContent() } }) {
                SuperChatContent(item, seconds = null)
            }
        }, modifier = Modifier.fillMaxSize().clearAndSetSemantics {}) { measurables, constraints ->
            val card = measurables.single().measure(Constraints.fixedWidth(400.dp.roundToPx()))
            layout(constraints.maxWidth, constraints.maxHeight) { card.place(0, 0) }
        }
    }
    LaunchedEffect(item) {
        try {
            withFrameNanos { }
            delay(300)
            withFrameNanos { }
            val bitmap = layer.toImageBitmap()
            save(superChatFileName(item)) { bitmap }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { notice("保存失败") }
        finally { done() }
    }
}
