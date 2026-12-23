package com.example.piliplus.feature.settings

import android.content.pm.PackageManager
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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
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

internal data class SettingsDevice(
    val width: Double = 0.0,
    val touchSlop: Double = 18.0,
    val tablet: Boolean = false,
    val pip: Boolean = true,
)

@Composable
internal fun settingsDevice(): SettingsDevice {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    return SettingsDevice(
        width = LocalWindowInfo.current.containerSize.width / density.toDouble(),
        touchSlop = LocalViewConfiguration.current.touchSlop / context.resources.displayMetrics.density.toDouble(),
        tablet = LocalConfiguration.current.smallestScreenWidthDp >= 600,
        pip = remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) },
    )
}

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
    val device = settingsDevice()
    if (descriptor.key == "autoPiP" && !device.pip) return
    val tablet = device.tablet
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
    val value = settingValue(descriptor, preferences, device)
    val popup = descriptor.model == "PopupModel"
    val choices = if (popup) settingChoices(descriptor.key) else emptyList()
    var expanded by remember { mutableStateOf(false) }
    var rowHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val subtitle = if (popup) valueLabel(descriptor, value) else settingSubtitle(descriptor, preferences, value, device)
    Box {
        ListItem(
        headlineContent = {
            Text(descriptor.label, style = MaterialTheme.typography.titleMedium,
                color = if (rowEnabled || locked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
        },
        supportingContent = subtitle?.let { {
            Text(it, style = MaterialTheme.typography.labelMedium,
                color = if (popup) {
                    if (rowEnabled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline
                } else MaterialTheme.colorScheme.outline)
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
        }) else if (descriptor.key == "dynamicColor") ({
            ThemeTrailing(preferences)
        }) else if (descriptor.key == "reduceLuxColor") ({
            Box(Modifier.size(20.dp).background(Color(preferences.long("reduceLuxColor", 0xffffffffL)), CircleShape))
        }) else if (descriptor.key in listOf("danmakuLineHeight", "replyLengthLimit", "defaultPicQa", "previewQuality", "defaultToastOp")) ({
            Text(settingTrailingLabel(descriptor, value), style = MaterialTheme.typography.titleSmall)
        }) else null,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.onSizeChanged { rowHeight = it.height }.clickable(enabled = rowEnabled) {
            val route = descriptor.route
            when {
                descriptor.key in setOf("buvid", "@accountDetails") -> onEdit()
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

internal fun settingValue(
    descriptor: SettingDescriptor,
    preferences: AppPreferences,
    device: SettingsDevice = SettingsDevice(),
): JsonElement? {
    val value = preferences.value(descriptor.key, descriptor.box) ?: when (descriptor.key) {
        "replySortType" -> JsonPrimitive(1)
        "reply2SortType" -> JsonPrimitive(0)
        "liveQualityCellular" -> JsonPrimitive(250)
        "preferCodecsCellular" -> preferences.value("preferCodecs") ?: descriptor.defaultValue
        "CDNService" -> JsonPrimitive("backupUrl")
        "audioOutput" -> JsonPrimitive("opensles,aaudio,audiotrack")
        "hardwareDecoding" -> JsonPrimitive(if (BuildConfig.DEBUG) "auto-safe" else "mediacodec,auto-safe")
        "fullScreenMode" -> JsonPrimitive(if (device.tablet && preferences.bool("horizontalScreen", true)) 1 else 0)
        "touchSlopH" -> JsonPrimitive(device.touchSlop + 6.0)
        "pageTransition" -> JsonPrimitive(transitionNames.indexOf("native"))
        "memberTab" -> JsonPrimitive(0)
        else -> descriptor.defaultValue
    }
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

internal fun settingSubtitle(
    descriptor: SettingDescriptor,
    preferences: AppPreferences,
    value: JsonElement?,
    device: SettingsDevice = SettingsDevice(),
): String? {
    val raw = (value as? JsonPrimitive)?.content.orEmpty()
    if (descriptor.model == "getBanWordModel") {
        val words = raw.ifEmpty { "点击添加" }
        return if (descriptor.description.isEmpty()) words else "${descriptor.description}\n$words"
    }
    if (descriptor.model == "getVideoFilterSelectModel") {
        val filter = descriptor.label.endsWith("过滤")
        val title = descriptor.label.removeSuffix("过滤")
        val suffix = filterSuffix(descriptor.key, preferences)
        val detail = if (filter) "过滤掉${title}小于「$raw$suffix」的视频" else "当前$title:「$raw$suffix」"
        return when {
            descriptor.description.startsWith("作用域: ") -> "${descriptor.description}\n$detail"
            descriptor.description.isNotEmpty() -> descriptor.description
            else -> detail
        }
    }
    return when (descriptor.key) {
        "rcmdSource" -> valueLabel(descriptor, value)
        "CDNService" -> "当前使用：${cdnLabels[raw] ?: raw}，部分 CDN 可能失效，如无法播放请尝试切换"
        "liveCdnUrl" -> "当前使用：${raw.ifEmpty { "默认" }}"
        "defaultVideoQa", "defaultVideoQaCellular", "liveQuality", "liveQualityCellular" -> "当前画质：${valueLabel(descriptor, value)}"
        "defaultAudioQa", "defaultAudioQaCellular" -> "当前音质：${valueLabel(descriptor, value)}"
        "preferCodecs", "preferCodecsCellular" -> {
            val codecs = (value as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
            "首选解码格式：${codecs.joinToString(",")}，请根据设备支持情况与需求调整"
        }
        "audioOutput" -> "当前：$raw"
        "bufferSize" -> "当前：${preferences.bufferSizeMb}MB。点播视频的前向和后向缓冲区大小（此选项即mpv的--demuxer-max-bytes，--demuxer-max-back-bytes）。直播流请设置下方的直播缓冲大小"
        "bufferSec" -> "当前：${preferences.bufferSeconds}s。点播视频的实际缓冲为大小与时长二者的最小值（此选项即mpv的--cache-secs）。直播流该选项无效，请设置下方的直播缓冲时长"
        "liveBufferSize" -> {
            val size = preferences.double("liveBufferSize")
            val text = if (size > 0) "${size}MB" else "跟随缓冲大小（${decimalLabel(JsonPrimitive(preferences.bufferSizeMb * 2), 0)}MB）"
            "当前：$text。仅对直播流生效，小于等于0时使用缓冲大小的2倍（此选项即mpv的--demuxer-max-bytes）"
        }
        "liveBufferSec" -> {
            val sec = preferences.double("liveBufferSec")
            "当前：${if (sec > 0) "${sec}s" else "不限制"}。仅对直播流生效，大于0时可限制直播缓冲时长以降低延迟（此选项即mpv的--cache-secs）"
        }
        "autosync" -> "当前：$raw（此项即mpv的--autosync）"
        "videoSync" -> "当前：$raw（此项即mpv的--video-sync）"
        "hardwareDecoding" -> "当前：$raw（此项即mpv的--hwdec）"
        "audioNormalization" -> {
            val fallback = preferences.string("fallbackNormalization", "0")
            "当前:「${normalizationTitle(raw)}」" + if (fallback == "0") "" else "，无参数时:「${normalizationTitle(fallback)}」"
        }
        "superResolutionType" -> "当前:「${valueLabel(descriptor, value)}」\n默认设置对番剧生效, 其他视频默认关闭\n超分辨率需要启用硬件解码, 若启用硬件解码后仍然不生效, 尝试切换硬件解码器为 auto-copy"
        "subtitlePreferenceV2" -> "当前选择偏好：${valueLabel(descriptor, value)}"
        "fullScreenMode" -> "当前全屏方向：${valueLabel(descriptor, value)}"
        "pageTransition" -> "当前：${transitionNames.getOrNull((value as? JsonPrimitive)?.intOrNull ?: -1) ?: raw}"
        "memberTab" -> "当前优先展示「${valueLabel(descriptor, value)}」"
        "recommendCardWidth" -> {
            val home = preferences.double("recommendCardWidth", 240.0).toInt()
            val other = preferences.double("smallCardWidth", 240.0).toInt()
            "当前: 主页${home}dp 其他${other}dp，屏幕宽度:${decimalLabel(JsonPrimitive(device.width), 2).toDouble()}dp。宽度越小列数越多。"
        }
        "touchSlopH" -> "当前:「$raw」，系统默认值: ${device.touchSlop}"
        "refreshDisplacement" -> {
            val height = preferences.double("refreshDisplacement", 20.0)
            "当前指示器高度: $height, 刷新滑动距离: ${(height + 49.0) * 1.5}"
        }
        "angleDegrees" -> "当前:「$raw°」"
        "uiScale" -> "当前缩放比例：${decimalLabel(value, 2)}"
        "playerVolume" -> "当前:「${decimalLabel(value, 0)}%」"
        "blockReplyAtCount" -> if ((value as? JsonPrimitive)?.intOrNull == null) "禁用" else "屏蔽${raw}个@及以上的评论"
        "foldDepth" -> "当前：「$raw」，0为不折叠"
        "dynamicColor" -> "当前主题：${if (preferences.dynamicColor) "动态取色" else "指定颜色"}"
        "mineTabs", "msgUnReadTypeV2" -> {
            val labels = multiChoiceLabels(descriptor.key)
            val current = (value as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull?.let(labels::getOrNull) }.orEmpty().distinct()
            "${if (descriptor.key == "mineTabs") "当前显示：" else "当前消息类型："}${current.joinToString("、")}"
        }
        "maxCacheSize" -> "当前最大缓存大小: 「${formatCacheSize(preferences.maxCacheSize)}」"
        else -> descriptor.description.takeIf { it.isNotEmpty() }
    }
}
