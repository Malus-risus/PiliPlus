package com.example.piliplus.feature.browse

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OfflineBolt
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.piliplus.core.data.DynamicListNode
import com.example.piliplus.core.data.DynamicListPicture
import com.example.piliplus.core.data.DynamicListRow
import com.example.piliplus.core.designsystem.BiliColors
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.R as DesignResources

private const val LINK_OGV_SS = 8
private const val LINK_OGV_EP = 9
private const val LINK_URL = 16

@Composable
internal fun DynamicListItem(
    row: DynamicListRow,
    navigate: (String, Map<String, String>) -> Unit,
    onVote: (Long) -> Unit,
) {
    val detailId = row.repostId
    val repost = detailId != null
    val memberClick = Modifier.clickable(enabled = row.mid > 0, onClickLabel = "查看${row.name}的个人主页") {
        navigate("member", mapOf("mid" to row.mid.toString()))
    }
    val rowClick = if (detailId == null) memberClick else Modifier.clickable(enabled = detailId.isNotBlank()) {
        navigate("dynamicDetail", mapOf("id" to detailId))
    }
    val authorClick = if (repost) memberClick else Modifier
    val colors = MaterialTheme.colorScheme

    Column(Modifier.fillMaxWidth().then(rowClick)) {
        // Keep the author and inline touch targets from extending into the timestamp or plain text.
        val device = LocalViewConfiguration.current
        val compact = remember(device) {
            object : ViewConfiguration by device {
                override val minimumTouchTargetSize = DpSize.Zero
            }
        }
        CompositionLocalProvider(LocalViewConfiguration provides compact) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                DynamicListAvatar(row, authorClick)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(authorClick, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            row.name,
                            Modifier.weight(1f, fill = false),
                            fontSize = if (repost) 13.sp else 14.sp,
                            lineHeight = if (repost) 16.sp else 18.sp,
                            color = if ((row.vipStatus ?: 0) > 0 && row.vipType == 2) {
                                PiliPlusTheme.colors.vipColor
                            } else if (repost) {
                                colors.outline
                            } else {
                                LocalContentColor.current
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        UserLevelBadge(row.level, row.senior, 11.dp)
                    }
                    if (repost) {
                        Text(row.time, fontSize = 11.sp, lineHeight = 14.sp, color = colors.outline)
                        if (row.content.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            DynamicListRichContent(row.content, navigate, onVote)
                        }
                    } else {
                        row.sign?.let {
                            Spacer(Modifier.height(2.dp))
                            Text(it, fontSize = 11.sp, lineHeight = 14.sp, color = colors.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        androidx.compose.material3.HorizontalDivider(
            Modifier.padding(start = 60.dp, end = 15.dp),
            thickness = .3.dp,
            color = colors.outline.copy(alpha = .08f),
        )
    }
}

@Composable
private fun DynamicListAvatar(row: DynamicListRow, modifier: Modifier) {
    val pendant = row.pendant?.takeIf(String::isNotBlank)?.let(::replyImage)
    Box(modifier.size(34.dp), contentAlignment = Alignment.Center) {
        BrowseAvatarImage(
            replyImage(row.face).orEmpty(),
            Modifier.size(if (pendant == null) 34.dp else 28.dp),
        )
        if (pendant != null) AsyncImage(pendant, null, Modifier.requiredSize(49.dp))
        val badge = Modifier.align(Alignment.BottomEnd).size(14.dp).background(MaterialTheme.colorScheme.surface, CircleShape)
        when (val official = row.official ?: -1) {
            0, 1 -> Icon(
                Icons.Filled.OfflineBolt,
                if (row.official == 0) "认证个人" else "认证机构",
                badge,
                tint = if (row.official == 0) BiliColors.yellow else Color(0xff40c4ff),
            )
            else -> if (official < 0 && (row.vipStatus ?: 0) > 0) {
                Image(painterResource(DesignResources.drawable.vip_badge), "大会员", badge)
            }
        }
    }
}

@Composable
private fun DynamicListRichContent(
    nodes: List<DynamicListNode>,
    navigate: (String, Map<String, String>) -> Unit,
    onVote: (Long) -> Unit,
) {
    Column {
        var start = 0
        nodes.forEachIndexed { index, node ->
            if (node.pictures.isNotEmpty()) {
                if (start < index) DynamicListText(nodes.subList(start, index), navigate, onVote)
                DynamicListPictures(node.pictures)
                start = index + 1
            }
        }
        if (start < nodes.size) DynamicListText(nodes.subList(start, nodes.size), navigate, onVote)
    }
}

@Composable
private fun DynamicListText(
    nodes: List<DynamicListNode>,
    navigate: (String, Map<String, String>) -> Unit,
    onVote: (Long) -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val inline = mutableMapOf<String, InlineTextContent>()
    val linkStyles = TextLinkStyles(style = SpanStyle(color = primary))
    val message = buildAnnotatedString {
        nodes.forEachIndexed { index, node ->
            val emote = node.emote?.let(::replyImage)
            val vote = node.voteId
            val url = node.url
            when {
                emote != null -> {
                    val id = "emote-$index"
                    val size = (node.emojiSize.coerceIn(1, 4) * 20).sp
                    appendInlineContent(id, node.text.ifEmpty { "\uFFFC" })
                    inline[id] = InlineTextContent(Placeholder(size, size, PlaceholderVerticalAlign.Bottom)) {
                        var expanded by remember(emote, node.text) { mutableStateOf(false) }
                        Box {
                            AsyncImage(emote, node.text.ifEmpty { "表情" }, Modifier.fillMaxSize().clickable { expanded = true }, contentScale = ContentScale.Fit)
                            DropdownMenu(expanded, { expanded = false }) {
                                Column(Modifier.padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    AsyncImage(emote, null, Modifier.size(80.dp), contentScale = ContentScale.Fit)
                                    val label = node.text.removeSurrounding("[", "]").substringAfterLast('_').substringAfterLast('|')
                                    if (label.isNotEmpty()) {
                                        Spacer(Modifier.height(8.dp))
                                        Text(label, fontSize = 12.sp, lineHeight = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                vote != null || url != null -> {
                    val id = "link-$index"
                    val ogv = node.linkType == LINK_OGV_SS || node.linkType == LINK_OGV_EP
                    val icon = when {
                        vote != null -> Icons.Rounded.BarChart
                        ogv -> Icons.Outlined.PlayCircleOutline
                        node.linkType == LINK_URL -> Icons.Outlined.Link
                        else -> null
                    }
                    val target = if (vote == null && url != null) browseUrlDestination(url) else null
                    val label = if (vote != null) "投票：${node.text}" else node.text
                    if (icon == null && label.isEmpty()) return@forEachIndexed
                    withLink(LinkAnnotation.Clickable(id, linkStyles) {
                        if (vote != null) {
                            onVote(vote)
                        } else if (target != null) {
                            val (route, args) = target
                            navigate(route, if (route == "webview") args + ("inApp" to "true") else args)
                        }
                    }) {
                        if (icon != null) {
                            val size = if (ogv) 16.sp else 20.sp
                            appendInlineContent(id, "\uFFFC")
                            inline[id] = InlineTextContent(Placeholder(size, size, PlaceholderVerticalAlign.Center)) {
                                Icon(icon, null, Modifier.fillMaxSize(), tint = primary)
                            }
                        }
                        append(label)
                    }
                }
                else -> append(node.text)
            }
        }
    }
    Text(message, inlineContent = inline, fontSize = 14.sp, lineHeight = 24.5.sp)
}

@Composable
private fun DynamicListPictures(pictures: List<DynamicListPicture>) {
    val valid = remember(pictures) { pictures.mapNotNull { picture -> replyImage(picture.src)?.let { it to picture } } }
    if (valid.isEmpty()) return
    var preview by remember(valid) { mutableIntStateOf(-1) }
    val context = LocalContext.current
    val loadingId = remember(context) { context.resources.getIdentifier("mine_loading", "drawable", context.packageName) }
    val loading = if (loadingId == 0) null else painterResource(loadingId)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        val first = valid.first().second
        val grid = replyGrid(maxWidth.value, valid.size, first.width, first.height)
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (start in valid.indices step grid.columns) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (index in start until minOf(start + grid.columns, valid.size)) {
                        val (url, picture) = valid[index]
                        val long = picture.width > 100 && picture.height > picture.width * 2.6
                        val left = index == start
                        val right = index == start + grid.columns - 1 || index == valid.lastIndex
                        val bottom = index + grid.columns >= valid.size
                        val shape = RoundedCornerShape(
                            topStart = if (start == 0 && left) 10.dp else 0.dp,
                            topEnd = if (start == 0 && right) 10.dp else 0.dp,
                            bottomStart = if (bottom && left) 10.dp else 0.dp,
                            bottomEnd = if (bottom && right) 10.dp else 0.dp,
                        )
                        Box(Modifier.size(grid.width.dp, grid.height.dp).clip(shape)
                            .background(MaterialTheme.colorScheme.inverseOnSurface.copy(alpha = .4f))
                            .clickable(role = Role.Button) { preview = index }) {
                            AsyncImage(
                                url,
                                "图片，第 ${index + 1} 张，共 ${valid.size} 张",
                                Modifier.fillMaxSize(),
                                placeholder = loading,
                                contentScale = ContentScale.Crop,
                                alignment = if (long) Alignment.TopCenter else Alignment.Center,
                            )
                            if (long) FeedBadge("长图", Modifier.align(Alignment.BottomEnd).padding(8.dp))
                        }
                    }
                }
            }
        }
    }
    if (preview >= 0) BrowseImagePreview(valid.map { it.first }, preview) { preview = -1 }
}
