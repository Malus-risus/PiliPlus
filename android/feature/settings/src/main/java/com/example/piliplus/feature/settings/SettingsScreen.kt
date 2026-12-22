package com.example.piliplus.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import com.example.piliplus.core.designsystem.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.JsonBackup
import com.example.piliplus.core.data.LocalHistoryRepository
import com.example.piliplus.core.data.SettingDescriptor
import com.example.piliplus.core.data.SettingKind
import com.example.piliplus.core.data.SettingsCatalog
import com.example.piliplus.core.data.SettingsRepository
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: SettingsRepository,
    history: LocalHistoryRepository,
    onBack: () -> Unit,
    onAccount: () -> Unit,
    onOpenTool: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val factory = remember(settings, history) { object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = SettingsViewModel(settings, history) as T
    } }
    val model: SettingsViewModel = viewModel(factory = factory)
    val preferences by settings.preferences.collectAsStateWithLifecycle()
    val storageError by settings.storageError.collectAsStateWithLifecycle()
    val message by model.message.collectAsStateWithLifecycle()
    var catalogError by remember { mutableStateOf<String?>(null) }
    val catalog by produceState<List<SettingDescriptor>>(emptyList(), context) {
        try {
            value = withContext(Dispatchers.IO) { SettingsCatalog.read(context).filterNot { it.desktopOnly } }
            catalogError = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            catalogError = "无法读取设置目录，请重新打开设置"
        }
    }
    var search by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("全部") }
    var editing by remember { mutableStateOf<SettingDescriptor?>(null) }
    var resetAll by remember { mutableStateOf(false) }
    var fileMessage by remember { mutableStateOf<String?>(null) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { JsonBackup.readText(it) }
                        ?: error("无法读取所选文件")
                }
            }.onSuccess { model.importJson(it) }.onFailure {
                if (it is CancellationException) throw it
                fileMessage = it.message ?: "设置导入失败"
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            fileMessage = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(settings.exportJson()) }
                        ?: error("无法写入所选文件")
                }
                "已导出设置"
            }.getOrElse {
                if (it is CancellationException) throw it
                it.message ?: "设置导出失败"
            }
        }
    }
    val shown = remember(catalog, search, category) {
        catalog.filter { (category == "全部" || it.category == category) && (search.isBlank() || listOf(it.label, it.key, it.description).any { text -> text.contains(search, ignoreCase = true) }) }
            .sortedWith(compareBy({ it.category }, { it.label }))
    }
    Scaffold(modifier = modifier, topBar = { TopAppBar(title = { Text("设置") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } }) }) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize()) {
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = search, onValueChange = { search = it }, label = { Text("搜索设置") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf("全部") + catalog.map { it.category }.distinct().sorted()) { item -> FilterChip(selected = category == item, onClick = { category = item }, label = { Text(item) }) }
                    }
                    storageError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    catalogError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    (fileMessage ?: message)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            if (search.isBlank() && category == "全部") {
                item {
                    ListItem(headlineContent = { Text("账号管理") }, supportingContent = { Text("登录、账号切换与隐私模式") }, modifier = Modifier.clickable(onClick = onAccount))
                    ListItem(headlineContent = { Text("空降助手") }, modifier = Modifier.clickable { onOpenTool("sponsorBlock") })
                    ListItem(headlineContent = { Text("弹幕屏蔽规则") }, modifier = Modifier.clickable { onOpenTool("dmBlock") })
                    ListItem(headlineContent = { Text("WebDAV 设置与同步") }, modifier = Modifier.clickable { onOpenTool("webdavSetting") })
                    Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { import.launch(arrayOf("application/json", "text/plain")) }) { Text("导入设置") }
                        TextButton(onClick = { export.launch("PiliPlus-settings.json") }) { Text("导出设置") }
                        TextButton(onClick = { resetAll = true }) { Text("恢复默认") }
                    }
                    HorizontalDivider()
                }
            }
            items(shown, key = { "${it.box}:${it.key}" }) { descriptor ->
                SettingRow(descriptor, preferences, onChange = { model.set(descriptor, it) }, onEdit = { editing = descriptor })
            }
            if (shown.isEmpty() && catalogError == null) item { Text("没有匹配的设置", Modifier.padding(24.dp)) }
            if (search.isBlank() && category == "全部") item {
                HorizontalDivider()
                ListItem(headlineContent = { Text("清空搜索历史") }, modifier = Modifier.clickable { model.clearSearchHistory() })
                ListItem(headlineContent = { Text("清空本地观看历史") }, modifier = Modifier.clickable { model.clearWatchHistory() })
                ListItem(headlineContent = { Text("清空本地数据缓存") }, modifier = Modifier.clickable { model.clearCache() })
                ListItem(headlineContent = { Text("运行日志") }, modifier = Modifier.clickable { onOpenTool("logs") })
            }
        }
    }
    editing?.let { descriptor -> SettingEditor(descriptor, preferences.value(descriptor.key, descriptor.box) ?: descriptor.defaultValue, onDismiss = { editing = null }, onSave = { model.set(descriptor, it); editing = null }, onReset = { model.reset(descriptor); editing = null }) }
    if (resetAll) AlertDialog(onDismissRequest = { resetAll = false }, title = { Text("恢复全部设置默认值") }, text = { Text("账号与观看历史将保留。") }, confirmButton = { TextButton(onClick = { model.resetAll(); resetAll = false }) { Text("恢复默认") } }, dismissButton = { TextButton(onClick = { resetAll = false }) { Text("取消") } })
}

@Composable
private fun SettingRow(descriptor: SettingDescriptor, preferences: AppPreferences, onChange: (JsonElement) -> Unit, onEdit: () -> Unit) {
    val value = preferences.value(descriptor.key, descriptor.box) ?: descriptor.defaultValue
    val boolean = (value as? JsonPrimitive)?.booleanOrNull ?: false
    ListItem(
        headlineContent = { Text(descriptor.label) },
        supportingContent = { Column { if (descriptor.description.isNotBlank()) Text(descriptor.description); if (descriptor.kind != SettingKind.BOOLEAN) Text(valueLabel(descriptor, value), maxLines = 2) } },
        trailingContent = if (descriptor.kind == SettingKind.BOOLEAN) { { Switch(checked = boolean, onCheckedChange = { onChange(JsonPrimitive(it)) }) } } else null,
        modifier = Modifier.clickable { if (descriptor.kind == SettingKind.BOOLEAN) onChange(JsonPrimitive(!boolean)) else onEdit() },
    )
}

private fun valueLabel(descriptor: SettingDescriptor, value: JsonElement?): String {
    if (value == null || value == JsonNull) return "默认"
    val text = (value as? JsonPrimitive)?.content ?: value.toString()
    if (descriptor.key == "themeMode") return mapOf("0" to "浅色", "1" to "深色", "2" to "跟随系统")[text] ?: text
    if (descriptor.key == "playRepeat") return mapOf("0" to "播完暂停", "1" to "顺序播放", "2" to "单个循环", "3" to "列表循环", "4" to "自动连播")[text] ?: text
    return text.ifBlank { "未设置" }
}

@Composable
private fun SettingEditor(descriptor: SettingDescriptor, value: JsonElement?, onDismiss: () -> Unit, onSave: (JsonElement) -> Unit, onReset: () -> Unit) {
    var text by remember(descriptor.key) { mutableStateOf(if (descriptor.kind == SettingKind.TEXT) (value as? JsonPrimitive)?.content.orEmpty() else value?.toString().orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(descriptor.label) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (descriptor.description.isNotBlank()) Text(descriptor.description)
            if (descriptor.key == "themeMode") Text("0：浅色 · 1：深色 · 2：跟随系统")
            if (descriptor.key == "playRepeat") Text("0：播完暂停 · 1：顺序播放 · 2：单个循环 · 3：列表循环 · 4：自动连播")
            OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(), label = { Text(if (descriptor.kind == SettingKind.JSON) "JSON" else "值") }, minLines = if (descriptor.kind == SettingKind.JSON) 3 else 1, maxLines = 8, visualTransformation = if (descriptor.key.contains("password", true)) PasswordVisualTransformation() else VisualTransformation.None, isError = error != null)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton(onClick = {
        try {
            val updated = when (descriptor.kind) {
                SettingKind.TEXT -> JsonPrimitive(text)
                SettingKind.INTEGER -> JsonPrimitive(BigDecimal(text.trim()).longValueExact())
                SettingKind.DECIMAL -> JsonPrimitive(text.trim().toDouble().also { require(it.isFinite()) })
                SettingKind.BOOLEAN -> JsonPrimitive(text.trim().toBooleanStrict())
                SettingKind.JSON -> Json.parseToJsonElement(text)
            }
            onSave(updated)
        } catch (_: Exception) { error = "请输入有效的${when (descriptor.kind) { SettingKind.INTEGER -> "整数"; SettingKind.DECIMAL -> "数字"; SettingKind.JSON -> "JSON"; else -> "值" }}" }
    }) { Text("保存") } }, dismissButton = { Row { TextButton(onClick = onReset) { Text("恢复默认") }; TextButton(onClick = onDismiss) { Text("取消") } } })
}
