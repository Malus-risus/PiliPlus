package com.example.piliplus.feature.browse

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil3.compose.AsyncImage
import com.example.piliplus.core.designsystem.BindModalSheetFeedback
import com.example.piliplus.core.network.BiliApiClient
import kotlinx.coroutines.delay

@Composable
internal fun FavoriteShareSheet(
    folder: BrowseItem, draft: ReplyDraft, api: BiliApiClient,
    navigate: (String, Map<String, String>) -> Unit, busy: Boolean,
    update: (ReplyDraft?) -> Unit, publish: () -> Unit,
) = DynamicShareEditor(
    picture = folder.cover, title = folder.title, author = folder.metadata.ownerName,
    draft = draft, api = api, navigate = navigate, busy = busy,
    update = { update(it) }, publish = publish, onDismiss = { update(null) },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DynamicShareEditor(
    picture: String?, title: String, author: String?, draft: ReplyDraft, api: BiliApiClient,
    navigate: (String, Map<String, String>) -> Unit, busy: Boolean,
    update: (ReplyDraft) -> Unit, publish: () -> Unit, onDismiss: () -> Unit,
    topMention: ReplyMention? = null, toolbarEnd: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val emoteOwner = rememberReplyEmoteOwner(api)
    var expanded by rememberSaveable { mutableStateOf(false) }
    var emoji by rememberSaveable { mutableStateOf(false) }
    var mention by rememberSaveable { mutableStateOf(false) }
    var typedAt by rememberSaveable { mutableStateOf(false) }
    val mentionList = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val dismiss = { if (!busy) onDismiss() }
    ModalBottomSheet(
        onDismissRequest = dismiss, dragHandle = null,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        BindModalSheetFeedback()
        val keyboard = LocalSoftwareKeyboardController.current
        val focusManager = LocalFocusManager.current
        val panelHeight = rememberPublishPanelHeight()
        var initialFocus by remember { mutableStateOf(true) }
        var stopped by remember { mutableStateOf(false) }
        var resumeCount by remember { mutableIntStateOf(0) }
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
            stopped = true
            focusManager.clearFocus(force = true)
        }
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            if (stopped) {
                stopped = false
                resumeCount++
            }
        }
        LaunchedEffect(expanded, emoji, mention, resumeCount) {
            if (emoji || mention) {
                focusManager.clearFocus(force = true)
                if (emoji && !mention) keyboard?.hide()
            } else if (expanded) {
                if (initialFocus) {
                    initialFocus = false
                    delay(300)
                } else {
                    withFrameNanos { }
                }
                if (stopped) return@LaunchedEffect
                focus.requestFocus()
                keyboard?.show()
            }
        }
        Column(Modifier.fillMaxWidth().imePadding().animateContentSize(tween(300))) {
            if (!expanded) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("分享至动态", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = publish, enabled = !busy, contentPadding = PaddingValues(20.dp, 10.dp)) {
                        Text("立即发布")
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable(enabled = !busy) { expanded = true }) {
                    Box(Modifier.width(2.dp).height(26.dp).background(colors.primary))
                    Text("说点什么吧", color = colors.outline, fontSize = 15.sp, lineHeight = 26.sp)
                }
                DynamicSharePreview(picture, title, author)
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = colors.outline.copy(alpha = .1f))
                Box(Modifier.fillMaxWidth().height(48.dp).clickable(enabled = !busy, onClick = dismiss),
                    contentAlignment = Alignment.Center) { Text("取消", color = colors.outline) }
                Spacer(Modifier.height(10.dp))
            } else {
                Box(Modifier.fillMaxWidth().height(66.dp).padding(16.dp), contentAlignment = Alignment.Center) {
                    FilledTonalIconButton(onClick = dismiss, enabled = !busy, modifier = Modifier.align(Alignment.CenterStart).size(34.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", Modifier.size(18.dp))
                    }
                    Text("分享至动态", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    FilledTonalButton(onClick = publish, enabled = !busy, modifier = Modifier.align(Alignment.CenterEnd),
                        contentPadding = PaddingValues(horizontal = 20.dp)) { Text("发布") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    val submit = { if (!busy && draft.value.text.isNotBlank()) publish() }
                    ReplyInput(draft, "说点什么吧", focus, !busy, Modifier.padding(horizontal = 16.dp), Int.MAX_VALUE,
                        keyboardActions = KeyboardActions(onDone = { submit() }, onSend = { submit() }),
                        onFocused = { if (!mention) emoji = false }) { next ->
                        update(next)
                        if (next.value.text.length == draft.value.text.length + 1 &&
                            next.value.text.getOrNull(next.value.selection.end - 1) == '@') {
                            typedAt = true
                            mention = true
                        }
                    }
                    DynamicSharePreview(picture, title, author)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    ToolbarButton(if (emoji) "输入" else "表情", if (emoji) Icons.Default.Keyboard else Icons.Default.EmojiEmotions, emoji) {
                        emoji = !emoji
                    }
                    Spacer(Modifier.width(16.dp))
                    ToolbarButton("@", Icons.Default.AlternateEmail) {
                        typedAt = false
                        mention = true
                    }
                    if (toolbarEnd != null) {
                        Spacer(Modifier.weight(1f))
                        toolbarEnd()
                    }
                }
                if (emoji) Box(Modifier.height(panelHeight)) {
                    ReplyEmotePanel(api, emoteOwner, navigate) { text, url, _ ->
                        update(draft.insertEmote(text, url))
                    }
                }
            }
        }
        if (mention) ReplyMentionPicker(api, topMention, mentionList, onDismiss = { mention = false }) { users ->
            update(draft.insertMentions(users, typedAt))
            typedAt = false
            mention = false
        }
    }
}

@Composable
private fun DynamicSharePreview(picture: String?, title: String, author: String?) {
    Spacer(Modifier.height(10.dp))
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (picture != null) {
                AsyncImage(picture, null, Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                if (!author.isNullOrEmpty()) Text("@$author", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
