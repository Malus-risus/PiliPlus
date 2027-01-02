package com.example.piliplus.feature.browse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.ceil

internal data class ReplyEmote(val text: String, val imageUrl: String?, val size: Int?)
internal data class ReplyEmotePackage(val url: String, val type: Int, val emotes: List<ReplyEmote>, val small: Boolean)
internal data class ReplyEmoteState(val packages: List<ReplyEmotePackage> = emptyList(), val loading: Boolean = true, val error: String? = null)

internal fun replyEmoteParameters() = mapOf("business" to "reply", "web_location" to "333.1245")

internal fun parseReplyEmotePackages(data: JsonObject): List<ReplyEmotePackage> =
    (data["packages"] as? JsonArray).orEmpty().mapNotNull { element ->
        val pack = element as? JsonObject ?: return@mapNotNull null
        val entries = (pack["emote"] as? JsonArray).orEmpty()
        val small = ((entries.firstOrNull() as? JsonObject)?.get("meta") as? JsonObject)?.get("size").intValue() == 1
        val type = pack["type"].intValue()
        val emotes = entries.mapNotNull { itemElement ->
            val item = itemElement as? JsonObject ?: return@mapNotNull null
            val text = item.string("text")
            if (text.isEmpty()) return@mapNotNull null
            ReplyEmote(text, if (type == 4) null else item.string("url").takeIf(String::isNotBlank), if (type == 4) null else if (small) 24 else 42)
        }
        ReplyEmotePackage(pack.string("url"), type, emotes, small)
    }

private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
private fun JsonElement?.intValue() = (this as? JsonPrimitive)?.intOrNull ?: 0
internal fun replyEmoteColumnCount(availableWidthDp: Float, maxExtentDp: Int) =
    ceil((availableWidthDp + 8) / (maxExtentDp + 8)).toInt().coerceAtLeast(1)

internal fun replyEmotePreviewPosition(anchor: IntRect, window: IntSize, popup: IntSize): IntOffset {
    val x = (anchor.left + (anchor.width - popup.width) / 2).coerceIn(0, (window.width - popup.width).coerceAtLeast(0))
    val above = anchor.top >= popup.height + 8
    val y = if (above) anchor.top - popup.height - 8 else anchor.bottom + 8
    return IntOffset(x, y.coerceIn(0, (window.height - popup.height).coerceAtLeast(0)))
}

internal class ReplyEmotePanelViewModel(private val api: BiliApiClient) : ViewModel() {
    private val mutable = MutableStateFlow(ReplyEmoteState())
    val state = mutable.asStateFlow()

    init { reload() }

    fun reload() {
        mutable.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                mutable.update { it.copy(packages = parseReplyEmotePackages(api.get(BiliEndpoints.myEmote, replyEmoteParameters())), loading = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                mutable.update { it.copy(loading = false, error = failure.message ?: "加载失败") }
            }
        }
    }

    companion object {
        fun factory(api: BiliApiClient) = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = ReplyEmotePanelViewModel(api) as T
        }
    }
}

@Composable
internal fun rememberReplyEditorOwner(api: BiliApiClient): ViewModelStoreOwner {
    val owner = remember(api) {
        object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
    }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    return owner
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReplyEmotePanel(
    api: BiliApiClient, owner: ViewModelStoreOwner,
    navigate: (String, Map<String, String>) -> Unit, onChoose: (String, String?, Int?) -> Unit,
) {
    val factory = remember(api) { ReplyEmotePanelViewModel.factory(api) }
    val model: ReplyEmotePanelViewModel = viewModel(viewModelStoreOwner = owner, factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    var preview by remember(model) { mutableStateOf<ReplyEmote?>(null) }
    var selectedTab by remember(model) { mutableIntStateOf(0) }
    when {
        state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        state.error != null || state.packages.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Row(Modifier.clip(RoundedCornerShape(6.dp)).combinedClickable(onClick = model::reload).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Refresh, contentDescription = null)
                Text(state.error ?: "没有数据", Modifier.padding(start = 8.dp))
            }
        }
        else -> Column(Modifier.fillMaxSize()) {
            val currentTab = selectedTab.coerceIn(state.packages.indices)
            val pack = state.packages[currentTab]
            val textPackage = pack.type == 4
            val size = if (pack.small) 40 else 60
            Box(Modifier.weight(1f).fillMaxWidth()) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val maxExtent = if (textPackage) 100 else size
                    val columns = replyEmoteColumnCount(maxWidth.value - 24, maxExtent)
                    LazyVerticalGrid(
                        columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(columns),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(pack.emotes) { emote ->
                            Box(Modifier.height(size.dp).clip(RoundedCornerShape(6.dp)).combinedClickable(
                                onClick = { onChoose(emote.text, emote.imageUrl, emote.size) },
                                onLongClick = { if (emote.imageUrl != null) preview = emote },
                            ).padding(6.dp), contentAlignment = Alignment.Center) {
                                if (textPackage) Text(emote.text, maxLines = 1, overflow = TextOverflow.Clip)
                                else AsyncImage(emote.imageUrl, contentDescription = emote.text, modifier = Modifier.size(size.dp), contentScale = ContentScale.Fit)
                                if (preview == emote && emote.imageUrl != null) {
                                    Popup(
                                        popupPositionProvider = object : PopupPositionProvider {
                                            override fun calculatePosition(
                                                anchorBounds: IntRect,
                                                windowSize: IntSize,
                                                layoutDirection: LayoutDirection,
                                                popupContentSize: IntSize,
                                            ) = replyEmotePreviewPosition(anchorBounds, windowSize, popupContentSize)
                                        },
                                        onDismissRequest = { preview = null },
                                        properties = PopupProperties(focusable = true),
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.surface,
                                            shadowElevation = 2.dp,
                                        ) {
                                            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                                AsyncImage(emote.imageUrl, contentDescription = emote.text, modifier = Modifier.size(70.dp), contentScale = ContentScale.Fit)
                                                Text(emote.text, fontSize = 12.sp, lineHeight = 12.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .1f))
            Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(modifier = Modifier.padding(horizontal = 10.dp), onClick = {
                    val url = "https://www.bilibili.com/h5/mall/emoji-package/home?navhide=1&native.theme=" + (if (dark) 2 else 1) + "&night=" + (if (dark) 1 else 0)
                    navigate("/webview", mapOf("url" to url))
                }) { Icon(Icons.Default.Settings, contentDescription = "表情设置", tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .8f)) }
                Row(Modifier.weight(1f).fillMaxHeight().horizontalScroll(rememberScrollState()).padding(end = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                    state.packages.forEachIndexed { index, item ->
                        Box(Modifier.padding(8.dp).size(40.dp).clip(RoundedCornerShape(6.dp)).combinedClickable(onClick = { preview = null; selectedTab = index }), contentAlignment = Alignment.Center) {
                            AsyncImage(item.url, contentDescription = "表情包 " + (index + 1), modifier = Modifier.size(24.dp), contentScale = ContentScale.Fit)
                        }
                    }
                }
            }
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}
