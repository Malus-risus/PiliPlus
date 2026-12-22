package com.example.piliplus.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.piliplus.core.data.SettingDescriptor
import com.example.piliplus.core.data.SettingKind
import com.example.piliplus.core.designsystem.AlertDialog
import java.math.BigDecimal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

internal data class SettingChoice(val value: JsonElement, val label: String)

internal fun settingChoices(key: String): List<SettingChoice> {
    val labels = when (key) {
        "themeMode" -> listOf("浅色", "深色", "跟随系统")
        "playRepeat" -> listOf("播完暂停", "顺序播放", "单个循环", "列表循环", "自动连播")
        "pgcSkipType" -> listOf("总是跳过", "跳过一次", "手动跳过", "仅显示", "禁用")
        "dynamicBadgeMode", "msgBadgeMode" -> listOf("隐藏", "红点", "数字")
        "upPanelPosition" -> listOf("顶部", "左侧常驻", "右侧常驻", "左侧抽屉", "右侧抽屉")
        "barHideType" -> listOf("即时", "同步")
        "superChatType" -> listOf("有效时间内显示", "常驻显示", "不显示")
        "btmProgressBehavior" -> listOf("始终展示", "始终隐藏", "仅全屏时展示", "仅全屏时隐藏")
        "defaultHomePage" -> listOf("首页", "动态", "我的")
        "defaultDynamicType" -> listOf("全部", "投稿", "番剧", "专栏")
        "replySortType", "reply2SortType" -> listOf("按时间", "按热度")
        "rcmdSource" -> listOf("App 端", "Web 端", "桌面端 / PC")
        else -> emptyList()
    }
    return labels.mapIndexed { index, label -> SettingChoice(JsonPrimitive(index), label) }
}

internal fun valueLabel(descriptor: SettingDescriptor, value: JsonElement?): String {
    if (value == null || value == JsonNull) return "默认"
    settingChoices(descriptor.key).firstOrNull { it.value == value }?.let { return it.label }
    return ((value as? JsonPrimitive)?.content ?: value.toString()).ifEmpty { "未设置" }
}

@Composable
internal fun SettingEditor(
    descriptor: SettingDescriptor,
    value: JsonElement?,
    onDismiss: () -> Unit,
    onSave: (JsonElement) -> Unit,
    onReset: () -> Unit,
) {
    val choices = settingChoices(descriptor.key)
    if (choices.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(descriptor.label) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                    choices.forEach { choice ->
                        Row(Modifier.fillMaxWidth().clickable { onSave(choice.value) }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = choice.value == value, onClick = { onSave(choice.value) })
                            Text(choice.label)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        )
        return
    }
    var text by rememberSaveable(descriptor.key) {
        mutableStateOf(if (descriptor.kind == SettingKind.TEXT) (value as? JsonPrimitive)?.content.orEmpty()
            else value?.takeUnless { it == JsonNull }?.toString().orEmpty())
    }
    var error by rememberSaveable(descriptor.key) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(descriptor.label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = if (descriptor.kind == SettingKind.JSON) 4 else 1,
                    maxLines = if (descriptor.kind == SettingKind.JSON) 12 else 4,
                    keyboardOptions = KeyboardOptions(keyboardType = when (descriptor.kind) {
                        SettingKind.INTEGER -> KeyboardType.Number
                        SettingKind.DECIMAL -> KeyboardType.Decimal
                        else -> KeyboardType.Text
                    }),
                    isError = error != null,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                try {
                    val updated = when (descriptor.kind) {
                        SettingKind.TEXT -> JsonPrimitive(text)
                        SettingKind.INTEGER -> JsonPrimitive(BigDecimal(text.trim()).longValueExact())
                        SettingKind.DECIMAL -> JsonPrimitive(text.trim().toDouble().also { require(it.isFinite()) })
                        SettingKind.BOOLEAN -> JsonPrimitive(text.trim().toBooleanStrict())
                        SettingKind.JSON -> Json.parseToJsonElement(text)
                    }
                    onSave(updated)
                } catch (errorValue: Exception) {
                    error = errorValue.message ?: "请输入有效的值"
                }
            }) { Text(if (descriptor.kind == SettingKind.TEXT && descriptor.key.startsWith("banWord")) "保存" else "确定") }
        },
        dismissButton = {
            Row {
                if (descriptor.key in listOf("uiScale", "springDescription")) TextButton(onClick = onReset) { Text("重置") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}
