package com.example.piliplus.feature.browse

import android.app.Activity
import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.AndroidClipboard
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil3.compose.AsyncImage
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.network.BiliApiClient
import com.yalantis.ucrop.UCrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

private enum class ReplyPanel { Keyboard, Emote, More, Search }
internal const val REPLY_IMAGE_PLACEHOLDER = "\uFFFC"
private val replyEmoteSize = 22.dp
private val replyEmotePadding = 2.dp

@Composable
internal fun PublishKeyboardEffect(
    focus: FocusRequester, panelFocus: FocusRequester?, showKeyboard: Boolean, pickerOpen: Boolean = false,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val window = LocalWindowInfo.current
    var initialFocus by remember { mutableStateOf(true) }
    var stopped by remember { mutableStateOf(false) }
    var resumeCount by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        stopped = true
        if (panelFocus == null) focusManager.clearFocus(force = true)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (stopped) {
            stopped = false
            resumeCount++
        }
    }
    LaunchedEffect(showKeyboard, panelFocus, pickerOpen, stopped, resumeCount) {
        if (stopped) return@LaunchedEffect
        if (showKeyboard) {
            if (initialFocus) {
                initialFocus = false
                delay(300)
            }
            // ON_RESUME can precede the dialog regaining its input window.
            snapshotFlow { window.isWindowFocused }.first { it }
            withFrameNanos { }
            if (stopped) return@LaunchedEffect
            focus.requestFocus()
            withFrameNanos { }
            if (stopped || !window.isWindowFocused) return@LaunchedEffect
            keyboard?.show()
        } else {
            if (panelFocus != null) {
                // Clearing focus can immediately refocus the text field on Android 8.
                snapshotFlow { window.isWindowFocused }.first { it }
                panelFocus.requestFocus()
            } else focusManager.clearFocus(force = true)
            if (!pickerOpen) keyboard?.hide()
        }
    }
}

@Composable
internal fun ReplyEditor(
    draft: ReplyDraft, state: BrowseState, vm: BrowseViewModel, api: BiliApiClient,
    settings: SettingsRepository?, args: Map<String, String>, navigate: (String, Map<String, String>) -> Unit,
    positionMs: (() -> Long)? = null,
    frame: (suspend () -> android.graphics.Bitmap?)? = null,
) {
    val context = LocalContext.current.applicationContext
    val editorOwner = rememberReplyEditorOwner(api)
    var panel by remember { mutableStateOf(ReplyPanel.Keyboard) }
    val focus = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    val item = draft.item
    val crop = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        vm.finishReplyCrop(context, result.resultCode == Activity.RESULT_OK)
        if (result.resultCode == UCrop.RESULT_ERROR) {
            vm.replyNotice(result.data?.let { UCrop.getError(it) }?.message ?: "裁剪失败")
        }
    }
    var mentionFromTyping by remember { mutableStateOf<Boolean?>(null) }
    val mentionScroll = rememberLazyListState()
    fun toggle(target: ReplyPanel) {
        panel = if (panel == target) ReplyPanel.Keyboard else target
    }
    val oid = (args["oid"] ?: args["id"] ?: args["subjectId"])?.toLongOrNull()
    val type = (args["type"] ?: args["replyType"])?.toIntOrNull() ?: 1
    Dialog(onDismissRequest = vm::closeReplyEditor,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val panelHeight = rememberPublishPanelHeight()
        var visible by remember { mutableStateOf(false) }
        val offset by animateFloatAsState(if (visible) 0f else 1f, tween(500, easing = LinearEasing), label = "publish")
        LaunchedEffect(Unit) { visible = true }
        val panelFocus = remember(panel) {
            if (panel == ReplyPanel.More || panel == ReplyPanel.Emote) FocusRequester() else null
        }
        val mentionOpen = mentionFromTyping != null
        PublishKeyboardEffect(focus, panelFocus, showKeyboard = panel == ReplyPanel.Keyboard && !mentionOpen, pickerOpen = mentionOpen)
        Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null) {
            vm.closeReplyEditor()
        }.safeDrawingPadding().imePadding(), contentAlignment = Alignment.BottomCenter) {
            Surface(Modifier.widthIn(max = 640.dp).fillMaxWidth().graphicsLayer { translationY = size.height * offset }
                .clickable(remember { MutableInteractionSource() }, indication = null) {},
                shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)) {
                Column {
                    val hint = state.rootText?.takeIf { "可发" in it || "可见" in it } ?: "输入回复内容"
                    ReplyInput(draft, hint, focus, !state.busy, onFocused = {
                        if (!mentionOpen && panelFocus != null) panel = ReplyPanel.Keyboard
                    }) { next ->
                        vm.changeReply(next)
                        val cursor = next.value.selection.end
                        if (next.value.text.length == draft.value.text.length + 1 &&
                            next.value.text.getOrNull(cursor - 1) == '@') {
                            mentionFromTyping = true
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = .1f))
                    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            val emoji = panel == ReplyPanel.Emote
                            ToolbarButton(if (emoji) "输入" else "表情", if (emoji) Icons.Default.Keyboard else Icons.Default.EmojiEmotions, emoji, panelFocus) {
                                toggle(ReplyPanel.Emote)
                            }
                            if (item == null) ReplyPictureButton(draft.pictures,
                                { vm.changeReply(draft.copy(pictures = it)) }, vm::replyNotice)
                            ToolbarButton("@", Icons.Default.AlternateEmail) { mentionFromTyping = false }
                            ToolbarButton("公式", Icons.Default.Functions, draft.blocks.any { it.formula }) {
                                vm.changeReply(draft.toggleFormulas(vm::replyNotice))
                            }
                            val more = panel == ReplyPanel.More
                            ToolbarButton(if (more) "输入" else "更多", if (more) Icons.Default.Keyboard else Icons.Default.AddCircleOutline, more, panelFocus) {
                                toggle(ReplyPanel.More)
                            }
                            IconButton(onClick = { vm.changeReply(draft.copy(sync = !draft.sync)) },
                                modifier = Modifier.size(34.dp).semantics { contentDescription = "转到动态" }) {
                                val icons = remember { FontFamily(Font(com.example.piliplus.core.designsystem.R.font.custom_icon)) }
                                Text("\ue812", fontSize = 22.sp, fontFamily = icons,
                                    color = if (draft.sync) colors.primary else colors.onSurfaceVariant)
                            }
                        }
                        FilledTonalButton(onClick = { vm.perform("sendReply", item) },
                            enabled = !state.busy && draft.message.isNotBlank(),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)) { Text("发送") }
                    }
                    ReplyPicturePreview(draft.pictures, onCrop = { index ->
                        vm.cropReplyImage(context, index) { input, output ->
                            val options = UCrop.Options().apply {
                                setToolbarTitle("裁剪")
                                setToolbarColor(colors.secondaryContainer.toArgb())
                                setToolbarWidgetColor(colors.onSecondaryContainer.toArgb())
                                setStatusBarLight(colors.surface.luminance() >= .5f)
                            }
                            crop.launch(UCrop.of(input, output).withOptions(options).getIntent(context))
                        }
                    }) { vm.changeReply(draft.copy(pictures = it)) }
                    if (panel == ReplyPanel.Emote) Box(Modifier.height(panelHeight)) {
                        ReplyEmotePanel(api, editorOwner, navigate) { text, url, _ ->
                            vm.changeReply(draft.insertEmote(text, url))
                        }
                    }
                    if (panel == ReplyPanel.More) Row(Modifier.fillMaxWidth().height(panelHeight).padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (settings != null && oid != null) MoreButton("插入内容", Icons.Default.PostAdd) { panel = ReplyPanel.Search }
                        if (positionMs != null) MoreButton("视频进度", Icons.Default.MyLocation) {
                            vm.changeReply(draft.insert(" " + browseDuration(positionMs() / 1000L) + " "))
                        }
                        if (item == null && frame != null) MoreButton("视频截图", Icons.Default.AddPhotoAlternate) {
                            vm.addReplyFrame(context, frame)
                        }
                    }
                }
            }
        }
        mentionFromTyping?.let { typedAt ->
            val top = item?.let {
                val mid = it.raw.number("mid", it.raw.obj("member").number("mid"))
                if (mid > 0L) ReplyMention(it.title, mid, it.cover) else null
            } ?: args["uploaderMid"]?.toLongOrNull()?.let {
                ReplyMention(args["uploaderName"].orEmpty(), it, args["uploaderFace"].orEmpty())
            }
            ReplyMentionPicker(api, editorOwner, top, mentionScroll, { mentionFromTyping = null }) { users ->
                vm.changeReply(draft.insertMentions(users, typedAt))
                mentionFromTyping = null
            }
        }
        if (panel == ReplyPanel.Search && settings != null && oid != null) {
            ReplySearchPicker(api, editorOwner, settings, oid, type, { panel = ReplyPanel.More }) { title, url ->
                vm.changeReply(draft.insert("$title ", "$url "))
                panel = ReplyPanel.Keyboard
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun rememberPublishPanelHeight(): Dp {
    val configuration = LocalConfiguration.current
    val minimum = if (configuration.smallestScreenWidthDp >= 600) 300.dp else 170.dp
    val density = LocalDensity.current
    val target = with(density) { WindowInsets.imeAnimationTarget.getBottom(density).toDp() }
    var lastHeight by remember(configuration.orientation, density) { mutableStateOf(0.dp) }
    if (target > 0.dp) SideEffect { lastHeight = target }
    return maxOf(minimum, lastHeight)
}

// Keep the IME connection across external edits such as toolbar insertions.
private class ReplyField(initial: ReplyDraft, private val onEdit: (ReplyDraft) -> Unit) : InputTransformation {
    val state = TextFieldState(initial.value.text, initial.value.selection)
    private var current = initial

    fun bind(draft: ReplyDraft) {
        if (current == draft) return
        current = draft
        if (!state.text.contentEquals(draft.value.text) || state.selection != draft.value.selection) {
            state.edit {
                if (!asCharSequence().contentEquals(draft.value.text)) replace(0, length, draft.value.text)
                selection = draft.value.selection
            }
        }
    }

    override fun TextFieldBuffer.transformInput() {
        val updated = current.edit(this)
        if (!asCharSequence().contentEquals(updated.value.text)) replace(0, length, updated.value.text)
        if (selection != updated.value.selection) selection = updated.value.selection
        current = updated
        onEdit(updated)
    }

    suspend fun observeUndo() {
        snapshotFlow { TextFieldValue(state.text.toString(), state.selection) }.collect { value ->
            if (current.value != value) {
                current = current.edit(value)
                onEdit(current)
            }
        }
    }
}

@Composable
internal fun ReplyInput(
    draft: ReplyDraft, hint: String, focus: FocusRequester, enabled: Boolean,
    modifier: Modifier = Modifier.padding(start = 15.dp, end = 15.dp, top = 12.dp, bottom = 10.dp),
    maxLines: Int = 8, onKeyboardAction: KeyboardActionHandler? = null,
    onFocused: () -> Unit = {}, edit: (ReplyDraft) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val body = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface)
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val imageStyle = remember(measurer, density, body) {
        val width = with(density) { (replyEmoteSize + replyEmotePadding * 2).toPx() }
        val style = SpanStyle(fontSize = with(density) { width.toSp() }, letterSpacing = 0.sp)
        // An em space's advance depends on the resolved font. Measure it between ordinary runs.
        val probe = buildAnnotatedString { append("x\u2003x"); addStyle(style, 1, 2) }
        val advance = measurer.measure(probe, style = body).getBoundingBox(1).width
        if (advance > 0f) style.copy(textGeometricTransform = TextGeometricTransform(scaleX = width / advance)) else style
    }
    val onEdit by rememberUpdatedState(edit)
    val field = remember(draft.item?.id) { ReplyField(draft) { onEdit(it) } }
    SideEffect { field.bind(draft) }
    LaunchedEffect(field) { field.observeUndo() }
    val scroll = rememberScrollState()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val displayed by rememberUpdatedState(draft)
    val styles = remember(colors.primary, imageStyle) {
        OutputTransformation {
            val model = displayed
            if (!asCharSequence().contentEquals(model.value.text)) return@OutputTransformation
            // Keep the original placeholder and selection offsets in the draft.
            for (block in model.blocks) if (block.image != null) replace(block.start, block.end, "\u2003")
            for (block in model.blocks) {
                val style = when {
                    block.image != null -> imageStyle
                    block.emote -> continue
                    else -> SpanStyle(color = colors.primary)
                }
                addStyle(style, block.start, block.end)
            }
        }
    }
    val clipboard = LocalClipboard.current
    val editorClipboard = remember(clipboard) {
        if (clipboard !is AndroidClipboard) return@remember clipboard
        // Compose collapses or cuts the selection before writing its visual text in the same event.
        object : AndroidClipboard by clipboard {
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                val clip = clipEntry?.clipData?.takeIf { it.itemCount == 1 }
                val plain = clip?.getItemAt(0)?.text?.let { displayed.clipboardText(it.toString()) }
                clipboard.setClipEntry(if (plain == null) clipEntry else ClipEntry(ClipData.newPlainText("plain text", plain)))
            }
        }
    }
    CompositionLocalProvider(LocalClipboard provides editorClipboard) {
        BasicTextField(
            state = field.state, inputTransformation = field, outputTransformation = styles, scrollState = scroll,
            modifier = modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { if (it.isFocused) onFocused() }
                .onPreviewKeyEvent {
                    // Flutter's rich field has no undo action. Compose would restore text without its rich nodes.
                    it.isCtrlPressed && !it.isAltPressed && !it.isMetaPressed && (it.key == Key.Z || it.key == Key.Y)
                },
            enabled = enabled,
            onKeyboardAction = onKeyboardAction,
            textStyle = body,
            lineLimits = TextFieldLineLimits.MultiLine(4, maxLines),
            cursorBrush = SolidColor(colors.primary), onTextLayout = { layout = it() },
            decorator = { input ->
                Box(Modifier.clipToBounds()) {
                    if (draft.value.text.isEmpty()) Text(hint, color = colors.onSurfaceVariant, fontSize = 14.sp)
                    input()
                    val measured = layout
                    if (measured != null && measured.layoutInput.text.length == draft.value.text.length) {
                        for (block in draft.blocks) if (block.image != null) {
                            val bounds = measured.getBoundingBox(block.start)
                            AsyncImage(block.image, block.raw, Modifier.absoluteOffset {
                                IntOffset((bounds.left + replyEmotePadding.toPx()).roundToInt(),
                                    (bounds.center.y - replyEmoteSize.toPx() / 2).roundToInt() - scroll.value)
                            }.size(replyEmoteSize))
                        }
                    }
                }
            },
        )
    }
}

@Composable
internal fun ToolbarButton(
    label: String, icon: ImageVector, selected: Boolean = false, panelFocus: FocusRequester? = null, click: () -> Unit,
) {
    val modifier = if (panelFocus != null) {
        // Android 8 can refocus the field if the old button loses focusability before the new one takes focus.
        val focusable = Modifier.focusProperties { canFocus = true }
        if (selected) focusable.focusRequester(panelFocus) else focusable
    } else Modifier
    IconButton(onClick = click, modifier = modifier.size(34.dp)) {
        Icon(icon, label, Modifier.size(22.dp),
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MoreButton(label: String, icon: ImageVector, click: () -> Unit) {
    Column(Modifier.clickable(onClick = click), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(64.dp).background(MaterialTheme.colorScheme.inverseOnSurface, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(28.dp)) }
        Text(label, fontSize = 13.sp)
    }
}
