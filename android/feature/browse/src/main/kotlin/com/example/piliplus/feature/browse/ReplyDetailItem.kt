package com.example.piliplus.feature.browse

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.OfflineBolt
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.R as DesignResources
import kotlinx.serialization.json.*

@Composable
internal fun ReplyDetailItem(
    item: BrowseItem,
    currentMid: Long?,
    navigate: (String, Map<String, String>) -> Unit,
    onReply: (() -> Unit)?,
    onLike: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onDialog: (() -> Unit)? = null,
    dialogue: Boolean = false,
    reason: String? = null,
    collapsed: Int = 0,
    onToggle: (() -> Unit)? = null,
    divider: Boolean = true,
    preferences: AppPreferences,
    onOpenThread: ((String?) -> Unit)? = null,
    onMore: ((BrowseItem) -> Unit)? = null,
) {
    val mid = item.raw.obj("member").number("mid", item.raw.number("mid"))
    val delete = onDelete?.takeIf { reason == null && mid > 0 && mid == currentMid }
    val longPress: (() -> Unit)? = when {
        onMore != null -> ({ onMore(item) })
        delete != null -> delete
        else -> null
    }
    val gestures = if (onOpenThread != null || longPress != null) Modifier.combinedClickable(
        onClickLabel = if (onOpenThread != null) "查看回复" else null,
        onClick = { onOpenThread?.invoke(null) },
        onLongClickLabel = if (onMore != null) "更多" else if (delete != null) "删除" else null,
        onLongClick = longPress,
    ) else Modifier
    val profile = if (reason == null && mid > 0) Modifier.clickable(onClickLabel = "用户主页") {
        navigate("member", mapOf("mid" to mid.toString()))
    } else Modifier
    val colors = MaterialTheme.colorScheme
    ReplyItemLayout(gestures, divider, root = item.id == item.arguments["root"],
        header = { ReplyHeaderLayout(item, profile, preferences) },
        content = {
            if (reason != null) Text(reason, color = colors.error, fontSize = 14.sp, lineHeight = 24.5.sp)
            else ReplyDetailContent(item, navigate, preferences, maxLines = if (onOpenThread != null) 6 else Int.MAX_VALUE,
                overflow = if (onOpenThread != null) TextOverflow.Visible else TextOverflow.Clip)
        },
        preview = if (onOpenThread == null || !replyPreviewData(item).visible) null
            else ({ ReplyPreview(item, preferences, navigate, onOpenThread, onMore) }),
        actions = {
        val fold = if (collapsed == 0) "折叠" else "展开 $collapsed 条评论"
        if (reason != null) {
            if (onToggle != null) ReplyAction(fold, onToggle)
            return@ReplyItemLayout
        }
        if (onReply != null) ReplyAction("回复", onReply, reply = true)
        val control = item.raw.obj("reply_control")
        val showDialog = onDialog != null
        val labels = item.raw.list("card_label").map { it.str("text_content") }.filter(String::isNotBlank)
        if (labels.isNotEmpty()) {
            Text(if (showDialog || onToggle != null) labels.first() else labels.joinToString("  "),
                Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontSize = 12.sp, color = colors.secondary)
        }
        if (showDialog) ReplyAction(if (dialogue) "跳转回复" else "查看对话", onDialog)
        else if (onToggle != null) ReplyAction(fold, onToggle)
        Spacer(Modifier.weight(1f))
        val liked = item.raw.flag("action") ?: control.flag("action") ?: false
        val tint = if (liked) colors.primary else colors.outline
        TextButton(onClick = { onLike?.invoke() }, enabled = onLike != null, contentPadding = PaddingValues(0.dp)) {
            Icon(if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                if (liked) "已赞" else "点赞", Modifier.size(16.dp), tint = tint)
            Spacer(Modifier.width(4.dp))
            Text(shortCount(item.raw.number("like")), color = tint, fontSize = 11.sp, maxLines = 1)
        }
        },
    )
}

@Composable
private fun ReplyItemLayout(
    modifier: Modifier, divider: Boolean, root: Boolean,
    header: @Composable () -> Unit, content: @Composable () -> Unit, preview: (@Composable () -> Unit)?,
    actions: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Both the root and threaded rows omit the divider. Only the root keeps wide-screen padding.
        val pad = maxWidth > 360.dp && (divider || root)
        val inset = Modifier.padding(start = if (pad) 57.dp else 12.dp, end = 14.dp)
        Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
            header()
            Column(inset.padding(top = 10.dp)) {
                content()
            }
            Row(Modifier.fillMaxWidth().padding(start = if (pad) 50.dp else 4.dp, end = if (pad) 9.dp else 8.dp,
                top = 4.dp, bottom = 5.dp).height(32.dp), horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically, content = actions)
            if (preview != null) Column(inset.padding(top = 5.dp, bottom = 12.dp)) { preview() }
            if (divider) HorizontalDivider(inset, thickness = .3.dp, color = colors.outline.copy(alpha = .08f))
        }
    }
}

@Composable
private fun ReplyAction(label: String, onClick: (() -> Unit)?, reply: Boolean = false) {
    val outline = MaterialTheme.colorScheme.outline
    TextButton(onClick = { onClick?.invoke() }, enabled = onClick != null, contentPadding = PaddingValues(0.dp)) {
        if (reply) {
            Icon(Icons.AutoMirrored.Filled.Reply, null, Modifier.size(18.dp), tint = outline.copy(alpha = .8f))
            Spacer(Modifier.width(3.dp))
        }
        Text(label, color = outline, fontSize = 12.sp, lineHeight = 12.sp, maxLines = 1)
    }
}

@Composable
private fun ReplyHeaderLayout(item: BrowseItem, profile: Modifier, preferences: AppPreferences) {
    val colors = MaterialTheme.colorScheme
    val member = item.raw.obj("member")
    val vip = member.obj("vip")
    val activeVip = vip.number("vipStatus") > 0
    val official = member.obj("official_verify").number("type", -1)
    val showMedal = preferences.bool("showMedal", true)
    val pendant = if (preferences.bool("showDynDecorate", true)) replyImage(member.textAt("pendant", "image")) else null
    val garb = member.obj("user_sailing").obj("cardbg")
    val card = replyImage(garb.str("image"))
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp).height(34.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Row(profile, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                    BrowseAvatarImage(item.cover, Modifier.size(if (pendant == null) 34.dp else 28.dp))
                    if (pendant != null) AsyncImage(pendant, null, Modifier.requiredSize(49.dp))
                    val badge = Modifier.align(Alignment.BottomEnd).size(14.dp).background(colors.surface, CircleShape)
                    if (official == 0L || official == 1L) {
                        Icon(Icons.Filled.OfflineBolt, if (official == 0L) "认证个人" else "认证机构", badge,
                            tint = if (official == 0L) Color(0xffffcc00) else Color(0xff40c4ff))
                    } else if (official < 0 && activeVip) {
                        Image(painterResource(DesignResources.drawable.vip_badge), "大会员", badge)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(item.title, Modifier.weight(1f, fill = false), fontSize = 13.sp, lineHeight = 16.sp,
                            color = if (activeVip && vip.number("vipType") == 2L) PiliPlusTheme.colors.vipColor else colors.outline,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val level = member.obj("level_info").number("current_level", -1)
                        if (level >= 0) UserLevelBadge(level.toInt(), member.flag("is_senior_member") == true, 11.dp)
                        val medal = member.obj("fans_detail")
                        if (member.flag("is_up") == true || item.raw.obj("reply_control").flag("is_up") == true) FeedBadge("UP")
                        else if (showMedal && medal.str("medal_name").isNotBlank()) {
                            fun tint(key: String) = Color(medal.number(key).toInt() or 0xff000000.toInt())
                            Text(medal.str("medal_name") + " " + medal.number("level"), Modifier.background(
                                tint("medal_color_start"), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.5.dp),
                                color = tint("medal_color_name"), maxLines = 1, fontSize = 10.sp, lineHeight = 12.sp)
                        }
                    }
                    val time = browsePubdate(item.raw.number("ctime").takeIf { it > 0 })
                    val location = item.raw.textAt("reply_control", "location")
                    Text(listOf(time, location).filter(String::isNotBlank).joinToString(" • "), color = colors.outline,
                        fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (showMedal && card != null) Box(contentAlignment = Alignment.CenterEnd) {
            AsyncImage(card, null, Modifier.requiredHeight(38.dp).widthIn(max = 80.dp))
            val fan = garb.obj("fan")
            if (fan.flag("is_fan") == true) Text(fan.str("name") + "\n" + fan.str("num_str"),
                fontSize = 8.sp, lineHeight = 9.sp, fontFamily = remember { FontFamily(Font(R.font.digital_id_num)) },
                color = parseFansMedalColor(fan.str("color"), medalBackground = false))
        }
    }
}

@Composable
internal fun ReplyDetailContent(
    item: BrowseItem, navigate: (String, Map<String, String>) -> Unit, preferences: AppPreferences,
    maxLines: Int = Int.MAX_VALUE, prefix: androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.AnnotatedString(""),
    includeExtras: Boolean = true, overflow: TextOverflow = TextOverflow.Clip,
) {
    val content = item.raw.obj("content")
    val control = item.raw.obj("reply_control")
    val vote = control.obj("vote_option")
    if (includeExtras && vote.isNotEmpty()) {
        val (label, tint) = when (vote.str("label_kind")) {
            "RED" -> "红方  " to PiliPlusTheme.colors.vipColor
            "BLUE" -> "蓝方  " to PiliPlusTheme.colors.blue
            else -> "投票  " to MaterialTheme.colorScheme.outline
        }
        Text(buildAnnotatedString {
            withStyle(SpanStyle(color = tint)) { append(label) }
            append(vote.str("desc"))
        }, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 21.sp)
    }
    if (content.str("message").isEmpty()) {
        Text(prefix + androidx.compose.ui.text.AnnotatedString(item.content), fontSize = 14.sp, lineHeight = 24.5.sp, maxLines = maxLines, overflow = overflow)
    } else {
        val message = remember(content) {
            buildJsonObject {
                content.forEach { (key, value) -> put(key, value) }
                if ("emote" in content) put("emotes", JsonObject(content.obj("emote").mapValues { (_, value) ->
                    val emote = value as? JsonObject ?: return@mapValues value
                    JsonObject(emote + ("size" to JsonPrimitive(emote.obj("meta").number("size", 1))))
                }))
                put("atNameToMid", buildJsonObject {
                    for (member in content.list("members")) put(member.str("uname"), member.str("mid"))
                    content.obj("at_name_to_mid").forEach { (name, mid) -> put(name, mid) }
                    content.obj("atNameToMid").forEach { (name, mid) -> put(name, mid) }
                })
                if ("topics_uri" in content) put("topics", content.obj("topics_uri"))
                if ("jump_url" in content) put("urls", JsonObject(content.obj("jump_url").mapValues { (key, value) ->
                    val link = value as? JsonObject ?: return@mapValues value
                    val extra = link.obj("extra")
                    buildJsonObject {
                        put("title", firstText(link.str("title"), link.str("text"), key))
                        put("prefixIcon", link.str("prefix_icon"))
                        put("appUrlSchema", link.str("app_url_schema"))
                        put("clickReport", link.str("click_report"))
                        put("extra", buildJsonObject { put("isWordSearch", (extra.flag("is_word_search") ?: extra.flag("isWordSearch")) == true) })
                    }
                }))
            }
        }
        val flags = remember(control) {
            buildJsonObject {
                put("isUpTop", control.flag("is_up_top") == true)
                put("isNote", control.flag("is_note") == true)
                put("isNoteV2", control.flag("is_note_v2") == true)
            }
        }
        MyReplyMessage(message, flags, preferences.bool("enableWordRe"), preferences.bool("enableEmoteTooltip"), navigate,
            maxLines = maxLines, prefix = prefix, overflow = overflow)
    }
    if (includeExtras && item.pictures.isNotEmpty()) {
        val pictures = remember(item.pictures, content) {
            val raw = content.list("pictures")
            buildJsonObject {
                put("pictures", JsonArray(item.pictures.mapIndexed { i, url ->
                    buildJsonObject {
                        put("imgSrc", url)
                        raw.getOrNull(i)?.let { pic ->
                            put("imgWidth", pic.str("img_width"))
                            put("imgHeight", pic.str("img_height"))
                        }
                    }
                }))
            }
        }
        MyReplyPictures(pictures, null)
    }
}
