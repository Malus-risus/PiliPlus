package com.example.piliplus.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.SettingDescriptor
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

internal fun settingId(descriptor: SettingDescriptor): String = "${descriptor.box}:${descriptor.key}"

internal fun LazyListScope.settingRows(
    descriptors: List<SettingDescriptor>,
    preferences: AppPreferences,
    onChange: (SettingDescriptor, JsonElement) -> Unit,
    onEdit: (SettingDescriptor) -> Unit,
    onOpenTool: (String) -> Unit,
) {
    items(descriptors, key = ::settingId) { descriptor ->
        SettingRow(descriptor, preferences, { onChange(descriptor, it) }, { onEdit(descriptor) }, onOpenTool)
    }
}

@Composable
internal fun SettingRow(
    descriptor: SettingDescriptor,
    preferences: AppPreferences,
    onChange: (JsonElement) -> Unit,
    onEdit: () -> Unit,
    onOpenTool: (String) -> Unit,
) {
    val tablet = LocalConfiguration.current.smallestScreenWidthDp >= 600
    val defaultBoolean = (descriptor.defaultValue as? JsonPrimitive)?.booleanOrNull
        ?: (descriptor.symbol in listOf("horizontalScreen", "horizontalSeasonPanel", "horizontalMemberPage", "dynamicsWaterfallFlow")
            && preferences.bool("horizontalScreen", tablet))
    val checked = preferences.bool(descriptor.key, defaultBoolean, descriptor.box)
    if (descriptor.model == "SplitModel") {
        val model = SplitModel(descriptor)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ListItem(
                headlineContent = {
                    Text(descriptor.label, style = MaterialTheme.typography.titleMedium,
                        color = if (checked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                },
                supportingContent = { SettingSubtitle(descriptor) },
                leadingContent = { SettingLeadingIcon(descriptor) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.weight(1f).clickable(enabled = checked) {
                    model.configurationRoute(checked)?.let(onOpenTool)
                },
            )
            VerticalDivider(Modifier.height(25.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            Switch(
                checked = checked,
                onCheckedChange = { onChange(JsonPrimitive(it)) },
                modifier = Modifier.padding(start = 4.dp, end = 24.dp)
                    .semantics { contentDescription = descriptor.label }
                    .graphicsLayer {
                        scaleX = 0.8f
                        scaleY = 0.8f
                        transformOrigin = TransformOrigin(1f, 0.5f)
                    },
            )
        }
        return
    }
    val locked = descriptor.model == "LockedModel"
    val switch = descriptor.model == "SwitchModel" || locked
    val rowEnabled = !locked && (!switch || descriptor.route == null || checked)
    val value = settingValue(descriptor, preferences)
    val popup = descriptor.model == "PopupModel"
    val choices = settingChoices(descriptor.key)
    var expanded by remember { mutableStateOf(false) }
    var rowHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val subtitle = if (popup) valueLabel(descriptor, value) else settingSubtitle(descriptor, preferences, value)
    Box {
        ListItem(
        headlineContent = {
            Text(descriptor.label, style = MaterialTheme.typography.titleMedium,
                color = if (rowEnabled || locked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
        },
        supportingContent = subtitle?.let { {
            Text(it, style = MaterialTheme.typography.labelMedium,
                color = if (popup) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline)
        } },
        leadingContent = { SettingLeadingIcon(descriptor) },
        trailingContent = if (switch) ({
            Switch(
                checked = if (locked) true else checked,
                onCheckedChange = if (locked) null else ({ onChange(JsonPrimitive(it)) }),
                thumbContent = if (locked) ({ Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(16.dp)) }) else null,
                modifier = Modifier.semantics { contentDescription = descriptor.label }.graphicsLayer {
                    scaleX = 0.8f
                    scaleY = 0.8f
                    transformOrigin = TransformOrigin(1f, 0.5f)
                },
            )
        }) else if (descriptor.key in listOf("danmakuLineHeight", "replyLengthLimit", "defaultPicQa", "previewQuality", "defaultToastOp")) ({
            Text(settingTrailingLabel(descriptor, value), style = MaterialTheme.typography.titleSmall)
        }) else null,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.onSizeChanged { rowHeight = it.height }.clickable(enabled = rowEnabled) {
            val route = descriptor.route
            when {
                route != null -> onOpenTool(route)
                switch -> onChange(JsonPrimitive(!checked))
                popup && choices.isNotEmpty() -> expanded = true
                else -> onEdit()
            }
        },
    )
        DropdownMenu(
            expanded = expanded, onDismissRequest = { expanded = false },
            offset = DpOffset(56.dp, 5.dp - with(density) { rowHeight.toDp() }),
        ) {
            choices.forEach { choice ->
                DropdownMenuItem(
                    text = { Text(choice.label) },
                    onClick = { expanded = false; if (choice.value != value) onChange(choice.value) },
                    modifier = if (choice.value == value) Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest) else Modifier,
                )
            }
        }
    }
}

@Composable
private fun SettingSubtitle(descriptor: SettingDescriptor) {
    if (descriptor.description.isNotEmpty()) {
        Text(descriptor.description, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
    }
}

internal fun settingValue(descriptor: SettingDescriptor, preferences: AppPreferences): JsonElement? {
    val value = preferences.value(descriptor.key, descriptor.box) ?: descriptor.defaultValue
    if (descriptor.key == "rcmdSource" && (value as? JsonPrimitive)?.intOrNull !in 0..2) {
        return JsonPrimitive(if (preferences.bool("appRcmd", true)) 0 else 1)
    }
    return value
}

internal fun settingTrailingLabel(descriptor: SettingDescriptor, value: JsonElement?): String {
    val text = (value as? JsonPrimitive)?.content.orEmpty()
    return when (descriptor.key) {
        "replyLengthLimit" -> "${text}行"
        "defaultPicQa", "previewQuality" -> "$text%"
        "defaultToastOp" -> decimalLabel(value, 1)
        else -> text
    }
}

private fun decimalLabel(value: JsonElement?, digits: Int): String =
    String.format(java.util.Locale.ROOT, "%.${digits}f", (value as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0)

internal fun settingSubtitle(descriptor: SettingDescriptor, preferences: AppPreferences, value: JsonElement?): String? {
    val raw = (value as? JsonPrimitive)?.content.orEmpty()
    if (descriptor.model == "getBanWordModel") {
        val words = raw.ifEmpty { "点击添加" }
        return if (descriptor.description.isEmpty()) words else "${descriptor.description}\n$words"
    }
    if (descriptor.model == "getVideoFilterSelectModel") {
        val filter = descriptor.label.endsWith("过滤")
        val title = descriptor.label.removeSuffix("过滤")
        val suffix = when (descriptor.key) {
            "minLikeRatioForRecommend" -> "%"
            "minDurationForRcmd", "fastForBackwardDuration" -> "s"
            "sliderOffset" -> if (preferences.bool("useRelativeSlide")) "%" else "s"
            else -> ""
        }
        val detail = if (filter) "过滤掉${title}小于「$raw$suffix」的视频" else "当前$title:「$raw$suffix」"
        return when {
            descriptor.description.startsWith("作用域: ") -> "${descriptor.description}\n$detail"
            descriptor.description.isNotEmpty() -> descriptor.description
            else -> detail
        }
    }
    return when (descriptor.key) {
        "rcmdSource" -> valueLabel(descriptor, value)
        "liveCdnUrl" -> "当前使用：${raw.ifEmpty { "默认" }}"
        "defaultVideoQa", "defaultVideoQaCellular", "liveQuality", "liveQualityCellular" -> "当前画质：${valueLabel(descriptor, value)}"
        "defaultAudioQa", "defaultAudioQaCellular" -> "当前音质：${valueLabel(descriptor, value)}"
        "angleDegrees" -> "当前:「$raw°」"
        "uiScale" -> "当前缩放比例：${decimalLabel(value, 2)}"
        "playerVolume" -> "当前:「${decimalLabel(value, 0)}%」"
        "blockReplyAtCount" -> if ((value as? JsonPrimitive)?.intOrNull == null) "禁用" else "屏蔽${raw}个@及以上的评论"
        "foldDepth" -> "当前：「$raw」，0为不折叠"
        "dynamicColor" -> "当前主题：${if (preferences.dynamicColor) "动态取色" else "指定颜色"}"
        "mineTabs", "msgUnReadTypeV2" -> {
            val labels = if (descriptor.key == "mineTabs") listOf("我的收藏", "观看记录", "稍后再看", "我的订阅")
                else listOf("私信", "回复我的", "@我", "收到的赞", "系统通知")
            val current = (value as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull?.let(labels::getOrNull) }.orEmpty()
            "${if (descriptor.key == "mineTabs") "当前显示：" else "当前消息类型："}${current.joinToString("、")}"
        }
        "maxCacheSize" -> "当前最大缓存大小: 「${formatCacheSize(preferences.maxCacheSize)}」"
        else -> descriptor.description.takeIf { it.isNotEmpty() }
    }
}
