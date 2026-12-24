package com.example.piliplus

import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
                    painterResource(R.drawable.mine_vip), "大会员",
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
                MineLevel(profile?.level ?: 0, profile?.senior == true)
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

// Coordinates and LED segments from common/widgets/svg/level_icon.dart.
@Composable
private fun MineLevel(level: Int, senior: Boolean) {
    val right = if (senior) 1250f else 930f
    val color = when (level) {
        0, 1 -> Color(0xffc0c0c0)
        2 -> Color(0xff8bd29b)
        3 -> Color(0xff7bcdef)
        4 -> Color(0xfffebb8b)
        5 -> Color(0xffee672a)
        else -> Color(0xfff04c49)
    }
    Box(Modifier.size((right * 10 / 466).dp, 10.dp).semantics {
        contentDescription = (if (senior) "硬核" else "") + "${level}级"
    }) {
        Canvas(Modifier.matchParentSize()) {
            scale(size.height / 466f, pivot = Offset.Zero) {
                fun block(l: Int, t: Int, r: Int, b: Int, corners: Int = 15, background: Boolean = false) {
                    val radius = if (background) 27f else 20f
                    fun corner(bit: Int) = androidx.compose.ui.geometry.CornerRadius(if ((corners and bit) != 0) radius else 0f)
                    drawPath(Path().apply {
                        addRoundRect(androidx.compose.ui.geometry.RoundRect(
                            l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat(), corner(1), corner(2), corner(4), corner(8),
                        ))
                    }, if (background) color else Color.White)
                }
                block(0, 48, right.toInt(), 466, 13, true)
                block(576, 0, right.toInt(), 49, 3, true)
                block(56, 106, 123, 415, 11)
                block(122, 347, 256, 415, 6)
                block(296, 106, 363, 283, 3)
                block(476, 106, 543, 283, 3)
                drawPath(Path().apply {
                    moveTo(296f, 282f)
                    lineTo(296f, 292f)
                    quadraticTo(296f, 303f, 300f, 313f)
                    lineTo(395f, 408f)
                    quadraticTo(419.5f, 421f, 444f, 408f)
                    lineTo(539f, 313f)
                    quadraticTo(543f, 303f, 543f, 292f)
                    lineTo(543f, 282f)
                    lineTo(476f, 282f)
                    lineTo(419.5f, 340f)
                    lineTo(363f, 282f)
                    close()
                }, Color.White)
                if (level == 1) {
                    block(673, 347, 833, 415)
                    block(673, 55, 787, 123, 11)
                    block(719, 123, 787, 347, 0)
                } else {
                    val bits = listOf(0x7e, 0, 0x6d, 0x79, 0x33, 0x5b, 0x5f, 0x70, 0x7f, 0x7b).getOrElse(level) { 0x4f }
                    fun lit(bit: Int) = (bits and bit) != 0
                    fun horizontal(bit: Int, top: Int, above: Int, below: Int) {
                        if (!lit(bit)) return
                        var corners = 15
                        if (lit(above)) corners = corners and 14
                        if (lit(when (above) { 2 -> 32; 4 -> 16; else -> 0 })) corners = corners and 13
                        if (lit(below)) corners = corners and 7
                        if (lit(when (below) { 2 -> 32; 4 -> 16; else -> 0 })) corners = corners and 11
                        block(629, top, 877, top + 68, corners)
                    }
                    horizontal(64, 55, 0, 2)
                    horizontal(1, 201, 2, 4)
                    horizontal(8, 347, 4, 0)
                    fun vertical(left: Int, upper: Int, lower: Int) {
                        if (lit(upper)) block(left, if (lit(64)) 122 else 54, left + 68,
                            if (lit(1)) 202 else if (lit(lower)) 236 else 270,
                            (if (lit(64)) 0 else 3) + (if (lit(1) || lit(lower)) 0 else 12))
                        if (lit(lower)) block(left, if (lit(1)) 268 else if (lit(upper)) 234 else 200, left + 68,
                            if (lit(8)) 348 else 416,
                            (if (lit(1) || lit(upper)) 0 else 3) + (if (lit(8)) 0 else 12))
                    }
                    vertical(629, 2, 4)
                    vertical(809, 32, 16)
                }
            }
        }
        if (senior) Icon(Icons.Rounded.Bolt, null, Modifier.offset(18.03.dp, .11.dp).size(9.87.dp), tint = Color.White)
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