package com.example.piliplus.feature.settings

import android.graphics.Typeface
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.SettingsRepository
import com.example.piliplus.core.designsystem.Dialog
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

internal fun fontStacked(width: Float, height: Float) = width < 600f || height >= width

@Composable
internal fun FontSizeSelectScreen(
    settings: SettingsRepository,
    onBack: () -> Unit,
    onNotice: (String) -> Unit,
    modifier: Modifier = Modifier,
    onLoading: ((Boolean) -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val model: FontSettingsViewModel = viewModel { FontSettingsViewModel(context, settings) }
    val state by model.state.collectAsStateWithLifecycle()
    val loading by rememberUpdatedState(onLoading)
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importFont(uri)
    }
    val leave = { model.close(); onBack() }
    BackHandler { if (!state.saving && !state.importing) leave() }
    LaunchedEffect(model) { model.open() }
    LaunchedEffect(state.saved) { if (state.saved) leave() }
    LaunchedEffect(state.message) {
        state.message?.let { onNotice(it); model.consumeMessage() }
    }
    if (state.importing) {
        if (loading != null) {
            DisposableEffect(Unit) {
                loading?.invoke(true)
                onDispose { loading?.invoke(false) }
            }
        } else Dialog(onDismissRequest = {}) { CircularProgressIndicator() }
    }
    val editable = state.ready && !state.importing && !state.saving
    Scaffold(
        modifier = modifier,
        topBar = {
            SettingsAppBar("App字体设置", { if (!state.saving && !state.importing) leave() }) {
                TextButton(onClick = { model.select(FontSelection()) }, enabled = editable) { Text("重置") }
                TextButton(onClick = model::save, enabled = editable) { Text("确定") }
                Spacer(Modifier.width(12.dp))
            }
        },
    ) { padding ->
        if (state.ready) BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val divider = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
            val controls: @Composable (Modifier) -> Unit = {
                FontControls(state, model, it, editable) {
                    choose.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf",
                        "application/x-font-ttc", "application/octet-stream", "application/vnd.ms-opentype"))
                }
            }
            if (fontStacked(maxWidth.value, maxHeight.value)) {
                Column {
                    FontPreview(state, Modifier.fillMaxWidth().height(this@BoxWithConstraints.maxHeight / 2))
                    HorizontalDivider(color = divider)
                    controls(Modifier.weight(1f).fillMaxWidth())
                }
            } else {
                Row {
                    FontPreview(state, Modifier.fillMaxHeight().fillMaxWidth(0.65f))
                    VerticalDivider(color = divider)
                    controls(Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}

@Composable
private fun previewFamily(state: FontSettingsState, name: String?, weight: Int = 3): FontFamily {
    if (name == null) return FontFamily.Default
    val imported = state.custom[name]
    return remember(name, imported, weight) {
        val face = imported ?: Typeface.create(name, Typeface.NORMAL)
        val weighted = if (Build.VERSION.SDK_INT >= 28) Typeface.create(face, (weight + 1) * 100, false)
            else Typeface.create(face, if (weight >= 5) Typeface.BOLD else Typeface.NORMAL)
        FontFamily(weighted)
    }
}

@Composable
private fun FontPreview(state: FontSettingsState, modifier: Modifier) {
    val selection = state.selection
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            "abcdefghijklmnopqrstuvwxyz\nABCDEFGHIJKLMNOPQRSTUVWXYZ\n1234567890.:,;'\"(!?)+-*/=\n" +
                "我能吞下玻璃而不伤身体\n\n注：部分字体可能无法应用",
            fontFamily = previewFamily(state, selection.name, selection.weight),
            fontWeight = FontWeight((selection.weight + 1) * 100),
            fontSize = (14 * selection.scale).sp,
            lineHeight = (20 * selection.scale).sp,
        )
    }
}

@Composable
private fun FontControls(
    state: FontSettingsState,
    model: FontSettingsViewModel,
    modifier: Modifier,
    editable: Boolean,
    onImport: () -> Unit,
) {
    val selection = state.selection
    val list = rememberLazyListState(state.system.indexOf(selection.name).coerceAtLeast(0))
    val scope = rememberCoroutineScope()
    val divider = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
    Column(modifier) {
        Row(Modifier.clickable { scope.launch { list.scrollToItem(0) } }.padding(horizontal = 16.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("字体：", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(selection.label, Modifier.weight(1f), fontSize = 15.sp, fontFamily = previewFamily(state, selection.name))
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onImport, enabled = editable, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.Add, "导入", Modifier.size(20.dp))
            }
        }
        LazyColumn(Modifier.weight(1f), state = list) {
            item { FontRow(null, state, model, editable) }
            items(state.custom.keys.toList(), key = { it }) { FontRow(it, state, model, editable) }
            items(state.system, key = { it }) { FontRow(it, state, model, editable) }
        }
        HorizontalDivider(color = divider)
        FontSlider(
            title = "字重", value = selection.weight, max = 8, label = "w${(selection.weight + 1) * 100}",
            enabled = editable, onChange = { model.select(selection.copy(weight = it)) },
        )
        HorizontalDivider(color = divider)
        FontSlider(
            title = "字号", value = (selection.scale * 20).roundToInt() - 17, max = 15,
            label = if (selection.scale == 1.0) "默认" else String.format(Locale.ROOT, "%.2f", selection.scale),
            enabled = editable, onChange = { model.select(selection.copy(scale = (it + 17) / 20.0)) },
        )
    }
}

@Composable
private fun FontRow(name: String?, state: FontSettingsState, model: FontSettingsViewModel, editable: Boolean) {
    val current = name == state.selection.name
    Row(
        Modifier.fillMaxWidth().heightIn(min = 45.dp)
            .background(if (current) MaterialTheme.colorScheme.inverseOnSurface else Color.Transparent)
            .selectable(current, enabled = editable) { model.select(state.selection.copy(name = name)) }
            .padding(start = 16.dp, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name?.substringAfterLast('/') ?: "默认", Modifier.weight(1f),
            fontFamily = if (name == state.savedCustom) null else previewFamily(state, name))
        if (name != null && '/' in name && name != state.savedCustom) {
            IconButton(onClick = { model.remove(name) }, enabled = editable, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Filled.Close, "移除", Modifier.size(22.dp))
            }
        }
    }
}

@Composable
private fun FontSlider(title: String, value: Int, max: Int, label: String, enabled: Boolean, onChange: (Int) -> Unit) {
    val weight = title == "字重"
    Row(Modifier.padding(horizontal = 16.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$title：", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        if (weight) Text("w100", Modifier.width(40.dp), fontWeight = FontWeight.W100, fontSize = 14.sp)
        else Text("小", Modifier.width(40.dp), fontSize = 11.9.sp)
        BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            Slider(
                value = value.toFloat(),
                onValueChange = { onChange(it.roundToInt()) },
                enabled = enabled,
                steps = max - 1,
                valueRange = 0f..max.toFloat(),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = title; stateDescription = label },
            )
        }
        Box(Modifier.width(50.dp), contentAlignment = Alignment.CenterEnd) {
            if (weight) Text("w900", fontWeight = FontWeight.W900, fontSize = 14.sp)
            else Text("大", fontSize = 22.4.sp)
        }
    }
}



