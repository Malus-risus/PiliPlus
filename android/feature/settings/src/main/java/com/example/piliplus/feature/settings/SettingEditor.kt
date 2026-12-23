package com.example.piliplus.feature.settings

import androidx.compose.runtime.Composable
import com.example.piliplus.core.data.Account
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.SettingDescriptor
import java.security.SecureRandom
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal data class SettingChoice(val value: JsonElement, val label: String, val subtitle: String? = null)

internal fun settingChoices(key: String): List<SettingChoice> {
    if (key == "CDNService") return cdnLabels.map { (id, label) -> SettingChoice(JsonPrimitive(id), label) }
    val qualities = when (key) {
        "defaultVideoQa", "defaultVideoQaCellular" -> videoQualities
        "defaultAudioQa", "defaultAudioQaCellular" -> audioQualities
        "liveQuality", "liveQualityCellular" -> liveQualities
        else -> null
    }
    if (qualities != null) return qualities.map { (id, label) -> SettingChoice(JsonPrimitive(id), label) }
    if (key == "videoSync") return listOf(
        "audio", "display-resample", "display-resample-vdrop", "display-resample-desync", "display-tempo",
        "display-vdrop", "display-adrop", "display-desync", "desync",
    ).map { SettingChoice(JsonPrimitive(it), it) }
    val labels = when (key) {
        "memberTab" -> listOf("默认", "主页", "动态", "投稿", "收藏", "番剧", "课堂", "小店")
        "pageTransition" -> transitionNames
        "superResolutionType" -> listOf("禁用", "效率", "画质")
        "subtitlePreferenceV2" -> listOf("默认不显示字幕", "优先选择非自动生成(ai)字幕",
            "跳过自动生成(ai)字幕，选择第一个可用字幕", "静音时等同第二项，非静音时等同第三项")
        "fullScreenMode" -> listOf("按视频方向（默认）", "不改变当前方向", "强制竖屏", "强制横屏",
            "屏幕长宽比<1.2或为竖屏视频时竖屏，否则横屏", "忽略系统方向锁定，强制按重力转屏（仅安卓）")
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
    return labels.mapIndexed { index, label ->
        val subtitle = if (key == "rcmdSource" && index == 2) {
            "沿用公开的网页推荐接口，按哔哩哔哩官方 Windows 客户端首页实际发送的参数组合请求，不涉及私有接口与设备指纹"
        } else null
        SettingChoice(JsonPrimitive(index), label, subtitle)
    }
}

internal fun valueLabel(descriptor: SettingDescriptor, value: JsonElement?): String {
    if (value == null || value == JsonNull) return "默认"
    settingChoices(descriptor.key).firstOrNull { it.value == value }?.let { return it.label }
    return ((value as? JsonPrimitive)?.content ?: value.toString()).ifEmpty { "未设置" }
}

internal data class BuvidTarget(
    val accountId: String?,
    val mid: Long,
    val buvid: String,
)

internal fun buvidTargets(
    globalBuvid: String,
    accounts: List<Account>,
    accountBuvids: Map<String, String>,
): List<BuvidTarget> =
    listOf(BuvidTarget(null, 0L, globalBuvid)) + accounts.map { account ->
        BuvidTarget(account.id, account.mid, accountBuvids[account.id].orEmpty())
    }

internal fun parseAccountBuvids(exported: String): Map<String, String> {
    val root = runCatching { Json.parseToJsonElement(exported) as? JsonObject }.getOrNull() ?: return emptyMap()
    return root.mapNotNull { (accountId, element) ->
        val buvid = ((element as? JsonObject)?.get("buvid") as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf { it.isNotEmpty() }
            ?: return@mapNotNull null
        accountId to buvid
    }.toMap()
}

internal fun buvidUpdates(targets: List<BuvidTarget>): List<BuvidTarget> =
    targets.filter { it.buvid.isNotEmpty() }

internal fun filterBuvidInput(value: String): String =
    value.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }

internal fun buvidFromRandomBytes(bytes: ByteArray): String {
    require(bytes.size == 16) { "buvid 随机字节长度必须为 16" }
    val hex = bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }.uppercase()
    return "XY${hex[2]}${hex[12]}${hex[22]}$hex"
}

private val buvidRandom = SecureRandom()

internal fun generateBuvid(): String =
    buvidFromRandomBytes(ByteArray(16).also(buvidRandom::nextBytes))

@Composable
internal fun SettingEditor(
    descriptor: SettingDescriptor,
    value: JsonElement?,
    onDismiss: () -> Unit,
    onSave: (JsonElement) -> Unit,
    onReset: () -> Unit,
    preferences: AppPreferences,
    onNotice: (String) -> Unit,
    onSaveFields: (Map<String, JsonElement>, () -> Unit) -> Unit = { fields, done ->
        fields.values.lastOrNull()?.let(onSave)
        done()
    },
    cdnResults: Map<String, String> = emptyMap(),
    buvidTargets: List<BuvidTarget> = emptyList(),
    onSaveBuvid: ((List<BuvidTarget>) -> Unit)? = null,
) {
    val key = descriptor.key
    val slider = sliderSpec(key)
    when {
        key == "reduceLuxColor" -> ImageOverlayPicker(value, onDismiss, onSave, onReset)
        descriptor.model == "getVideoFilterSelectModel" ->
            FilterSettingDialog(descriptor, value, preferences, onDismiss, onSave, onNotice)
        multiChoiceLabels(key).isNotEmpty() -> MultiSettingDialog(descriptor, value, onDismiss, onSave)
        slider != null -> SliderSettingDialog(descriptor, slider, value, preferences, onDismiss, onSave, onReset) {
            onSaveFields(mapOf(descriptor.key to it), onDismiss)
        }
        key == "springDescription" -> SpringSettingDialog(value, onDismiss, onSave, onReset, onNotice)
        key == "audioNormalization" -> NormalizationDialog(preferences, onDismiss, onSaveFields)
        key == "checkDynamic" -> DynamicPeriodDialog(preferences, onDismiss, onSaveFields, onNotice)
        key == "enableSystemProxy" -> ProxySettingDialog(preferences, onDismiss) { onSaveFields(it, onDismiss) }
        key == "@accountDetails" -> AccountDetailsDialog(onDismiss)
        key == "buvid" -> BuvidSettingDialog(
            value = value,
            onDismiss = onDismiss,
            onSave = onSave,
            targets = buvidTargets,
            onSaveBuvid = onSaveBuvid,
        )
        key == "liveCdnUrl" -> LiveCdnDialog(value, onDismiss, onSave, onReset)
        key == "recommendCardWidth" -> CardWidthDialog(preferences, onDismiss) { fields, done -> onSaveFields(fields, done) }
        descriptor.model == "getBanWordModel" || key in inputSettingKeys ->
            InputSettingDialog(descriptor, value, onDismiss, onSave, onReset, onNotice)
        else -> {
            val title = if (key == "subtitlePreferenceV2") "字幕选择偏好" else descriptor.label
            val choices = settingChoices(key)
            val test = key == "CDNService" && preferences.bool("cdnSpeedTest", true)
            SettingsRadioDialog(
                title,
                if (test) choices.map { it.copy(subtitle = cdnResults[(it.value as JsonPrimitive).content] ?: "---") }
                else choices,
                value, onDismiss, onSave,
            )
        }
    }
}
