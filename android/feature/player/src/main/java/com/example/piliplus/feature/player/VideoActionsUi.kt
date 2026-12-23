package com.example.piliplus.feature.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.example.piliplus.core.designsystem.AlertDialog
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun TripleLikeButton(
    liked: Boolean, enabled: Boolean, hasTriple: Boolean,
    onLike: () -> Unit, onTriple: () -> Unit, label: String = "点赞", onTripling: (Boolean) -> Unit,
) {
    var holding by remember { mutableStateOf(false) }
    val progress by animateFloatAsState(if (holding) 1f else 0f, tween(if (holding) 1200 else 400), label = "三连")
    val latestLike by rememberUpdatedState(onLike)
    val latestTriple by rememberUpdatedState(onTriple)
    val latestTripling by rememberUpdatedState(onTripling)
    Column(
        Modifier.semantics {
            role = Role.Button
            stateDescription = if (liked) "已点赞" else "未点赞"
            if (!enabled) disabled() else {
                onClick("点赞") { latestLike(); true }
                onLongClick("一键三连") { latestTriple(); true }
            }
        }.pointerInput(enabled, hasTriple) {
            if (!enabled) return@pointerInput
            detectTapGestures(onPress = {
                coroutineScope {
                    var started = false
                    val job = launch {
                        delay(200)
                        started = true
                        if (!hasTriple) {
                            holding = true; latestTripling(true)
                            delay(1200)
                        }
                        latestTriple()
                    }
                    try {
                        val released = tryAwaitRelease()
                        job.cancelAndJoin()
                        if (released && !started) latestLike()
                    } finally {
                        job.cancel()
                        holding = false; latestTripling(false)
                    }
                }
            })
        }.padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (progress > 0) CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(32.dp), strokeWidth = 2.dp)
            Icon(if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, null,
                tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun VideoActionsDialogs(model: VideoActionsViewModel, state: VideoActionsState, coinWithLike: Boolean, onCoinWithLike: (Boolean) -> Unit) {
    if (state.coinDialog) AlertDialog(
        onDismissRequest = model::dismissCoins,
        title = { Text("投币") },
        text = {
            Column {
                state.balance?.let { Text("硬币余额：" + it.coerceAtLeast(0.0)) }
                if (state.paidCoins > 0) Text("已投" + state.paidCoins + "枚硬币")
                if (state.coinCounts.isEmpty()) Text("硬币不足")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(coinWithLike, onCoinWithLike)
                    Text("同时点赞")
                }
            }
        },
        confirmButton = {
            Row { (1..(coinLimit(state.copyright) - state.paidCoins).coerceAtLeast(0)).forEach { count ->
                TextButton(onClick = { model.payCoin(count, coinWithLike) }, enabled = count in state.coinCounts && !state.busy) { Text("$count 枚") }
            } }
        },
        dismissButton = { TextButton(onClick = model::dismissCoins) { Text("取消") } },
    )
    state.folders?.let { folders ->
        AlertDialog(
            onDismissRequest = model::dismissFavorites,
            title = { Text("选择收藏夹") },
            text = {
                LazyColumn {
                    if (folders.isEmpty()) item { Text("暂无收藏夹") }
                    items(folders, key = FavoriteChoice::id) { folder ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(folder.id in state.selectedFolderIds, { model.toggleFolder(folder.id) }, enabled = !state.busy)
                            Text(folder.title)
                        }
                    }
                    item { TextButton(onClick = model::showCreateFolder, enabled = !state.busy) { Text("新建收藏夹") } }
                }
            },
            confirmButton = { TextButton(onClick = model::confirmFavorites, enabled = !state.busy) { Text("确定") } },
            dismissButton = { TextButton(onClick = model::dismissFavorites, enabled = !state.busy) { Text("取消") } },
        )
    }
    if (state.createFolder) AlertDialog(
        onDismissRequest = model::dismissCreateFolder,
        title = { Text("新建收藏夹") },
        text = {
            Column {
                OutlinedTextField(state.folderTitle, model::setFolderTitle, label = { Text("标题") }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(state.privateFolder, model::setPrivateFolder)
                    Text("私密")
                }
            }
        },
        confirmButton = { TextButton(onClick = model::createFolder, enabled = state.folderTitle.isNotBlank() && !state.busy) { Text("创建") } },
        dismissButton = { TextButton(onClick = model::dismissCreateFolder, enabled = !state.busy) { Text("取消") } },
    )
}

@Composable
internal fun DanmakuSendOptions(state: VideoActionsState, onMode: (Int) -> Unit, onSize: (Int) -> Unit, onColor: (Int) -> Unit) {
    var customColor by remember { mutableStateOf(false) }
    var colorText by remember { mutableStateOf("") }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("弹幕字号")
            listOf(18 to "小", 25 to "标准").forEach { (size, label) ->
                FilterChip(state.danmakuFontSize == size, { onSize(size) }, label = { Text(label) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("弹幕样式")
            listOf(1 to "滚动", 5 to "顶部", 4 to "底部").forEach { (mode, label) ->
                FilterChip(state.danmakuMode == mode, { onMode(mode) }, label = { Text(label) })
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            Text("弹幕颜色")
            listOf(0xffffff, 0xfe0302, 0xff7204, 0xffaa02, 0xffd302, 0xffff00, 0xa0ee00, 0x00cd00, 0x019899, 0x4266be, 0x89d5ff, 0xcc0273, 0x222222, 0x9b9b9b).forEach { color ->
                Box(Modifier.padding(4.dp).size(24.dp).border(if (state.danmakuColor == color) 2.dp else 0.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    .background(Color(color or (0xff shl 24)), CircleShape).semantics {
                        stateDescription = if (state.danmakuColor == color) "已选择" else "未选择"
                    }.clickable(onClickLabel = "弹幕颜色 #" + color.toString(16).padStart(6, '0'), role = Role.Button) { onColor(color) })
            }
            TextButton(onClick = { colorText = state.danmakuColor.toString(16).padStart(6, '0'); customColor = true }) { Text("自定义") }
        }
    }
    if (customColor) AlertDialog(
        onDismissRequest = { customColor = false }, title = { Text("Color Picker") },
        text = { OutlinedTextField(colorText, { colorText = it }, label = { Text("#RRGGBB") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { parseDanmakuColor(colorText)?.let(onColor); customColor = false }, enabled = parseDanmakuColor(colorText) != null) { Text("确定") } },
        dismissButton = { TextButton(onClick = { customColor = false }) { Text("取消") } },
    )
}
