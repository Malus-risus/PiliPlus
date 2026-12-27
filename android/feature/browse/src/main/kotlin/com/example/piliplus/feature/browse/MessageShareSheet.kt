package com.example.piliplus.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.PersonAddAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.ShareContact
import com.example.piliplus.core.data.ShareGrpc
import com.example.piliplus.core.designsystem.BindModalSheetFeedback
import com.example.piliplus.core.designsystem.Dialog
import com.example.piliplus.core.network.BiliRepository
import kotlinx.serialization.json.JsonObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageShareSheet(
    repository: BiliRepository, mid: Long, buvid: suspend () -> String, content: JsonObject,
    onNotice: (String) -> Unit, onLoading: (Boolean) -> Unit, onDismiss: () -> Unit,
) {
    val owner = remember(repository, mid, content) {
        object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
    }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    val model: MessageShareViewModel = viewModel(viewModelStoreOwner = owner) {
        MessageShareViewModel(ShareGrpc(repository.api, buvid), mid, content)
    }
    val state by model.state.collectAsStateWithLifecycle()
    val loading = rememberUpdatedState(onLoading)
    if (state.sending) DisposableEffect(Unit) {
        loading.value(true)
        onDispose { loading.value(false) }
    }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            model.clearNotice()
            if (state.sent) onDismiss()
            onNotice(it)
        }
    }
    if (state.loading) return
    val list = rememberLazyListState()
    val dismiss: () -> Unit = { if (!state.sending) onDismiss() }
    if (!state.contactsOpen || state.recipients.isNotEmpty()) {
        ModalBottomSheet(
            onDismissRequest = dismiss, dragHandle = null, sheetGesturesEnabled = false,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            BindModalSheetFeedback()
            val colors = MaterialTheme.colorScheme
            val focus = LocalFocusManager.current
            Column(Modifier.fillMaxWidth().imePadding().padding(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("分享给")
                    IconButton(dismiss, Modifier.size(32.dp)) {
                        Icon(Icons.Default.Clear, "关闭", Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.height(5.dp))
                Row(Modifier.fillMaxWidth().height(73.dp)) {
                    LazyRow(Modifier.weight(1f), state = list, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(state.recipients) { user ->
                            Recipient(user, user.mid in state.selected, !state.sending) { model.toggle(user.mid) }
                        }
                    }
                    Column(Modifier.width(65.dp).clickable(enabled = !state.sending) {
                        focus.clearFocus()
                        model.openContacts()
                    }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(50.dp).padding(5.dp).background(colors.inverseOnSurface, CircleShape),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.PersonAddAlt, null, tint = colors.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text("更多", fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(
                        value = state.message, onValueChange = model::edit, readOnly = state.sending,
                        modifier = Modifier.weight(1f).background(colors.inverseOnSurface, RoundedCornerShape(20.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        minLines = 1, maxLines = 2,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.None),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                        cursorBrush = SolidColor(colors.primary),
                        decorationBox = { field ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (state.message.isEmpty()) Text("说说你的想法吧...", color = colors.onSurfaceVariant, fontSize = 14.sp)
                                field()
                            }
                        },
                    )
                    Spacer(Modifier.width(12.dp))
                    FilledTonalButton(onClick = model::send, enabled = !state.sending, modifier = Modifier.height(36.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp)) { Text("发送") }
                }
            }
        }
    }
    if (state.contactsOpen) {
        val close = { model.closeContacts(null) }
        Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            ShareContacts(repository, mid, onSelect = {
                model.closeContacts(it)
                list.requestScrollToItem(0)
            }, onBack = close)
        }
    }
}

@Composable
private fun Recipient(user: ShareContact, selected: Boolean, enabled: Boolean, toggle: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Column(Modifier.width(65.dp).toggleable(selected, enabled = enabled, role = Role.Checkbox) { toggle() },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(50.dp), contentAlignment = Alignment.Center) {
            BrowseAvatarImage(user.avatar, Modifier.size(40.dp))
            if (selected) Box(Modifier.fillMaxSize().background(primary.copy(alpha = 0.3f), CircleShape)
                .border(1.5.dp, primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Check, null, Modifier.size(20.dp), tint = Color.White)
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(user.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
    }
}
