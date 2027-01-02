package com.example.piliplus.feature.player

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.IndeterminateCheckBox
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.example.piliplus.core.designsystem.AlertDialog
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun TripleLikeButton(
    model: VideoActionsViewModel, state: VideoActionsState, enabled: Boolean,
    label: String = "点赞", onTripling: (Boolean) -> Unit,
) {
    val liked = state.liked
    val hasTriple = state.hasTriple
    var holding by remember { mutableStateOf(false) }
    val progress by animateFloatAsState(if (holding) 1f else 0f, tween(if (holding) 1200 else 400), label = "三连")
    val latestTripling by rememberUpdatedState(onTripling)
    Column(
        Modifier.semantics {
            role = Role.Button
            stateDescription = if (liked) "已点赞" else "未点赞"
            if (!enabled) disabled() else {
                onClick("点赞") { model.forMedia(state)?.like(); true }
                onLongClick("一键三连") { model.forMedia(state)?.triple(); true }
            }
        }.pointerInput(state.binding, enabled, hasTriple) {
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
                        model.forMedia(state)?.triple()
                    }
                    try {
                        val released = tryAwaitRelease()
                        job.cancelAndJoin()
                        if (released && !started) model.forMedia(state)?.like()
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
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
internal fun VideoActionsDialogs(
    model: VideoActionsViewModel,
    state: VideoActionsState,
    coinWithLike: Boolean,
    feedbackEnabled: Boolean,
    onCreateFavoriteFolder: (() -> Unit)?,
    folderResult: Map<String, String>?,
    onFolderResultConsumed: () -> Unit,
    onCoinWithLike: (Boolean) -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf<FavoriteDraft?>(null) }
    LaunchedEffect(model, folderResult, state.loading, state.busy, state.accountMid, state.binding,
        state.folders != null, state.folderError, state.navError) {
        if (folderResult == null || model.forMedia(state) == null) return@LaunchedEffect
        val pending = draft
        if (pending != null && !model.applyCreatedFolder(folderResult["folder"], pending)) return@LaunchedEffect
        draft = null
        onFolderResultConsumed()
    }
    fun dismissFavorites() {
        val current = model.forMedia(state) ?: return
        draft = null
        current.dismissFavorites()
        if (folderResult != null) onFolderResultConsumed()
    }
    fun dismissCoins() { model.forMedia(state)?.dismissCoins() }
    if (state.coinDialog != null) AlertDialog(
        onDismissRequest = ::dismissCoins,
        title = { Text("投币") },
        text = {
            Column {
                state.balance?.let { Text("硬币余额：" + it.coerceAtLeast(0.0)) }
                if (state.paidCoins > 0) Text("已投" + state.paidCoins + "枚硬币")
                if (state.coinCounts.isEmpty()) Text("硬币不足")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(coinWithLike, { if (model.forMedia(state) != null) onCoinWithLike(it) })
                    Text("同时点赞")
                }
            }
        },
        confirmButton = {
            Row { (1..(coinLimit(state.copyright) - state.paidCoins).coerceAtLeast(0)).forEach { count ->
                TextButton(onClick = { model.forMedia(state)?.payCoin(count, coinWithLike) }, enabled = count in state.coinCounts && !state.busy) { Text("$count 枚") }
            } }
        },
        dismissButton = { TextButton(onClick = ::dismissCoins) { Text("取消") } },
    )
    val pending = draft
    val reopening = folderResult != null && pending != null && state.folders == null &&
        pending.targets(state) && (state.loading || state.navError != null || pending.matches(state))
    val folderError = state.folderError ?: state.navError
    if (state.folders != null || reopening) {
        val folders = state.folders.orEmpty()
        val view = LocalView.current
        ModalBottomSheet(
            onDismissRequest = ::dismissFavorites, dragHandle = null, sheetGesturesEnabled = false,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        ) {
            FavoriteSheetLayout(onDismiss = ::dismissFavorites) {
                Row(Modifier.height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::dismissFavorites) { Icon(Icons.Outlined.Close, "关闭") }
                    Text("添加到收藏夹", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (onCreateFavoriteFolder != null) {
                        TextButton(onClick = {
                            if (model.forMedia(state) == null) return@TextButton
                            draft = state.favoriteDraft()
                            onCreateFavoriteFolder()
                        }, enabled = !state.busy && folderResult == null) {
                            Icon(Icons.Filled.Add, null)
                            Text("新建收藏夹")
                        }
                    }
                }
                if (reopening || state.loadingFolders || folderError != null) {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        if (folderError == null) CircularProgressIndicator()
                        else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(folderError.orEmpty())
                            TextButton(onClick = { model.forMedia(state)?.retryFavorites() }) { Text("重试") }
                        }
                    }
                } else LazyColumn(Modifier.weight(1f)) {
                    items(folders, key = FavoriteChoice::id) { folder ->
                        val selected = folder.id in state.selectedFolderIds
                        val full = !selected && favoriteFolderIsFull(folder.attr, folder.mediaCount)
                        Row(
                            Modifier.fillMaxWidth().toggleable(value = selected, enabled = !state.busy && !full,
                                role = Role.Checkbox, onValueChange = { model.forMedia(state)?.toggleFolder(folder.id) })
                                .padding(start = 16.dp, end = 24.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (folder.attr and 1L == 0L) Icons.Outlined.Folder else Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = if (full) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface,
                            )
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(folder.title)
                                Text(
                                    "${mediaCount(folder.mediaCount)}个内容${if (full) "(已满)" else ""} · ${if (folder.attr and 1L == 0L) "公开" else "私密"}",
                                    color = if (full) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (full) Icon(
                                Icons.Outlined.IndeterminateCheckBox, null,
                                Modifier.size(21.6.dp), tint = MaterialTheme.colorScheme.outline,
                            ) else Checkbox(selected, null, enabled = !state.busy)
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = .1f))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(25.dp, Alignment.End),
                ) {
                    FilledTonalButton(onClick = ::dismissFavorites, colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.inverseOnSurface, contentColor = MaterialTheme.colorScheme.outline,
                    )) { Text("取消") }
                    FilledTonalButton(onClick = {
                        val current = model.forMedia(state) ?: return@FilledTonalButton
                        if (feedbackEnabled) view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                        current.confirmFavorites()
                    }, enabled = !state.busy && folderError == null && folderResult == null) { Text("完成") }
                }
            }
        }
    }
}

@Composable
private fun FavoriteSheetLayout(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val configuration = LocalConfiguration.current
    val landscape = configuration.screenWidthDp > configuration.screenHeightDp
    val density = LocalDensity.current
    BoxWithConstraints {
        val full = (constraints.maxHeight - WindowInsets.safeDrawing.getTop(density)).coerceAtLeast(1).toFloat()
        val sheet = remember(full, landscape, density) {
            FavoriteSheetScroll(full, landscape, with(density) { 50.dp.toPx() })
        }
        val target = sheet.target
        if (target != null && sheet.height != target) {
            LaunchedEffect(sheet, target) {
                animate(sheet.height, target, animationSpec = tween(150)) { value, _ ->
                    if (sheet.target == target) sheet.height = value
                }
            }
        } else if (target == 0f) {
            LaunchedEffect(sheet) { onDismiss() }
        }
        Column(
            // Keep Material's expanded anchor until the drag is released at zero.
            Modifier.fillMaxWidth().height(with(density) { sheet.height.coerceAtLeast(1f).toDp() })
                .nestedScroll(sheet)
                .draggable(rememberDraggableState { sheet.drag(it) }, Orientation.Vertical,
                    onDragStopped = { sheet.settle(it) })
                .semantics {
                    dismiss { onDismiss(); true }
                    if (sheet.height < full) expand { sheet.target = full; true }
                    if (sheet.height > sheet.initial) collapse { sheet.target = sheet.initial; true }
                }
                .safeDrawingPadding(),
            content = content,
        )
    }
}

internal class FavoriteSheetScroll(
    private val full: Float, landscape: Boolean, private val minFling: Float,
) : NestedScrollConnection {
    val initial = if (landscape) full else full * .7f
    private val stops = if (landscape) floatArrayOf(0f, full) else floatArrayOf(0f, initial, full)
    var height by mutableFloatStateOf(initial)
    // A drag clears the target until either the pre-fling or post-fling pass settles it.
    var target by mutableStateOf<Float?>(initial)

    fun drag(delta: Float): Offset {
        val before = height
        height = (height - delta).coerceIn(0f, full)
        if (height != before) target = null
        return Offset(0f, before - height)
    }

    fun settle(velocity: Float) {
        target = when {
            velocity > minFling -> stops.last { it <= height }
            velocity < -minFling -> stops.first { it >= height }
            else -> stops.minBy { kotlin.math.abs(it - height) }
        }
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
        if (source == NestedScrollSource.UserInput && available.y < 0f) drag(available.y) else Offset.Zero

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (source == NestedScrollSource.UserInput && available.y > 0f) drag(available.y) else Offset.Zero

    override suspend fun onPreFling(available: Velocity): Velocity =
        if (available.y < 0f && height < full) finishDrag(available) else Velocity.Zero

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = finishDrag(available)

    private fun finishDrag(available: Velocity): Velocity {
        if (target != null) return Velocity.Zero
        settle(available.y)
        return Velocity(0f, available.y)
    }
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
