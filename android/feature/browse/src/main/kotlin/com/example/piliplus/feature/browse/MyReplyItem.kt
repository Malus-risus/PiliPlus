package com.example.piliplus.feature.browse

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OfflineBolt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonObject

private val replyDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
private val fanNumberFont = FontFamily(Font(R.font.digital_id_num))

@Composable
internal fun MyReplyItem(
    row: JsonObject, preferences: AppPreferences, navigate: (String, Map<String, String>) -> Unit,
    modifier: Modifier = Modifier,
    onPictureAction: ((List<String>, Boolean) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val control = row.obj("replyControl")
    val content = row.obj("content")
    val member = row.obj("memberV2")
    val old = row.obj("member")
    val basic = member["basic"] as? JsonObject ?: old
    val vip = member.obj("vip")
    val activeVip = vip.number("status", old.number("vipStatus")) > 0
    val annual = activeVip && vip.number("type", old.number("vipType")) == 2L
    val official = member.obj("official").number("verifyType", old.number("officialVerifyType", -1))
    val mid = row.number("mid", old.number("mid"))
    val garb = member.obj("garb")
    val showMedal = preferences.bool("showMedal", true)
    val pendant = if (preferences.bool("showDynDecorate", true)) replyImage(garb.str("pendantImage")) else null
    Column(modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 14.dp, bottom = 5.dp)) {
        Row(Modifier.height(34.dp).clickable(enabled = mid > 0) { navigate("member", mapOf("mid" to mid.toString())) },
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                BrowseAvatarImage(replyImage(basic.str("face")).orEmpty(), Modifier.size(if (pendant == null) 34.dp else 28.dp))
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
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(basic.str("name"), Modifier.weight(1f, fill = false), fontSize = 13.sp, lineHeight = 16.sp,
                        color = if (annual) PiliPlusTheme.colors.vipColor else colors.outline,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    UserLevelBadge(basic.number("level").toInt(), member.obj("senior").flag("isSeniorMember") == true, 11.dp)
                    val medal = member.obj("medal")
                    if (showMedal && medal.isNotEmpty()) {
                        fun tint(key: String) = Color(medal.number(key).toInt() or 0xff000000.toInt())
                        Text(medal.str("name") + " " + medal.number("level"), Modifier.background(tint("colorStart"),
                            RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.5.dp),
                            color = tint("colorName"), maxLines = 1, fontSize = 10.sp, lineHeight = 12.sp)
                    }
                }
                val time = remember(row) {
                    try { replyDate.format(Instant.ofEpochSecond(row.number("ctime")).atZone(ZoneId.systemDefault())) }
                    catch (_: DateTimeException) { "" }
                }
                val location = control.str("location")
                Text(if (location.isEmpty()) time else "$time • $location", color = colors.outline,
                    fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (showMedal) replyImage(garb.str("cardImage"))?.let {
                Box(contentAlignment = Alignment.CenterEnd) {
                    AsyncImage(it, null, Modifier.requiredHeight(38.dp).widthIn(max = 80.dp))
                    if ("cardNumber" in garb) Text(garb.str("fanNumPrefix") + "\n" + garb.str("cardNumber"),
                        fontSize = 8.sp, lineHeight = 9.sp, fontFamily = fanNumberFont,
                        color = parseFansMedalColor(garb.str("cardFanColor"), medalBackground = false))
                }
            }
        }
        Column(Modifier.padding(top = 10.dp, end = 6.dp)) {
            val vote = control.obj("voteOption")
            if (vote.isNotEmpty()) {
                val (label, color) = when (vote.str("labelKind")) {
                    "RED" -> "红方  " to PiliPlusTheme.colors.vipColor
                    "BLUE" -> "蓝方  " to PiliPlusTheme.colors.blue
                    else -> "投票  " to colors.outline
                }
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(color = color)) { append(label) }
                    append(vote.str("desc"))
                }, color = colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 21.sp)
            }
            MyReplyMessage(content, control, preferences.bool("enableWordRe"), preferences.bool("enableEmoteTooltip"), navigate)
            MyReplyPictures(content, if (preferences.bool("enableImgMenu")) onPictureAction else null)
        }
    }
}
