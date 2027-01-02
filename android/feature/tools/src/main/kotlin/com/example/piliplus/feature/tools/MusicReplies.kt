package com.example.piliplus.feature.tools

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.designsystem.AlertDialog
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

internal val toolDateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MusicComposer(state: MusicUiState, model: MusicViewModel) {
    ModalBottomSheet(onDismissRequest = model::dismissComposer, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val focus = remember { FocusRequester() }
        Row(Modifier.fillMaxWidth().padding(12.dp).imePadding(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(state.draft, model::edit, Modifier.weight(1f).focusRequester(focus), minLines = 2,
                maxLines = 6, enabled = !state.busy, placeholder = { Text(state.parent?.let { "回复 @${it.name}" } ?: "发一条友善的评论") })
            TextButton(onClick = model::send, enabled = !state.busy && state.draft.isNotBlank()) { Text("发送") }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MusicReplyRow(
    id: String, item: MusicDetail, reply: MusicReply, model: MusicViewModel, navigate: ToolNavigate,
    picture: (String) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(false) }
    var save by remember { mutableStateOf(false) }
    val context = LocalContext.current
    fun open(child: Long? = null) {
        navigate("/replyDetail", buildMap {
            put("oid", item.oid.toString())
            put("type", item.type.toString())
            put("root", reply.id.toString())
            put("enterUri", musicShareUrl(id))
            if (child != null) put("secondRpId", child.toString())
        })
    }
    Column(Modifier.fillMaxWidth().combinedClickable(onClick = { open() }, onLongClick = { menu = true })) {
        ReplyContent(reply, user = { navigate("/member", mapOf("mid" to reply.mid.toString())) }, picture = picture, relativeTime = true) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("回复", Modifier.clickable { model.compose(reply) }.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outline, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                Reaction(if (reply.action == 2) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown,
                    if (reply.action == 2) "已踩" else "点踩", reply.action == 2) { model.react(reply, 2) }
                Reaction(if (reply.action == 1) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                    if (reply.action == 1) "已赞" else "点赞", reply.action == 1) { model.react(reply, 1) }
                Text(musicCount(reply.likes), fontSize = 12.sp,
                    color = if (reply.action == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                Box {
                    Reaction(Icons.Default.MoreHoriz, "更多", false) { menu = true }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("复制全部") }, onClick = { menu = false; context.copyToolText(reply.text) })
                        DropdownMenuItem(text = { Text("自由复制") }, onClick = { menu = false; selection = true })
                        DropdownMenuItem(text = { Text("保存评论") }, onClick = { menu = false; save = true })
                        if (reply.canDelete) DropdownMenuItem(text = { Text("删除") }, onClick = { menu = false; confirm = true })
                    }
                }
            }
            if (reply.children.isNotEmpty() || reply.count > 0) {
                Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(6.dp))
                    .clickable { open() }.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    reply.children.forEach { child ->
                        Text(buildAnnotatedString {
                            withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) { append("${child.name}：") }
                            append(child.text)
                        }, Modifier.clickable { open(child.id) }, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (reply.count > reply.children.size) Text(
                        (if (reply.upReply) "UP主等人 " else "") + "共${reply.count}条回复",
                        color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
                }
            }
        }
        HorizontalDivider(Modifier.padding(start = 60.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = .1f))
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("删除评论") },
        text = { Text("确定删除这条评论吗？\n\n${reply.text}") },
        confirmButton = { TextButton(onClick = { confirm = false; model.delete(reply) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } })
    if (selection) AlertDialog(onDismissRequest = { selection = false },
        text = { SelectionContainer { Text(reply.text, Modifier.verticalScroll(rememberScrollState())) } },
        confirmButton = { TextButton(onClick = { selection = false }) { Text("确定") } })
    if (save) MusicReplyPoster(id, item, reply) { save = false }
}

@Composable
private fun Reaction(icon: ImageVector, label: String, active: Boolean, click: () -> Unit) {
    IconButton(onClick = click, modifier = Modifier.size(36.dp)) {
        Icon(icon, label, Modifier.size(17.dp), tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
    }
}

internal fun replyTimeText(seconds: Long, relative: Boolean, nowSeconds: Long = System.currentTimeMillis() / 1000): String {
    if (seconds !in 1..253402300799L) return ""
    if (!relative) return toolDateFormat.format(Instant.ofEpochSecond(seconds))
    val diff = (nowSeconds - seconds).coerceAtLeast(0)
    val minutes = diff / 60
    if (minutes < 1) return "刚刚"
    if (minutes < 60) return "${minutes}分钟前"
    val hours = minutes / 60
    if (hours < 24) return "${hours}小时前"
    val zone = ZoneId.systemDefault()
    val nowDate = Instant.ofEpochSecond(nowSeconds).atZone(zone)
    val date = Instant.ofEpochSecond(seconds).atZone(zone)
    val days = ChronoUnit.DAYS.between(date.toLocalDate(), nowDate.toLocalDate())
    if (days == 1L) return "昨天 " + date.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT))
    if (days in 0L..3L) return "${days}天前"
    return date.format(DateTimeFormatter.ofPattern(if (nowDate.year == date.year) "MM-dd" else "yyyy-MM-dd", Locale.ROOT))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReplyContent(
    reply: MusicReply, user: (() -> Unit)? = null, picture: ((String) -> Unit)? = null,
    relativeTime: Boolean = false, actions: @Composable () -> Unit = {},
) {
    val profile = if (user == null || reply.mid <= 0) Modifier else Modifier.clickable(onClick = user)
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        MusicImage(reply.face, Modifier.size(34.dp).then(profile), avatar = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(reply.name, profile, color = MaterialTheme.colorScheme.outline, fontSize = 13.sp)
                if (reply.level > 0) MusicBadge("LV${reply.level}")
            }
            val time = replyTimeText(reply.time, relativeTime)
            Text(time + if (reply.location.isNotBlank()) " • ${reply.location}" else "",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
            Text(reply.text, style = MaterialTheme.typography.bodyMedium)
            if (reply.pictures.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                reply.pictures.forEach { url ->
                    MusicImage(url, Modifier.size(80.dp).then(if (picture == null) Modifier else Modifier.clickable { picture(url) }))
                }
            }
            actions()
        }
    }
}
