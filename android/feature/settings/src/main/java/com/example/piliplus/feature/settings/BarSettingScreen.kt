package com.example.piliplus.feature.settings

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BarSettingScreen(
    settings: SettingsRepository,
    key: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onNotice: ((String) -> Unit)? = null,
) {
    val kind = BarSettingKind.fromKey(key)
    if (kind == null) {
        Scaffold(modifier = modifier, topBar = { SettingsAppBar("编辑", onBack) }) { padding ->
            Text("无效的栏位设置", Modifier.padding(padding).padding(24.dp))
        }
        return
    }
    val context = LocalContext.current
    val showNotice: (String) -> Unit = onNotice ?: { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    val factory = remember(settings, kind) {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(BarSettingViewModel::class.java))
                return BarSettingViewModel(settings, kind) as T
            }
        }
    }
    val model: BarSettingViewModel = viewModel(key = "barSetting:$key", factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var draggedKey by remember { mutableStateOf<Int?>(null) }
    var dragStart by remember { mutableFloatStateOf(0f) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("${kind.title}编辑") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
                },
                actions = {
                    TextButton(onClick = { model.reset { showNotice("重置成功，下次启动时生效"); onBack() } },
                        enabled = !state.loading && !state.saving) { Text("重置") }
                    TextButton(onClick = { model.save { showNotice("保存成功，下次启动时生效") } },
                        enabled = !state.loading && !state.saving) { Text("保存") }
                    Spacer(Modifier.width(12.dp))
                },
                expandedHeight = 56.dp,
            )
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
                .pointerInput(model, listState) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { position ->
                            if (!model.state.value.loading && !model.state.value.saving) {
                                listState.layoutInfo.visibleItemsInfo.firstOrNull {
                                    it.key is Int && position.y >= it.offset && position.y < it.offset + it.size
                                }?.let {
                                    draggedKey = it.key as Int
                                    dragStart = it.offset.toFloat()
                                    dragOffset = 0f
                                }
                            }
                        },
                        onDragEnd = { draggedKey = null },
                        onDragCancel = { draggedKey = null },
                        onDrag = { change, amount ->
                            val active = draggedKey
                            if (active != null) {
                                change.consume()
                                dragOffset += amount.y
                                val layout = listState.layoutInfo
                                val dragged = layout.visibleItemsInfo.firstOrNull { it.key == active }
                                if (dragged != null) {
                                    val top = dragStart + dragOffset
                                    val center = top + dragged.size / 2f
                                    val target = layout.visibleItemsInfo.firstOrNull {
                                        it.key is Int && it.key != active && center >= it.offset && center < it.offset + it.size
                                    }
                                    if (target != null) {
                                        val items = model.state.value.items
                                        model.move(items.indexOfFirst { it.index == active }, items.indexOfFirst { it.index == target.key })
                                    }
                                    val scroll = when {
                                        top < layout.viewportStartOffset -> top - layout.viewportStartOffset
                                        top + dragged.size > layout.viewportEndOffset -> top + dragged.size - layout.viewportEndOffset
                                        else -> 0f
                                    }
                                    if (scroll != 0f) scope.launch { listState.scrollBy(scroll.coerceIn(-48f, 48f)) }
                                }
                            }
                        },
                    )
                },
        ) {
            items(state.items, key = { it.index }) { item ->
                val active = item.index == draggedKey
                ListItem(
                    headlineContent = { Text(item.label) },
                    leadingContent = { Icon(Icons.Filled.DragIndicator, contentDescription = null) },
                    trailingContent = { Checkbox(checked = item.enabled, onCheckedChange = null, enabled = !state.loading && !state.saving) },
                    modifier = (if (active) Modifier else Modifier.animateItem())
                        .zIndex(if (active) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (active) {
                                dragStart + dragOffset - (listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == item.index }?.offset ?: 0)
                            } else 0f
                        }
                        .toggleable(value = item.enabled, role = Role.Checkbox, enabled = !state.loading && !state.saving,
                            onValueChange = { model.toggle(item.index) })
                        .semantics {
                            customActions = listOf(
                                CustomAccessibilityAction("上移") {
                                    val index = model.state.value.items.indexOfFirst { it.index == item.index }
                                    model.move(index, index - 1)
                                    index > 0
                                },
                                CustomAccessibilityAction("下移") {
                                    val index = model.state.value.items.indexOfFirst { it.index == item.index }
                                    model.move(index, index + 1)
                                    index < model.state.value.items.lastIndex
                                },
                            )
                        },
                )
            }
            item(key = "hint") {
                Text("*长按拖动排序", Modifier.fillMaxWidth().padding(top = 10.dp, end = 34.dp), textAlign = TextAlign.End)
            }
            state.error?.let { item(key = "error") { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) } }
        }
    }
}

private class BarSettingViewModel(
    private val settings: SettingsRepository,
    private val kind: BarSettingKind,
) : ViewModel() {
    private val mutableState = MutableStateFlow(BarSettingState.load(kind, null).copy(loading = true))
    val state = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            settings.ready.first { it }
            mutableState.value = BarSettingState.load(kind, settings.preferences.value.indexList(kind.key, kind.labels.size))
                .copy(error = settings.storageError.value)
        }
    }

    fun toggle(index: Int) {
        mutableState.update { if (it.loading || it.saving) it else it.toggle(index) }
    }

    fun move(from: Int, to: Int) {
        mutableState.update { if (it.loading || it.saving) it else it.move(from, to) }
    }

    fun save(onSaved: () -> Unit) = persist(reset = false, onSuccess = onSaved)
    fun reset(onReset: () -> Unit) = persist(reset = true, onSuccess = onReset)

    private fun persist(reset: Boolean, onSuccess: () -> Unit) {
        val current = mutableState.value
        if (current.loading || current.saving) return
        mutableState.value = current.copy(saving = true, error = null)
        viewModelScope.launch {
            try {
                if (reset) settings.reset(kind.key)
                else settings.set(kind.key, JsonArray(current.enabledIndices.map { JsonPrimitive(it) }))
                onSuccess()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableState.update { it.copy(error = error.message ?: "保存失败") }
            } finally {
                mutableState.update { it.copy(saving = false) }
            }
        }
    }
}
