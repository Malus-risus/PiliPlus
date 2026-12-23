package com.example.piliplus.feature.settings

import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.network.BiliEndpoints
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

internal val accountModeDetails = with(BiliEndpoints) {
    listOf(
        AccountRole.HEARTBEAT to listOf(
            videoIntro, replyList, replyReplyList, heartBeat, historyReport,
            roomEntryAction, liveLikeReport, mediaListHistory, liveTraceE, liveTraceX,
            pgcInfo, pugvInfo, ab2c, liveRoomInfo, liveRoomInfoH5,
            onlineTotal, dynamicDetail, aiConclusion, seasonArchives, seriesArchives,
            liveRoomDmToken, liveRoomDmPrefetch, superChatMsg, getLiveInfoByUser,
        ),
        AccountRole.RECOMMEND to listOf(
            recommendListWeb, recommendListApp, feedDislike, feedDislikeCancel, hotList,
            relatedList, liveList, searchTrending, searchRecommend, getRankApi,
            pgcRank, pgcSeasonRank, pgcIndexResult, popularSeriesOne, popularSeriesList,
            popularPrecious, liveAreaList, liveFeedIndex, liveSecondList, liveRoomAreaList,
            bgmRecommend, dynTopicRcmd, topicFeed, topicTop, liveFeedback,
            hotSearchList, searchDefault, searchSuggest, searchByType, searchAll,
            dynSearch, searchArchive, liveSearch,
        ),
        AccountRole.VIDEO to listOf(
            ugcUrl, pgcUrl, pugvUrl, ogvUrl, tvPlayUrl,
            videoshot,
        ),
    )
}

internal val videoQualities = mapOf(
    129 to "HDR Vivid", 127 to "8K 超高清", 126 to "杜比视界", 125 to "HDR 真彩", 120 to "4K 超高清",
    116 to "1080P 60帧", 112 to "1080P 高码率", 100 to "智能修复", 80 to "1080P 高清", 74 to "720P 60帧",
    64 to "720P 准高清", 32 to "480P 标清", 16 to "360P 流畅", 6 to "240P 极速",
)
internal val audioQualities = mapOf(
    30251 to "Hi-Res无损", 30255 to "杜比全景声", 30250 to "杜比全景声", 30280 to "192K", 30232 to "132K", 30216 to "64K",
)
internal val liveQualities = mapOf(
    30000 to "杜比", 25000 to "4K 原画", 20000 to "4K", 15000 to "2K", 10000 to "原画",
    400 to "蓝光", 250 to "超清", 150 to "高清", 80 to "流畅",
)

internal val transitionNames = listOf(
    "fade", "fadeIn", "rightToLeft", "leftToRight", "upToDown", "downToUp", "rightToLeftWithFade",
    "leftToRightWithFade", "zoom", "topLevel", "noTransition", "cupertino", "cupertinoDialog", "size",
    "circularReveal", "native", "sharedAxis",
)

internal val cdnHosts = mapOf(
    "ali" to "upos-sz-mirrorali.bilivideo.com",
    "alib" to "upos-sz-mirroralib.bilivideo.com",
    "alio1" to "upos-sz-mirroralio1.bilivideo.com",
    "cos" to "upos-sz-mirrorcos.bilivideo.com",
    "cosb" to "upos-sz-mirrorcosb.bilivideo.com",
    "coso1" to "upos-sz-mirrorcoso1.bilivideo.com",
    "hw" to "upos-sz-mirrorhw.bilivideo.com",
    "hwb" to "upos-sz-mirrorhwb.bilivideo.com",
    "hwo1" to "upos-sz-mirrorhwo1.bilivideo.com",
    "hw_08c" to "upos-sz-mirror08c.bilivideo.com",
    "hw_08h" to "upos-sz-mirror08h.bilivideo.com",
    "hw_08ct" to "upos-sz-mirror08ct.bilivideo.com",
    "tf_hw" to "upos-tf-all-hw.bilivideo.com",
    "tf_tx" to "upos-tf-all-tx.bilivideo.com",
    "akamai" to "upos-hz-mirrorakam.akamaized.net",
    "aliov" to "upos-sz-mirroraliov.bilivideo.com",
    "cosov" to "upos-sz-mirrorcosov.bilivideo.com",
    "hwov" to "upos-sz-mirrorhwov.bilivideo.com",
    "hk_bcache" to "cn-hk-eq-bcache-01.bilivideo.com",
)

internal val cdnLabels = mapOf(
    "baseUrl" to "基础URL（不推荐）",
    "backupUrl" to "备用URL",
    "ali" to "ali（阿里云）",
    "alib" to "alib（阿里云）",
    "alio1" to "alio1（阿里云）",
    "cos" to "cos（腾讯云）",
    "cosb" to "cosb（腾讯云，VOD加速类型）",
    "coso1" to "coso1（腾讯云）",
    "hw" to "hw（华为云，融合CDN）",
    "hwb" to "hwb（华为云，融合CDN）",
    "hwo1" to "hwo1（华为云，融合CDN）",
    "hw_08c" to "08c（华为云，融合CDN）",
    "hw_08h" to "08h（华为云，融合CDN）",
    "hw_08ct" to "08ct（华为云，融合CDN）",
    "tf_hw" to "tf_hw（华为云）",
    "tf_tx" to "tf_tx（腾讯云）",
    "akamai" to "akamai（Akamai海外）",
    "aliov" to "aliov（阿里云海外）",
    "cosov" to "cosov（腾讯云海外）",
    "hwov" to "hwov（华为云海外）",
    "hk_bcache" to "hk_bcache（Bilibili海外）",
)

private val hwDecoders = listOf(
    "no\n启用软解",
    "auto\n启用任意可用解码器",
    "auto-safe\n启用最佳解码器",
    "auto-copy\n启用带拷贝功能的最佳解码器",
    "d3d12va\nDirectX 12 (Windows10 及以上)",
    "d3d12va-copy\nDirectX 12 (Windows10 及以上) (非直通)",
    "d3d11va\nDirectX 11 (Windows8 及以上)",
    "d3d11va-copy\nDirectX 11 (Windows8 及以上) (非直通)",
    "dxva2\nDXVA2 (Windows7 及以上)",
    "dxva2-copy\nDXVA2 (Windows7 及以上) (非直通)",
    "videotoolbox\nVideoToolbox (macOS / iOS)",
    "videotoolbox-copy\nVideoToolbox (macOS / iOS) (非直通)",
    "vaapi\nVAAPI (Linux)",
    "vaapi-copy\nVAAPI (Linux) (非直通)",
    "nvdec\nNVDEC (NVIDIA独占)",
    "nvdec-copy\nNVDEC (NVIDIA独占) (非直通)",
    "drm\nDRM (Linux)",
    "drm-copy\nDRM (Linux) (非直通)",
    "vulkan\nVulkan (全平台) (实验性)",
    "vulkan-copy\nVulkan (全平台) (实验性) (非直通)",
    "vdpau\nVDPAU (Linux)",
    "vdpau-copy\nVDPAU (Linux) (非直通)",
    "mediacodec\nMediaCodec (Android)",
    "mediacodec-copy\nMediaCodec (Android) (非直通)",
    "cuda\nCUDA (NVIDIA独占) (过时)",
    "cuda-copy\nCUDA (NVIDIA独占) (过时) (非直通)",
    "crystalhd\nCrystalHD (全平台) (过时)",
    "rkmpp\nRockchip MPP (仅部分Rockchip芯片)",
    "amf\nAMF (AMD独占)",
    "amf-copy\nAMF (AMD独占) (非直通)",
    "qsv\nQuick Sync Video (Intel独占)",
    "qsv-copy\nQuick Sync Video (Intel独占) (非直通)",
)

internal fun multiChoiceValues(key: String): List<SettingChoice> = when (key) {
    "mineTabs" -> listOf("我的收藏", "观看记录", "稍后再看", "我的订阅")
        .mapIndexed { index, label -> SettingChoice(JsonPrimitive(index), label) }
    "msgUnReadTypeV2" -> listOf("私信", "回复我的", "@我", "收到的赞", "系统通知")
        .mapIndexed { index, label -> SettingChoice(JsonPrimitive(index), label) }
    "preferCodecs", "preferCodecsCellular" -> listOf("DVH1", "AV1", "HEVC", "AVC")
        .map { SettingChoice(JsonPrimitive(it), it) }
    "audioOutput" -> listOf("opensles" to "OpenSL ES", "aaudio" to "AAudio", "audiotrack" to "AudioTrack")
        .map { (value, label) -> SettingChoice(JsonPrimitive(value), label) }
    "hardwareDecoding" -> hwDecoders.map { label ->
        SettingChoice(JsonPrimitive(label.substringBefore('\n')), label)
    }
    else -> emptyList()
}

internal fun multiChoiceLabels(key: String): List<String> = multiChoiceValues(key).map { it.label }

internal fun normalizationTitle(config: String) = when (config) {
    "0" -> "禁用"
    "1" -> "预设 dynaudnorm"
    "2" -> "预设 loudnorm"
    else -> config
}

internal fun normalizationKey(fallback: Boolean) =
    if (fallback) "fallbackNormalization" else "audioNormalization"

internal fun normalizationValues(current: String, fallback: Boolean): List<String> =
    (listOf("0", "1") + (if (fallback) emptyList() else listOf("2")) + listOf(current, "3")).distinct()

internal fun normalizationOptionTitle(config: String) =
    if (config == "3") "自定义参数" else normalizationTitle(config)

private val loudnormPattern = Regex("loudnorm=([^,]+)")

internal fun normalizationNeedsFallback(
    config: String,
    fallback: Boolean,
    customInput: Boolean = false,
): Boolean = if (customInput) !fallback && loudnormPattern.containsMatchIn(config) else config == "2"

internal fun filterSuffix(key: String, preferences: AppPreferences) = when (key) {
    "minLikeRatioForRecommend" -> "%"
    "minDurationForRcmd", "fastForBackwardDuration" -> "s"
    "sliderOffset" -> if (preferences.bool("useRelativeSlide")) "%" else "s"
    else -> ""
}

internal fun filterChoices(key: String, current: Long, suffix: String): List<SettingChoice> {
    val presets = when (key) {
        "minLikeRatioForRecommend" -> listOf(0L, 1, 2, 3, 4)
        "minDurationForRcmd" -> listOf(0L, 30, 60, 90, 120)
        "minPlayForRcmd" -> listOf(0L, 50, 100, 500, 1000)
        "fastForBackwardDuration" -> listOf(5L, 10, 15)
        "sliderOffset" -> listOf(25L, 50, 90, 100)
        else -> error(key)
    }
    return (presets + current).distinct().sorted().map {
        SettingChoice(JsonPrimitive(it), if (suffix.isEmpty()) it.toString() else "$it $suffix")
    } + SettingChoice(JsonPrimitive(-1), "自定义")
}

internal data class FavoriteFolder(val id: Long, val title: String)

internal fun parseFavoriteFolders(data: JsonObject): List<FavoriteFolder> =
    (data["list"] as? JsonArray)?.mapNotNull { item ->
        val folder = item as? JsonObject ?: return@mapNotNull null
        val id = (folder["id"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 } ?: return@mapNotNull null
        val title = (folder["title"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        FavoriteFolder(id, title)
    }.orEmpty()

internal fun springSuffix(physical: Boolean, index: Int): String =
    if (!physical && index == 0) "s" else ""

internal fun springValue(fields: List<String>): JsonArray {
    val parsed = fields.map(String::toDouble)
    require(parsed.size == 3 && parsed.all(Double::isFinite)) { "弹簧参数格式错误" }
    require(parsed[0] > 0.0 && parsed[1] > 0.0 && parsed[2] >= 0.0) {
        "弹簧参数必须满足 mass > 0、stiffness > 0、damping >= 0"
    }
    return JsonArray(parsed.map { JsonPrimitive(it) })
}
