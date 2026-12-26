package com.example.piliplus.feature.tools

import com.example.piliplus.core.data.AppPreferences
import java.security.SecureRandom
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import org.json.JSONObject

internal enum class SponsorSkipType(val label: String) {
    ALWAYS_SKIP("总是跳过"), SKIP_ONCE("跳过一次"), SKIP_MANUALLY("手动跳过"), SHOW_ONLY("仅显示"), DISABLE("禁用"),
}

internal data class SponsorCategory(val key: String, val title: String, val description: String, val color: Long)

internal val sponsorCategories: List<SponsorCategory> = listOf(
    SponsorCategory("sponsor", "赞助/恰饭", "付费推广、推荐和直接广告。不是自我推广或免费提及他们喜欢的商品/创作者/网站/产品。", 0xff00d400),
    SponsorCategory("selfpromo", "无偿/自我推广", "类似于 “赞助广告” ，但无报酬或是自我推广。包括有关商品、捐赠的部分或合作者的信息。", 0xffffff00),
    SponsorCategory("exclusive_access", "独家访问/抢先体验", "仅用于对整个视频进行标记。适用于展示UP主免费或获得补贴后使用的产品、服务或场地的视频。", 0xff008a5c),
    SponsorCategory("interaction", "三连/互动提醒", "视频中间简短提醒观众来一键三连或关注。 如果片段较长，或是有具体内容，则应分类为自我推广。", 0xffcc00ff),
    SponsorCategory("poi_highlight", "精彩时刻/重点", "大部分人都在寻找的空降时间。类似于“封面在12:34”的评论。", 0xffff1684),
    SponsorCategory("intro", "过场/开场动画", "没有实际内容的间隔片段。可以是暂停、静态帧或重复动画。不适用于包含内容的过场。", 0xff00ffff),
    SponsorCategory("outro", "鸣谢/结束画面", "致谢画面或片尾画面。不包含内容的结尾。", 0xff0202ed),
    SponsorCategory("preview", "回顾/概要", "展示此视频或同系列视频将出现的画面集锦，片段中所有内容都将在之后的正片中再次出现。", 0xff008fd6),
    SponsorCategory("padding", "填充内容/前黑/后黑", "搬运视频片头片尾的纯粹填充内容，如黑屏或无关画面，与视频主体内容无实际意义和关联。", 0xff222222),
    SponsorCategory("filler", "离题闲聊/玩笑", "仅作为填充内容或增添趣味而添加的离题片段，这些内容对理解视频的主要内容并非必需。这不包括提供背景信息或上下文的片段。这是一个非常激进的分类，适用于当你不想看'娱乐性'内容的时候。", 0xff7300ff),
    SponsorCategory("music_offtopic", "音乐:非音乐部分", "仅用于音乐视频。此分类只能用于音乐视频中未包括于其他分类的部分。", 0xffff9900),
    SponsorCategory("jumpscare", "惊吓片段", "突发大音量、跳脸、恐怖音效及意外惊吓。", 0xffe53935),
)

internal data class SponsorBlockConfig(
    val limitSeconds: Double = 0.0,
    val toast: Boolean = true,
    val track: Boolean = true,
    val skipTypes: List<SponsorSkipType> = sponsorCategories.map { SponsorSkipType.SKIP_ONCE },
    val colors: List<Long> = sponsorCategories.map { it.color },
) {
    companion object {
        fun fromPreferences(preferences: AppPreferences, defaultTrack: Boolean = true): SponsorBlockConfig {
            val modes = (preferences.value("blockSettings") as? JsonArray)?.takeIf { it.size <= sponsorCategories.size }
            val colors = (preferences.value("blockColor") as? JsonArray)?.takeIf { it.size == sponsorCategories.size }
            return SponsorBlockConfig(
                preferences.double("blockLimit").coerceAtLeast(0.0),
                preferences.bool("blockToast", true),
                preferences.bool("blockTrack", defaultTrack),
                sponsorCategories.indices.map { index ->
                    (modes?.getOrNull(index) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                        ?.let(SponsorSkipType.entries::getOrNull) ?: SponsorSkipType.SKIP_ONCE
                },
                sponsorCategories.mapIndexed { index, category ->
                    (colors?.get(index) as? JsonPrimitive)?.takeIf { it.isString }?.content
                        ?.takeIf { Regex("[0-9a-fA-F]{6}").matches(it) }?.toLongOrNull(16)
                        ?.let { it or 0xff000000L } ?: category.color
                },
            )
        }
    }
}

internal fun createSponsorUserId(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }
    .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

internal fun validSponsorUserId(value: String): Boolean = value.length >= 30 && value.all {
    it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9'
}

internal fun sponsorLimit(value: String): Double? = value.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }

internal fun sponsorUserInfo(json: JSONObject): String {
    fun count(key: String): Long {
        val value = json.get(key)
        require(value is Number && value.toDouble().isFinite() && value.toDouble() >= 0 &&
            value.toDouble() < Long.MAX_VALUE.toDouble() && value.toDouble() % 1.0 == 0.0) { "服务器返回了无效用户信息" }
        return value.toLong()
    }
    fun grouped(value: Long) = value.toString().reversed().chunked(3).joinToString(",").reversed()
    val minutes = (json.get("minutesSaved") as? Number ?: error("服务器返回了无效用户信息")).toDouble()
    require(minutes.isFinite() && minutes >= 0 && minutes < Long.MAX_VALUE.toDouble()) { "服务器返回了无效用户信息" }
    val rounded = minutes.roundToLong()
    val days = rounded / (24 * 60)
    val time = buildString {
        if (days / 365 > 0) append("${days / 365}年")
        if (days % 365 / 30 > 0) append("${days % 365 / 30}月")
        if (days % 365 % 30 > 0) append("${days % 365 % 30}天")
        if (rounded / 60 % 24 > 0) append("${rounded / 60 % 24}小时")
        if (rounded % 60 > 0) append("${rounded % 60}分钟")
    }.ifEmpty { "0分钟" }
    return "您提交了 ${grouped(count("segmentCount"))} 片段\n" +
        "您为大家节省了 ${grouped(count("viewCount"))} 片段\n($time 的生命)"
}
