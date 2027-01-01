package com.example.piliplus.feature.browse

import android.content.Intent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal class TopicScroll(val list: LazyListState, val grid: LazyStaggeredGridState?) {
    class Row(val size: Int, val offset: Int) {
        val bottom get() = size + offset
        fun opacity(toolbar: Float) = (bottom / minOf(size.toFloat(), toolbar).coerceAtLeast(1f)).coerceIn(0f, 1f)
    }

    val collapsed get() = (grid?.firstVisibleItemIndex ?: list.firstVisibleItemIndex) > 0
    val topicRow: Row?
        get() = if (grid == null) {
            list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "header" }?.let { Row(it.size, it.offset) }
        } else {
            grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "header" }?.let { Row(it.size.height, it.offset.y) }
        }
}

// Flutter's flexible space moves at a quarter of the scroll speed and fades over the last toolbar height.
@Composable
internal fun Modifier.topicBackground(list: TopicScroll, padding: PaddingValues): Modifier {
    val image = painterResource(R.drawable.topic_header_bg)
    return drawBehind {
        val row = list.topicRow ?: return@drawBehind
        val height = padding.calculateTopPadding().toPx() + row.size
        val source = image.intrinsicSize
        val scale = maxOf(size.width / source.width, height / source.height)
        val target = Size(source.width * scale, source.height * scale)
        val opacity = row.opacity(56.dp.toPx())
        clipRect(bottom = height + row.offset) {
            translate((size.width - target.width) / 2, (height - target.height) / 2 + row.offset / 4f) {
                with(image) { draw(target, alpha = opacity) }
            }
        }
    }
}

internal fun topicShareText(item: BrowseItem) =
    "${item.title} https://m.bilibili.com/topic-detail?topic_id=${item.id}"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TopicAppBar(
    item: BrowseItem?, loading: Boolean, fallback: String, list: TopicScroll, vm: BrowseViewModel,
    navigate: (String, Map<String, String>) -> Unit, onBack: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .5f
    val collapsed by remember(list) { derivedStateOf { list.collapsed } }
    val titleAlpha by animateFloatAsState(if (collapsed) 1f else 0f,
        tween(500, easing = CubicBezierEasing(.2f, 0f, 0f, 1f)), label = "topic title")
    TopAppBar(
        expandedHeight = 56.dp,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
        title = {
            when {
                item == null -> {
                    if (!loading) Text(fallback, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                collapsed -> Text(item.title, Modifier.graphicsLayer { alpha = titleAlpha },
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                else -> {
                    val creator = item.raw.obj("topic_creator")
                    val uid = creator.number("uid")
                    if (uid > 0) Row(
                        Modifier.graphicsLayer {
                            list.topicRow?.let {
                                translationY = it.offset / 4f
                                alpha = it.opacity(56.dp.toPx())
                            }
                        }.clickable { navigate("member", mapOf("mid" to uid.toString())) },
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BrowseAvatarImage(secureImage(creator.str("face")), Modifier.size(28.dp))
                        Text(creator.str("name"), Modifier.weight(1f, fill = false), fontSize = 14.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(" 发起", fontSize = 14.sp, color = colors.outline)
                    }
                }
            }
        },
        actions = {
            if (item != null) {
                IconButton(onClick = {
                    try {
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND)
                            .setType("text/plain").putExtra(Intent.EXTRA_TEXT, topicShareText(item)), null))
                    } catch (error: RuntimeException) {
                        vm.replyNotice(error.message ?: "分享失败")
                    }
                }) { Icon(Icons.Outlined.Share, "分享") }
                var menu by remember(vm, item.id) { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "更多") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(if (item.raw.flag("is_fav") == true) "取消收藏" else "收藏") },
                            enabled = !loading, onClick = { menu = false; vm.perform("favoriteTopic", item) })
                        DropdownMenuItem(text = { Text("举报") }, onClick = { menu = false; vm.reportTopic(item, dark) })
                    }
                }
            }
        },
    )
}

@Composable
internal fun TopicHeader(item: BrowseItem, list: TopicScroll, vm: BrowseViewModel, enabled: Boolean) {
    val colors = MaterialTheme.colorScheme
    val stats = item.raw
    val liked = stats.flag("is_like") == true
    val favorite = stats.flag("is_fav") == true
    Box(Modifier.clipToBounds()) {
        Column(Modifier.fillMaxWidth().graphicsLayer {
            list.topicRow?.let {
                translationY = -it.offset * .75f
                alpha = it.opacity(56.dp.toPx())
            }
        }.padding(start = 12.dp, end = 12.dp, bottom = 6.dp)) {
            Text(item.title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            SelectionContainer { Text(item.subtitle, color = colors.onSurfaceVariant, fontSize = 14.sp) }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${shortCount(stats.number("view"))}浏览 · ${shortCount(stats.number("discuss"))}讨论",
                    Modifier.weight(1f), color = colors.outline, fontSize = 13.sp)
                TopicButton("点赞", stats.number("like"), liked, enabled,
                    if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp) { vm.perform("likeTopic", item) }
                Spacer(Modifier.width(10.dp))
                TopicButton("收藏", stats.number("fav"), favorite, enabled,
                    if (favorite) Icons.Filled.Star else Icons.Outlined.StarBorder) { vm.perform("favoriteTopic", item) }
            }
        }
    }
}

@Composable
private fun TopicButton(
    label: String, count: Long, active: Boolean, enabled: Boolean, icon: ImageVector, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    OutlinedButton(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.height(28.dp).semantics {
            contentDescription = if (active) "取消$label" else label
            selected = active
        },
        colors = ButtonDefaults.outlinedButtonColors(contentColor = if (active) colors.primary else colors.onSurfaceVariant),
        border = BorderStroke(1.dp, colors.outline.copy(alpha = .2f)),
        contentPadding = PaddingValues(horizontal = 10.dp),
    ) {
        Icon(icon, null, Modifier.size(13.dp))
        Spacer(Modifier.width(8.dp))
        Text(shortCount(count), fontSize = with(LocalDensity.current) { 13.dp.toSp() })
    }
}
