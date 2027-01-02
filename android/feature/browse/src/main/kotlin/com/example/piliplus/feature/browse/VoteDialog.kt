package com.example.piliplus.feature.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.RootFeedbackState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

internal fun toggleVoteOption(votes: List<String>, id: String, limit: Int?): List<String> = when {
    id in votes -> votes - id
    limit != null && votes.size >= limit -> votes.drop(1) + id
    else -> votes + id
}

@Composable
internal fun VoteDialog(
    state: BrowseState, vm: BrowseViewModel, navigate: (String, Map<String, String>) -> Unit,
    feedback: RootFeedbackState?, dismiss: () -> Unit,
) {
    val header = state.header
    if (header == null) {
        BackHandler(onBack = dismiss)
        state.error?.let { error ->
            LaunchedEffect(vm, error) {
                feedback?.showNotice(error)
                dismiss()
            }
        }
        return
    }
    LaunchedEffect(vm, state.notice) {
        state.notice?.let {
            feedback?.showNotice(it)
            vm.clearNotice()
        }
    }
    // The vote entry survives a member visit, but the dialog window and its saveable registry do not.
    val ballot = rememberSaveableStateHolder()
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(horizontal = 40.dp, vertical = 24.dp).widthIn(max = 648.dp),
            shape = MaterialTheme.shapes.extraLarge, color = PiliPlusTheme.surfaces.dialogBackgroundColor) {
            // Only change placement on rotation. Recreating the ballot resets the anonymous choice.
            Layout(modifier = Modifier.padding(24.dp), content = {
                ballot.SaveableStateProvider(header.id) {
                    Column {
                        VoteHeader(header, state) { navigate("member", mapOf("mid" to it)) }
                    }
                    VoteOptions(header, state, vm)
                }
            }) { children, bounds ->
                val width = bounds.maxWidth
                val wide = width >= 600.dp.roundToPx() && bounds.maxHeight < 600.dp.roundToPx()
                val column = if (wide) (width - 12.dp.roundToPx()) / 2 else width
                val child = bounds.copy(minWidth = column, maxWidth = column, minHeight = 0)
                val title = children[0].measure(child)
                val top = if (wide) 0 else title.height
                val options = children[1].measure(child.copy(maxHeight = child.maxHeight - top))
                layout(width, maxOf(title.height, top + options.height)) {
                    title.placeRelative(0, 0)
                    options.placeRelative(width - column, top)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoteHeader(header: BrowseItem, state: BrowseState, member: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val publisher = header.raw.number("vote_publisher")
    val friends = state.sections.firstOrNull { it.id == "followeeVotes" }?.items.orEmpty()
    var showFriends by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (publisher > 0 && header.cover.isNotEmpty()) {
            AsyncImage(header.cover, header.raw.str("name"), Modifier.size(26.dp).clip(CircleShape)
                .clickable { member(publisher.toString()) }, contentScale = ContentScale.Crop)
            Spacer(Modifier.width(6.dp))
        }
        Text(header.title, Modifier.weight(1f), fontSize = 16.sp)
        if (friends.isNotEmpty()) Row(Modifier.padding(start = 4.dp).clickable(
            onClickLabel = "关注的人的投票", onClick = { showFriends = true },
        ), verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                friends.take(3).forEach { BrowseAvatarImage(it.cover, Modifier.size(20.dp)) }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "关注的人的投票", Modifier.size(18.dp),
                tint = colors.outline.copy(alpha = .7f))
        }
    }
    if (header.subtitle.isNotEmpty()) Text(header.subtitle, color = colors.onSurfaceVariant.copy(alpha = .8f))
    FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        val end = header.raw.number("end_time")
        if (end in 1L..8_640_000_000_000L) {
            val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .format(Instant.ofEpochSecond(end).atZone(ZoneId.systemDefault()))
            Text("至 $time")
        }
        Row {
            Text(shortCount(header.raw.number("join_num")), color = colors.primary)
            Text("人参与")
        }
    }
    if (!showFriends || friends.isEmpty()) return
    val friendsList = rememberLazyListState()
    Dialog(onDismissRequest = { showFriends = false }) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = PiliPlusTheme.surfaces.dialogBackgroundColor) {
            Column(Modifier.padding(bottom = 12.dp)) {
                Text("关注的人的投票", Modifier.padding(20.dp, 20.dp, 20.dp, 10.dp), style = MaterialTheme.typography.titleLarge)
                LazyColumn(state = friendsList) {
                    items(friends) { friend ->
                        Row(Modifier.fillMaxWidth().clickable { member(friend.id) }.padding(16.dp, 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            BrowseAvatarImage(friend.cover, Modifier.size(40.dp))
                            Column {
                                Row {
                                    Text(friend.title, fontSize = 13.sp)
                                    Text(" 投给了", color = colors.outline, fontSize = 12.sp)
                                }
                                val votes = friend.raw["votes"] as? JsonArray
                                Text(votes.orEmpty().mapNotNull { id ->
                                    state.items.firstOrNull { it.id == (id as? JsonPrimitive)?.content }?.title
                                }.joinToString("、"), fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoteOptions(header: BrowseItem, state: BrowseState, vm: BrowseViewModel) {
    var choices by rememberSaveable(vm) { mutableStateOf(emptyList<String>()) }
    var anonymous by rememberSaveable(vm) { mutableStateOf(false) }
    var showPercentage by rememberSaveable(vm) { mutableStateOf(false) }
    val options = state.items
    var voting by remember(header) { mutableStateOf(options.isNotEmpty() && header.canVote(System.currentTimeMillis() / 1000)) }
    if (voting) LaunchedEffect(header) {
        delay(header.raw.number("end_time") * 1000 - System.currentTimeMillis())
        voting = false
    }
    val votes = if (voting) choices else header.myVotes
    val limit = header.raw.str("choice_cnt").toIntOrNull() ?: options.size
    val total = if (!voting || showPercentage) options.sumOf { it.raw.number("cnt") } else null
    val pictures = header.raw.number("type") == 1L
    var preview by remember { mutableStateOf<Pair<List<String>, Int>?>(null) }
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (voting) "投票选项" else if (votes.isEmpty()) "已结束" else "已完成")
            if (voting) Text("${votes.size} / $limit")
        }
        BoxWithConstraints(Modifier.weight(1f, fill = false).padding(vertical = 8.dp)) {
            val columns = if (pictures) ceil(maxWidth / 110.dp).toInt().coerceAtLeast(1) else 1
            LazyVerticalGrid(GridCells.Fixed(columns), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(if (pictures) 10.dp else 8.dp)) {
                itemsIndexed(options, key = { _, item -> item.id }) { index, item ->
                    val share = total?.let { if (it == 0L) 0.0 else item.raw.number("cnt").toDouble() / it }
                    val selected = item.id in votes
                    val enabled = voting && !state.busy
                    fun select() { if (enabled) choices = toggleVoteOption(choices, item.id, limit) }
                    if (pictures) {
                        PictureOption(item, selected, voting, enabled, share, ::select) {
                            preview = options.map { it.cover }.filter(String::isNotEmpty) to
                                options.take(index).count { it.cover.isNotEmpty() }
                        }
                    } else {
                        val colors = MaterialTheme.colorScheme
                        val shape = RoundedCornerShape(8.dp)
                        Box(Modifier.clip(shape).border(1.dp, colors.outlineVariant, shape)
                            .background(if (selected) colors.secondaryContainer else Color.Transparent)
                            .toggleable(selected, enabled, Role.Checkbox) { select() }) {
                            if (share != null) Box(Modifier.matchParentSize()) {
                                Box(Modifier.fillMaxHeight().fillMaxWidth(share.toFloat())
                                    .background(if (selected) colors.inversePrimary else colors.outlineVariant))
                            }
                            Row(Modifier.padding(12.dp, 10.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                    Text(item.title, Modifier.weight(1f, false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (selected) Icon(Icons.Filled.CheckCircle, null, Modifier.padding(start = 4.dp).size(12.dp),
                                        tint = colors.onPrimaryContainer)
                                }
                                if (share != null) Text("${(share * 100).roundToInt()}%")
                            }
                        }
                    }
                }
            }
        }
        if (voting) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                VoteCheck("显示比例", showPercentage, true) { showPercentage = it }
                VoteCheck("匿名", anonymous, !state.busy) { anonymous = it }
            }
            OutlinedButton(
                onClick = { vm.perform("vote", values = mapOf(
                    "votes" to votes.joinToString(","), "anonymous" to anonymous.toString(),
                )) },
                enabled = votes.isNotEmpty() && "vote" in vm.capabilities && !state.busy,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            ) { Text("投票") }
        }
    }
    preview?.let { (images, index) -> BrowseImagePreview(images, index) { preview = null } }
}

@Composable
private fun VoteCheck(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.toggleable(checked, enabled, Role.Checkbox, onValueChange = onChange).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null, enabled = enabled)
        Text(label)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PictureOption(
    item: BrowseItem, selected: Boolean, voting: Boolean, enabled: Boolean, share: Double?,
    select: () -> Unit, preview: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Card(shape = RoundedCornerShape(6.dp)) {
        Column(Modifier.combinedClickable(role = Role.Checkbox, onClick = select,
            onLongClick = preview.takeIf { item.cover.isNotEmpty() }, onLongClickLabel = "预览图片")
            .semantics { toggleableState = ToggleableState(selected); if (!enabled) disabled() }) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                AsyncImage(item.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                if (voting || selected) {
                    val badge = Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp)
                    if (selected) Icon(Icons.Filled.Check, null, badge.background(colors.primaryContainer, CircleShape)
                        .padding(2.5.dp), tint = colors.onPrimaryContainer)
                    else Box(badge.border(1.dp, colors.primaryContainer, CircleShape))
                }
                if (share != null) {
                    LinearProgressIndicator(progress = { share.toFloat() }, modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                    Text("${(share * 100).roundToInt()}%", Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 8.dp)
                        .background(colors.primary, RoundedCornerShape(4.dp)).padding(3.dp, 1.dp), color = colors.onPrimary)
                }
            }
            Text(item.title, Modifier.padding(5.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
        }
    }
}
