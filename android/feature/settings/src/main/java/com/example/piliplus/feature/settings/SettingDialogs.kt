package com.example.piliplus.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Casino
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.SettingDescriptor
import com.example.piliplus.core.data.SettingKind
import com.example.piliplus.core.data.generateBuvid
import com.example.piliplus.core.designsystem.AlertDialog
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

internal data class SliderSpec(
    val title: String,
    val min: Float,
    val max: Float,
    val steps: Int,
    val suffix: String = "",
    val precise: Int = 1,
    val integer: Boolean = false,
)

internal fun sliderSpec(key: String): SliderSpec? = when (key) {
    "angleDegrees" -> SliderSpec("倾斜角度阈值", 10f, 90f, 89, "°", 0, true)
    "playerVolume" -> SliderSpec("播放器音量", 100f, 300f, 39, "%", 0, true)
    "defaultPicQa" -> SliderSpec("图片质量", 10f, 100f, 8, "%", 0, true)
    "previewQuality" -> SliderSpec("查看大图质量", 10f, 100f, 8, "%", 0, true)
    "defaultToastOp" -> SliderSpec("Toast不透明度", 0f, 1f, 9, precise = 1)
    "refreshDisplacement" -> SliderSpec("刷新指示器高度", 10f, 100f, 8, precise = 1)
    "retryCount" -> SliderSpec("连接重试次数", 0f, 8f, 7, precise = 0, integer = true)
    "retryDelay" -> SliderSpec("连接重试间隔", 0f, 1000f, 9, "ms", 0, true)
    "foldDepth" -> SliderSpec("线程式评论折叠阈值", 0f, 18f, 18, precise = 0, integer = true)
    "uiScale" -> SliderSpec("界面缩放", 0.5f, 2f, 29, precise = 2)
    else -> null
}

internal val inputSettingKeys = setOf(
    "buvid", "liveCdnUrl", "bufferSize", "bufferSec", "liveBufferSize", "liveBufferSec",
    "autosync", "danmakuLineHeight", "replyLengthLimit", "blockReplyAtCount", "touchSlopH",
    "maxCacheSize", "uiScale", "recommendCardWidth",
)

@Composable
internal fun SettingsRadioDialog(
    title: String,
    choices: List<SettingChoice>,
    value: JsonElement?,
    onDismiss: () -> Unit,
    onSave: (JsonElement) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                choices.forEach { choice ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onSave(choice.value) }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choice.value == value, onClick = null)
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(choice.label, style = MaterialTheme.typography.titleMedium)
                            choice.subtitle?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
internal fun MultiSettingDialog(
    descriptor: SettingDescriptor,
    value: JsonElement?,
    onDismiss: () -> Unit,
    onSave: (JsonElement) -> Unit,
) {
    val choices = multiChoiceValues(descriptor.key)
    val ordered = descriptor.key != "msgUnReadTypeV2"
    var selected by rememberSaveable(descriptor.key) {
        mutableStateOf(
            when (val current = value) {
                is JsonArray -> current.mapNotNull { (it as? JsonPrimitive)?.content }
                is JsonPrimitive -> current.content.split(',').filter(String::isNotEmpty)
                else -> emptyList()
            },
        )
    }
    var order by rememberSaveable(descriptor.key) {
        mutableStateOf(
            when (val current = value) {
                is JsonArray -> current.mapNotNull { (it as? JsonPrimitive)?.content }
                is JsonPrimitive -> current.content.split(',').filter(String::isNotEmpty)
                else -> emptyList()
            },
        )
    }
    val allKeys = choices.map { (it.value as JsonPrimitive).content }
    val active = (order.filter { it in allKeys } + allKeys.filter { it in selected && it !in order }).distinct()
    val shown = if (ordered) choices.sortedBy { allKeys.indexOf((it.value as JsonPrimitive).content).let { idx ->
        active.indexOf((it.value as JsonPrimitive).content).takeIf { it >= 0 } ?: (allKeys.size + idx)
    } } else choices
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(descriptor.label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                shown.forEach { choice ->
                    val raw = (choice.value as JsonPrimitive).content
                    val checked = raw in selected
                    val number = active.indexOf(raw).takeIf { it >= 0 }?.plus(1)
                    Row(
                        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) {
                            if (checked) {
                                selected = selected - raw
                                order = active.filter { it != raw }
                            } else {
                                selected = selected + raw
                                order = active + raw
                            }
                        }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (ordered && number != null) {
                            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                                Text(number.toString(), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        } else {
                            Checkbox(checked = checked, onCheckedChange = null)
                        }
                        Text(choice.label, Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (selected.isEmpty()) {
                    onDismiss()
                    return@TextButton
                }
                val orderedValues = if (ordered) active.filter { it in selected } else selected
                val result = when (descriptor.key) {
                    "audioOutput", "hardwareDecoding" -> JsonPrimitive(orderedValues.joinToString(","))
                    "msgUnReadTypeV2" -> JsonArray(orderedValues.mapNotNull(String::toIntOrNull).sorted().map { JsonPrimitive(it) })
                    else -> JsonArray(orderedValues.map { JsonPrimitive(it) })
                }
                onSave(result)
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
    )
}

@Composable
internal fun SliderSettingDialog(
    descriptor: SettingDescriptor,
    spec: SliderSpec,
    value: JsonElement?,
    preferences: AppPreferences,
    onDismiss: () -> Unit,
    onSave: (JsonElement) -> Unit,
    onReset: () -> Unit,
    onSaveFields: (Map<String, JsonElement>) -> Unit,
) {
    val initial = (value as? JsonPrimitive)?.content?.toFloatOrNull() ?: spec.min
    var current by rememberSaveable(descriptor.key) { mutableStateOf(initial.coerceIn(spec.min, spec.max)) }
    var text by rememberSaveable(descriptor.key) {
        mutableStateOf(if (spec.integer) current.roundToInt().toString() else String.format(Locale.ROOT, "%.${spec.precise}f", current))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(spec.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Slider(
                    value = current,
                    onValueChange = { next ->
                        current = next
                        text = if (spec.integer) next.roundToInt().toString() else String.format(Locale.ROOT, "%.${spec.precise}f", next)
                    },
                    valueRange = spec.min..spec.max,
                    steps = spec.steps,
                    modifier = Modifier.fillMaxWidth().semantics {
                        contentDescription = spec.title
                        stateDescription = text + spec.suffix
                    },
                )
                if (descriptor.key == "uiScale") {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { next ->
                            text = next.take(4).filter { it.isDigit() || it == '.' }
                            text.toDoubleOrNull()?.takeIf { it in 0.5..2.0 }?.let { current = it.toFloat() }
                        },
                        label = { Text("缩放比例") },
                        placeholder = { Text("0.50 - 2.00") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else Text(text + spec.suffix, color = MaterialTheme.colorScheme.outline)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val result = if (spec.integer) JsonPrimitive(current.roundToInt()) else JsonPrimitive(current.toDouble())
                onSave(result)
            }) { Text("确定") }
        },
        dismissButton = {
            Row {
                if (descriptor.key in setOf("uiScale", "springDescription")) TextButton(onClick = onReset) { Text("重置") }
                TextButton(onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.outline) }
            }
        },
    )
}

@Composable
internal fun FilterSettingDialog(
    descriptor: SettingDescriptor,
    value: JsonElement?,
    preferences: AppPreferences,
    onDismiss: () -> Unit,
    onSave: (JsonElement) -> Unit,
    onNotice: (String) -> Unit,
) {
    val current = (value as? JsonPrimitive)?.longOrNull ?: 0L
    val filter = descriptor.label.endsWith("过滤")
    val baseTitle = descriptor.label.removeSuffix("过滤")
    val suffix = filterSuffix(descriptor.key, preferences)
    val choices = filterChoices(descriptor.key, current, suffix)
    var custom by rememberSaveable { mutableStateOf(false) }
    var customText by rememberSaveable { mutableStateOf("") }
    if (!custom) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("选择$baseTitle${if (filter) "（0即不过滤）" else ""}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    choices.forEach { choice ->
                        val n = (choice.value as JsonPrimitive).longOrNull ?: -1L
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                if (n == -1L) custom = true else onSave(JsonPrimitive(n))
                            }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = n == current, onClick = null)
                            Text(choice.label, Modifier.padding(start = 8.dp))
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
        )
    } else {
        AlertDialog(
            onDismissRequest = { custom = false },
            title = { Text("自定义$baseTitle") },
            text = {
                OutlinedTextField(
                    value = customText,
                    onValueChange = { customText = it.filter(Char::isDigit) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsed = customText.toLongOrNull()
                    if (parsed == null) onNotice("FormatException: Invalid number")
                    else onSave(JsonPrimitive(parsed))
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { custom = false }) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
        )
    }
}

@Composable
internal fun SpringSettingDialog(
    value: JsonElement?,
    onDismiss: () -> Unit,
    onSave: (JsonElement) -> Unit,
    onReset: () -> Unit,
    onNotice: (String) -> Unit,
) {
    val initial = (value as? JsonArray)?.mapNotNull {
        (it as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.doubleOrNull
    }?.takeIf { it.size == 3 && it.all(Double::isFinite) }
        ?: listOf(1.0, 438.64908449286037, 41.88790204786391)
    var physical by rememberSaveable { mutableStateOf(true) }
    var fields by rememberSaveable { mutableStateOf(initial.map { it.toString() }) }
    fun physicalToDuration() {
        val mass = fields[0].toDouble()
        val stiffness = fields[1].toDouble()
        val damping = fields[2].toDouble()
        require(listOf(mass, stiffness, damping).all(Double::isFinite))
        require(mass > 0.0 && stiffness > 0.0 && damping >= 0.0)
        val duration = sqrt(4 * Math.PI * Math.PI * mass / stiffness)
        val ratio = damping / (2.0 * sqrt(mass * stiffness))
        val bounce = if (ratio < 1.0) 1.0 - ratio else 1.0 / ratio - 1.0
        require(duration.isFinite() && bounce.isFinite())
        fields = listOf(duration.toString(), bounce.toString())
    }
    fun durationToPhysical() {
        val duration = fields[0].toDouble()
        val bounce = fields[1].toDouble()
        require(duration.isFinite() && duration > 0.0 && bounce.isFinite())
        val clamped = bounce.coerceIn(-1.0, 1.0)
        val stiffness = 4 * Math.PI * Math.PI / duration.pow(2)
        val ratio = if (clamped > 0) 1.0 - clamped else 1.0 / (clamped + 1.0)
        val damping = 2 * sqrt(stiffness) * ratio
        require(stiffness.isFinite() && damping.isFinite())
        fields = listOf("1", stiffness.toString(), damping.toString())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("弹簧参数", Modifier.weight(1f))
                TextButton(onClick = {
                    runCatching { if (physical) physicalToDuration() else durationToPhysical() }
                        .onSuccess { physical = !physical }
                        .onFailure { onNotice(it.message ?: it.toString()) }
                }) { Text(if (physical) "滑动时间" else "物理参数") }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val labels = if (physical) listOf("mass", "stiffness", "damping") else listOf("duration", "bounce")
                labels.forEachIndexed { index, label ->
                    val suffix = springSuffix(physical, index)
                    OutlinedTextField(
                        value = fields.getOrElse(index) { "" },
                        onValueChange = { next ->
                            val filtered = next.filter { it.isDigit() || it == '.' || (!physical && index == 1 && it == '-') }
                            fields = fields.toMutableList().apply { if (index < size) set(index, filtered) }
                        },
                        label = { Text(label) },
                        suffix = if (suffix.isEmpty()) null else { { Text(suffix) } },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                runCatching {
                    if (!physical) durationToPhysical()
                    springValue(fields)
                }.onSuccess(onSave).onFailure { onNotice(it.message ?: it.toString()) }
            }) { Text("确定") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onReset) { Text("重置") }
                TextButton(onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.outline) }
            }
        },
    )
}

@Composable
internal fun NormalizationDialog(
    preferences: AppPreferences,
    onDismiss: () -> Unit,
    onSaveFields: (Map<String, JsonElement>, () -> Unit) -> Unit,
) {
    var fallback by rememberSaveable { mutableStateOf(false) }
    var custom by rememberSaveable { mutableStateOf(false) }
    var customText by rememberSaveable { mutableStateOf("") }
    val customFocus = remember { FocusRequester() }
    LaunchedEffect(custom) { if (custom) customFocus.requestFocus() }
    val key = normalizationKey(fallback)
    val current = preferences.string(key, "0")
    val values = normalizationValues(current, fallback)
    if (!custom) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(if (fallback) "服务器无loudnorm配置时使用" else "音量均衡") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                    values.forEach { value ->
                        Row(Modifier.fillMaxWidth().clickable {
                            if (value == "3") {
                                customText = ""
                                custom = true
                            } else {
                                val openFallback = normalizationNeedsFallback(value, fallback)
                                onSaveFields(mapOf(key to JsonPrimitive(value))) {
                                    if (openFallback) fallback = true else onDismiss()
                                }
                            }
                        }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = current == value, onClick = null)
                            Text(normalizationOptionTitle(value), Modifier.padding(start = 8.dp))
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
        )
    } else {
        AlertDialog(
            onDismissRequest = { custom = false },
            title = { Text("自定义参数") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("等同于 --lavfi-complex=\"[aid1] 参数 [ao]\"")
                    OutlinedTextField(
                        customText,
                        { customText = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().focusRequester(customFocus),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val param = customText
                    val openFallback = normalizationNeedsFallback(param, fallback, customInput = true)
                    onSaveFields(mapOf(key to JsonPrimitive(param))) {
                        custom = false
                        customText = ""
                        if (openFallback) fallback = true else onDismiss()
                    }
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { custom = false }) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
        )
    }
}

@Composable
internal fun DynamicPeriodDialog(
    preferences: AppPreferences,
    onDismiss: () -> Unit,
    onSaveFields: (Map<String, JsonElement>, () -> Unit) -> Unit,
    onNotice: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(preferences.int("dynamicPeriod", 5).toString()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("检查周期") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.filter(Char::isDigit) },
                suffix = { Text("min") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                val value = text.toIntOrNull()
                if (value == null) onNotice("FormatException: Invalid number")
                else onSaveFields(mapOf("dynamicPeriod" to JsonPrimitive(value)), onDismiss)
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
    )
}

@Composable
internal fun QuickFavDialog(
    folders: List<FavoriteFolder>,
    selectedId: Long?,
    onDismiss: () -> Unit,
    onSelect: (Long?) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择默认收藏夹") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                folders.forEach { folder ->
                    Row(
                        Modifier.fillMaxWidth().toggleable(folder.id == selectedId, role = Role.RadioButton) { checked ->
                            onSelect(if (checked) folder.id else null)
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = folder.id == selectedId, onClick = null)
                        Text(folder.title, Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = {},
    )
}

@Composable
internal fun ProxySettingDialog(
    preferences: AppPreferences,
    onDismiss: () -> Unit,
    onSaveFields: (Map<String, JsonElement>) -> Unit,
) {
    var host by rememberSaveable { mutableStateOf(preferences.string("systemProxyHost")) }
    var port by rememberSaveable { mutableStateOf(preferences.string("systemProxyPort")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置代理") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(host, { host = it }, label = { Text("请输入Host，使用 . 分割") },
                    shape = RoundedCornerShape(6.dp), singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(port, { port = it.filter(Char::isDigit) }, label = { Text("请输入Port") },
                    shape = RoundedCornerShape(6.dp), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSaveFields(mapOf("systemProxyHost" to JsonPrimitive(host), "systemProxyPort" to JsonPrimitive(port)))
            }) { Text("确认") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
    )
}

@Composable
internal fun AccountDetailsDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("账号模式详情") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                accountModeDetails.forEach { (role, endpoints) ->
                    Text(role.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth())
                    Text(endpoints.joinToString("\n"))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("确认") } },
    )
}

@Composable
internal fun BuvidSettingDialog(
    value: JsonElement?,
    onDismiss: () -> Unit,
    onSave: (JsonElement) -> Unit,
    targets: List<BuvidTarget> = emptyList(),
    onSaveBuvid: ((List<BuvidTarget>) -> Unit)? = null,
) {
    val initial = remember(value, targets) {
        targets.ifEmpty { listOf(BuvidTarget(null, 0L, (value as? JsonPrimitive)?.content.orEmpty())) }
    }
    var texts by rememberSaveable(initial) { mutableStateOf(initial.map { it.buvid }) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("buvid") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                initial.forEachIndexed { index, target ->
                    OutlinedTextField(
                        value = texts.getOrElse(index) { target.buvid },
                        onValueChange = { next ->
                            val filtered = filterBuvidInput(next)
                            texts = texts.mapIndexed { currentIndex, current ->
                                if (currentIndex == index) filtered else current
                            }
                        },
                        label = { Text("mid: ${target.mid}") },
                        trailingIcon = {
                            IconButton(onClick = {
                                texts = texts.mapIndexed { currentIndex, current ->
                                    if (currentIndex == index) generateBuvid() else current
                                }
                            }) {
                                Icon(Icons.Outlined.Casino, contentDescription = "随机")
                            }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val updated = initial.mapIndexed { index, target ->
                    target.copy(buvid = texts.getOrElse(index) { target.buvid })
                }
                val saveBuvid = onSaveBuvid
                if (saveBuvid != null) saveBuvid(updated)
                else onSave(JsonPrimitive(updated.firstOrNull { it.accountId == null }?.buvid.orEmpty()))
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
    )
}

@Composable
internal fun LiveCdnDialog(
    value: JsonElement?,
    onDismiss: () -> Unit,
    onSave: (JsonElement) -> Unit,
    onReset: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf((value as? JsonPrimitive)?.content.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("输入CDN host") },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = {
            TextButton(onClick = {
                if (text.isBlank()) onReset()
                else onSave(JsonPrimitive(if (text.startsWith("http")) text else "https://$text"))
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
    )
}

@Composable
internal fun CardWidthDialog(
    preferences: AppPreferences,
    onDismiss: () -> Unit,
    onSaveFields: (Map<String, JsonElement>, () -> Unit) -> Unit,
) {
    var home by rememberSaveable { mutableStateOf(preferences.double("recommendCardWidth", 240.0).toFloat()) }
    var other by rememberSaveable { mutableStateOf(preferences.double("smallCardWidth", 240.0).toFloat()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("列表最大列宽度（默认240dp）") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("主页推荐流")
                Slider(home, { home = it }, valueRange = 150f..500f, steps = 34)
                Text("其他")
                Slider(other, { other = it }, valueRange = 150f..500f, steps = 34)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSaveFields(mapOf(
                    "recommendCardWidth" to JsonPrimitive(home.toDouble()),
                    "smallCardWidth" to JsonPrimitive(other.toDouble()),
                ), onDismiss)
            }) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.outline) } },
    )
}

@Composable
internal fun InputSettingDialog(
    descriptor: SettingDescriptor,
    value: JsonElement?,
    onDismiss: () -> Unit,
    onSave: (JsonElement) -> Unit,
    onReset: () -> Unit,
    onNotice: (String) -> Unit,
) {
    val initial = when {
        descriptor.kind == SettingKind.TEXT -> (value as? JsonPrimitive)?.content.orEmpty()
        value == null || value == JsonNull -> ""
        else -> (value as? JsonPrimitive)?.content ?: value.toString()
    }
    var text by rememberSaveable(descriptor.key) { mutableStateOf(initial) }
    var error by rememberSaveable(descriptor.key) { mutableStateOf<String?>(null) }
    val banWord = descriptor.model == "getBanWordModel"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(descriptor.label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (banWord) Text("使用|隔开，如：尝试|测试")
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 1,
                    maxLines = if (banWord) 4 else if (descriptor.kind == SettingKind.JSON) 12 else 4,
                    isError = error != null,
                    singleLine = !banWord && descriptor.kind != SettingKind.JSON,
                    keyboardOptions = KeyboardOptions(keyboardType = when (descriptor.key) {
                        "autosync", "replyLengthLimit", "blockReplyAtCount" -> KeyboardType.Number
                        "bufferSize", "bufferSec", "liveBufferSize", "liveBufferSec", "touchSlopH",
                        "maxCacheSize", "uiScale", "recommendCardWidth" -> KeyboardType.Decimal
                        else -> KeyboardType.Text
                    }),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                try {
                    val updated: JsonElement = when {
                        banWord -> JsonPrimitive(Regex(text, RegexOption.IGNORE_CASE).pattern)
                        descriptor.key == "liveCdnUrl" -> {
                            val value = text
                            if (value.isBlank()) JsonNull else JsonPrimitive(if (value.startsWith("http")) value else "https://$value")
                        }
                        descriptor.key == "blockReplyAtCount" -> {
                            val count = text.toIntOrNull() ?: throw NumberFormatException("Invalid int")
                            if (count > 0) JsonPrimitive(count) else JsonNull
                        }
                        descriptor.key == "maxCacheSize" -> {
                            val mb = text.toDoubleOrNull() ?: throw NumberFormatException("Invalid double")
                            require(mb.isFinite() && mb >= 0)
                            JsonPrimitive((mb * 1024 * 1024).toLong())
                        }
                        descriptor.key in setOf("bufferSize", "bufferSec", "liveBufferSize", "liveBufferSec", "touchSlopH", "uiScale", "recommendCardWidth") -> {
                            val d = text.toDoubleOrNull() ?: throw NumberFormatException("Invalid double")
                            require(d.isFinite())
                            JsonPrimitive(d)
                        }
                        descriptor.key == "danmakuLineHeight" -> {
                            val d = text.toDoubleOrNull() ?: throw NumberFormatException("Invalid double")
                            require(d.isFinite())
                            JsonPrimitive(maxOf(1.0, d))
                        }
                        descriptor.kind == SettingKind.INTEGER -> JsonPrimitive(BigDecimal(text.trim()).longValueExact())
                        descriptor.kind == SettingKind.DECIMAL -> {
                            val d = text.trim().toDouble()
                            require(d.isFinite())
                            JsonPrimitive(d)
                        }
                        descriptor.kind == SettingKind.JSON -> Json.parseToJsonElement(text)
                        else -> JsonPrimitive(text)
                    }
                    onSave(updated)
                } catch (e: Exception) {
                    error = e.message ?: "请输入有效的值"
                    onNotice(e.message ?: e.toString())
                }
            }) { Text(if (banWord) "保存" else "确定") }
        },
        dismissButton = {
            Row {
                if (descriptor.key == "uiScale") TextButton(onClick = onReset) { Text("重置") }
                TextButton(onClick = onDismiss) { Text("取消", color = MaterialTheme.colorScheme.outline) }
            }
        },
    )
}

































