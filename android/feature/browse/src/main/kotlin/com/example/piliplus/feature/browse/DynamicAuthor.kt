package com.example.piliplus.feature.browse

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ForwardToInbox
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.designsystem.PiliPlusTheme
import java.time.DateTimeException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Composable
internal fun DynamicAuthor(
    item: BrowseItem,
    navigate: (String, Map<String, String>) -> Unit,
    more: (() -> Unit)?,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
) {
    val author = item.raw.obj("modules").obj("module_author")
    val mid = author.str("mid")
    val colors = MaterialTheme.colorScheme
    val pubTime = author.str("pub_ts").toLongOrNull()?.let { seconds ->
        try { browsePubdate(seconds) } catch (_: DateTimeException) { "" }
    } ?: (author["pub_time"] as? JsonPrimitive)?.contentOrNull
    val badge = author.str("badge_text")
    val vip = author.obj("vip")
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val profile = if (interactive && author.str("type") == "AUTHOR_TYPE_NORMAL" && mid.isNotEmpty()) {
            Modifier.clickable { navigate("member", mapOf("mid" to mid)) }
        } else Modifier
        Row(Modifier.weight(1f).then(profile), verticalAlignment = Alignment.CenterVertically) {
            BrowseAvatarImage(item.cover, Modifier.size(40.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(item.title, fontSize = 14.sp,
                    color = if (vip.number("status") > 0 && vip.number("type") == 2L) PiliPlusTheme.colors.vipColor
                        else LocalContentColor.current,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (pubTime != null) {
                    Text(buildAnnotatedString {
                        append(pubTime)
                        (author["pub_action"] as? JsonPrimitive)?.contentOrNull?.let { append(" $it") }
                        if (badge.isNotEmpty()) withStyle(SpanStyle(color = colors.secondary)) { append("    $badge") }
                    }, fontSize = 11.sp, color = colors.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (more != null) IconButton(onClick = more, enabled = interactive, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Outlined.MoreVert, "更多", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline)
        }
    }
}

internal fun Context.shareDynamic(id: String, onNotice: (String) -> Unit) {
    try {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
            .setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://www.bilibili.com/opus/$id"), null))
    } catch (error: RuntimeException) {
        onNotice(error.message ?: "分享失败")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DynamicAuthorMenu(
    item: BrowseItem,
    onAddLater: ((String) -> Unit)?,
    onMessage: ((JsonObject) -> Unit)?,
    onBlock: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    onRemove: (() -> Unit)?,
    onNotice: (String) -> Unit,
    dismiss: () -> Unit,
) {
    val context = LocalContext.current
    val bvid = dynamicMenuBvid(item.raw) ?: dynamicMenuBvid(item.raw.obj("orig"))
    ModalBottomSheet(onDismissRequest = dismiss, dragHandle = null,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Box(Modifier.fillMaxWidth().height(35.dp).clickable(onClick = dismiss), contentAlignment = Alignment.Center) {
            Box(Modifier.size(32.dp, 3.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(1.5.dp)))
        }
        if (bvid != null && onAddLater != null) DynamicMenuRow("稍后再看", Icons.Outlined.WatchLater) {
            dismiss()
            onAddLater(bvid)
        }
        DynamicMenuRow("分享动态", Icons.Outlined.Share) {
            dismiss()
            context.shareDynamic(item.id, onNotice)
        }
        if (onMessage != null && canShareDynamicToMessage(item.raw)) {
            DynamicMenuRow("分享至消息", Icons.Filled.ForwardToInbox) {
                dismiss()
                val content = dynamicMessageShareContent(item.raw)
                if (content == null) onNotice("动态资料不完整，无法分享") else onMessage(content)
            }
        }
        if (onBlock != null && item.raw.obj("modules").obj("module_author").number("mid") > 0) {
            DynamicMenuRow("临时屏蔽：${item.title}", Icons.Outlined.VisibilityOff) {
                dismiss()
                onBlock()
            }
        }
        if (onEdit != null) DynamicMenuRow("编辑动态", Icons.Outlined.EditNote) {
            dismiss()
            onEdit()
        }
        if (onRemove != null) CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.error) {
            DynamicMenuRow("删除", Icons.Outlined.DeleteOutline) {
                dismiss()
                onRemove()
            }
        }
    }
}

internal fun dynamicMenuBvid(item: JsonObject): String? {
    val module = when (item.str("type")) {
        "DYNAMIC_TYPE_AV" -> "archive"
        "DYNAMIC_TYPE_UGC_SEASON" -> "ugc_season"
        else -> return null
    }
    return item.textAt("modules", "module_dynamic", "major", module, "bvid").takeIf(String::isNotEmpty)
}

@Composable
private fun DynamicMenuRow(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(19.dp))
        Spacer(Modifier.width(16.dp))
        Text(label, fontSize = 14.sp)
    }
}
