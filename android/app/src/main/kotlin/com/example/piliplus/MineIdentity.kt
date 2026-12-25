package com.example.piliplus

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.R as DesignResources
import com.example.piliplus.feature.browse.UserLevelBadge
import com.example.piliplus.feature.settings.R as SettingsResources

@Composable
internal fun MineIdentity(
    profile: MineProfile?,
    stats: MineStats?,
    images: MineImages,
    navigate: (String, Map<String, String>) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    fun member(route: String) {
        if (profile != null) navigate(route, mapOf("mid" to profile.mid.toString()))
    }
    fun login() = navigate("loginPage", emptyMap())
    Row(
        Modifier.fillMaxWidth().testTag("mine-identity").combinedClickable(
            role = Role.Button, onLongClickLabel = "登录", onLongClick = ::login,
            onClick = { if (profile == null) login() else member("member") },
        ).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(55.dp)) {
            if (profile == null || profile.face.isEmpty()) {
                Image(painterResource(R.drawable.mine_noface), "默认头像", Modifier.size(55.dp).clip(CircleShape))
            } else {
                MineImage(profile.face, images, Modifier.size(55.dp), avatar = true)
                if (profile.vip) Image(
                    painterResource(DesignResources.drawable.vip_badge), "大会员",
                    Modifier.align(Alignment.BottomEnd).offset(1.dp, 2.dp).size(19.dp),
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    profile?.name ?: "点击登录", Modifier.weight(1f, fill = false),
                    style = typography.titleMedium, lineHeight = typography.titleMedium.fontSize,
                    color = if (profile?.annualVip == true) PiliPlusTheme.colors.vipColor else colors.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                UserLevelBadge(profile?.level ?: 0, profile?.senior == true, 10.dp)
            }
            Spacer(Modifier.height(8.dp))
            val valueStyle = SpanStyle(color = colors.secondary, fontWeight = FontWeight.Bold)
            Text(
                buildAnnotatedString {
                    append("硬币 ")
                    withStyle(valueStyle) { append(profile?.coins ?: "-") }
                    append("      经验 ")
                    withStyle(valueStyle) { append(profile?.experience?.toString() ?: "-") }
                    append("/${profile?.next ?: "-"}")
                },
                color = colors.outline, fontSize = typography.labelMedium.fontSize, lineHeight = 16.sp,
            )
            Spacer(Modifier.height(4.dp))
            MineProgress(
                profile?.progress ?: 0f, colors.secondary, colors.outline.copy(alpha = .4f),
                Modifier.widthIn(max = 225.dp).fillMaxWidth().height(2.25.dp),
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        @Composable
        fun Stat(count: Long?, label: String, route: String) {
            Column(
                Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { member(route) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(count?.toString() ?: "-", fontWeight = FontWeight.Bold, fontSize = typography.titleMedium.fontSize)
                Text(label, style = typography.labelMedium, color = colors.outline)
            }
        }
        Stat(stats?.dynamics, "动态", "memberDynamics")
        Stat(stats?.following, "关注", "following")
        Stat(stats?.followers, "粉丝", "fans")
    }
}

@Composable
internal fun MineActions(loggedIn: Boolean, navigate: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = minOf(80.dp, maxWidth / 4)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            @Composable
            fun Action(code: Int, title: String, route: String) {
                Column(
                    Modifier.size(width).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) {
                        if (loggedIn || route == "download") navigate(route)
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                ) {
                    MineGlyph(code, 24, MaterialTheme.colorScheme.secondary)
                    Text(title, fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
            Action(0xe806, "离线缓存", "download")
            Action(0xe807, "观看记录", "history")
            Action(0xe81c, "我的订阅", "subscription")
            Action(0xe820, "稍后再看", "later")
        }
    }
}

@Composable
internal fun MineGlyph(code: Int, size: Int, color: Color) {
    val resource = if (code > 0xffff) R.font.mine_mdi else SettingsResources.font.custom_icon
    val family = remember(resource) { FontFamily(Font(resource)) }
    val textSize = with(LocalDensity.current) { size.dp.toSp() }
    Box(Modifier.size(size.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text(String(Character.toChars(code)), fontFamily = family, fontSize = textSize, lineHeight = textSize,
            color = color, maxLines = 1, softWrap = false, letterSpacing = 0.sp)
    }
}

@Composable
internal fun MineProgress(
    progress: Float,
    active: Color,
    track: Color,
    modifier: Modifier = Modifier,
) {
    val fraction = progress.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
    Box(modifier.background(track)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(active))
    }
}
