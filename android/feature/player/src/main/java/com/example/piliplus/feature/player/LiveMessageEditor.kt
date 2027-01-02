package com.example.piliplus.feature.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.designsystem.Dialog
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveMessageEditor(ui: LivePlaybackState, model: LivePlaybackViewModel, preferences: AppPreferences) {
    Dialog(model::closeEditor, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.setDimAmount(0f) }
        val density = LocalDensity.current
        val orientation = LocalConfiguration.current.orientation
        val minimum = if (LocalConfiguration.current.smallestScreenWidthDp >= 600) 300.dp else 170.dp
        var keyboardHeight by remember(orientation, density) { mutableStateOf(0.dp) }
        val target = with(density) { WindowInsets.imeAnimationTarget.getBottom(density).toDp() }
        if (target > 0.dp) SideEffect { keyboardHeight = target }
        val emoteHeight = maxOf(minimum, keyboardHeight)
        val focus = remember { FocusRequester() }
        val manager = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(ui.editorEmotes) {
            if (ui.editorEmotes) {
                manager.clearFocus()
                keyboard?.hide()
            } else {
                focus.requestFocus()
                keyboard?.show()
            }
        }
        val transition = remember { Animatable(1f) }
        LaunchedEffect(Unit) { transition.animateTo(0f, tween(400)) }
        val colors = MaterialTheme.colorScheme
        Box(Modifier.fillMaxSize().imePadding().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
            contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null, onClick = model::closeEditor))
            Surface(
                modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().graphicsLayer { translationY = size.height * transition.value },
                shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp), color = colors.surface,
            ) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 2.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ model.showEmotes(!ui.editorEmotes) }, Modifier.size(34.dp)) {
                            Icon(Icons.Outlined.EmojiEmotions, "表情", Modifier.size(22.dp),
                                tint = if (ui.editorEmotes) colors.primary else colors.onSurfaceVariant)
                        }
                        LiveMedalButton(ui, model::openMedals)
                        Spacer(Modifier.width(12.dp))
                        CompositionLocalProvider(LocalLiveEmotePreferences provides preferences) {
                            LiveDraftInput(ui, focus, model, Modifier.weight(1f).heightIn(min = 48.dp))
                        }
                        if (ui.draft.canSend) IconButton(model::clearDraft, Modifier.size(34.dp), enabled = !ui.sending) {
                            Icon(Icons.Filled.Clear, "清除", Modifier.size(22.dp), tint = colors.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(12.dp))
                        IconButton(model::sendDanmaku, Modifier.size(34.dp), enabled = ui.draft.canSend && !ui.sending) {
                            Icon(Icons.AutoMirrored.Filled.Send, "发送", Modifier.size(22.dp),
                                tint = if (ui.draft.canSend) colors.primary else colors.outline)
                        }
                    }
                    if (ui.editorEmotes) {
                        HorizontalDivider(color = colors.outline.copy(alpha = 0.1f))
                        CompositionLocalProvider(LocalLiveEmotePreferences provides preferences) {
                            LiveEmotePanel(ui.emotes, ui.emotesLoading, ui.emotesError, model::loadEmotes,
                                model::addEmote, model::sendUniqueEmote, Modifier.height(emoteHeight))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveDraftInput(ui: LivePlaybackState, focus: FocusRequester, model: LivePlaybackViewModel, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val draft = ui.draft
    val emoteAdvance = with(density) { 26.dp.toSp() }
    val text = buildAnnotatedString {
        append(buildString {
            append(draft.value.text)
            draft.blocks.filter { it.emote != null }.forEach { setCharAt(it.start, '　') }
        })
        for (block in draft.blocks) {
            val style = if (block.reply != null) SpanStyle(color = colors.primary)
            else SpanStyle(color = Color.Transparent, fontSize = emoteAdvance, letterSpacing = 0.sp)
            addStyle(style, block.start, block.end)
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val scroll = rememberScrollState()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val measured = layout?.takeIf { it.layoutInput.text.text == text.text }
    LaunchedEffect(measured, draft.value.selection, scroll.viewportSize, rtl) {
        if (measured == null || scroll.viewportSize == 0) return@LaunchedEffect
        val cursor = measured.getCursorRect(draft.value.selection.end)
        val x = (if (rtl) measured.size.width - cursor.left else cursor.left).roundToInt()
        val right = scroll.value + scroll.viewportSize - with(density) { 2.dp.roundToPx() }
        when {
            x < scroll.value -> scroll.scrollTo(x)
            x > right -> scroll.scrollTo(scroll.value + x - right)
        }
    }
    BasicTextField(
        value = draft.value, onValueChange = model::editDraft,
        modifier = modifier.focusRequester(focus), enabled = !ui.sending,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface), cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { model.sendDanmaku() }),
        singleLine = true, onTextLayout = { layout = it },
        visualTransformation = VisualTransformation { original ->
            TransformedText(if (original.text == draft.value.text) text else original, OffsetMapping.Identity)
        },
        decorationBox = { field ->
            Box(contentAlignment = Alignment.CenterStart) {
                // Give the field and the inline images one unbounded line and one shared viewport.
                Box(Modifier.fillMaxWidth().horizontalScroll(scroll)) {
                    if (text.isEmpty()) Text("输入弹幕内容", color = colors.onSurfaceVariant, fontSize = 14.sp)
                    field()
                    if (measured != null) {
                        draft.blocks.forEach { block ->
                            val emote = block.emote ?: return@forEach
                            val bounds = measured.getBoundingBox(block.start)
                            LiveEmoteImage(emote.text("url"), emote.text("emoji"), Modifier.absoluteOffset {
                                IntOffset((bounds.center.x - 11.dp.toPx()).roundToInt(),
                                    (bounds.center.y - 11.dp.toPx()).roundToInt())
                            }.size(22.dp))
                        }
                    }
                }
            }
        },
    )
}
