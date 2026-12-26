package com.example.piliplus.core.data

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

enum class ThemeMode { LIGHT, DARK, SYSTEM }
@Serializable
enum class PreferenceBox { SETTING, VIDEO }

/** Keys and enum ordinals deliberately match lib/utils/storage_key.dart. */
data class AppPreferences(
    val setting: JsonObject = JsonObject(emptyMap()),
    val video: JsonObject = JsonObject(emptyMap()),
    internal val replyFilterCaseSensitive: Boolean = false,
) {
    fun value(key: String, box: PreferenceBox = PreferenceBox.SETTING): JsonElement? =
        (if (box == PreferenceBox.SETTING) setting else video)[key]

    fun bool(key: String, default: Boolean = false, box: PreferenceBox = PreferenceBox.SETTING): Boolean =
        (value(key, box) as? JsonPrimitive)?.booleanOrNull ?: default

    fun int(key: String, default: Int = 0, box: PreferenceBox = PreferenceBox.SETTING): Int =
        (value(key, box) as? JsonPrimitive)?.intOrNull ?: default

    fun long(key: String, default: Long = 0, box: PreferenceBox = PreferenceBox.SETTING): Long =
        (value(key, box) as? JsonPrimitive)?.longOrNull ?: default

    fun double(key: String, default: Double = 0.0, box: PreferenceBox = PreferenceBox.SETTING): Double =
        (value(key, box) as? JsonPrimitive)?.doubleOrNull?.takeIf(Double::isFinite) ?: default

    fun string(key: String, default: String = "", box: PreferenceBox = PreferenceBox.SETTING): String =
        (value(key, box) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: default

    fun indexList(key: String, count: Int): List<Int>? = (value(key) as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { item -> !item.isString }?.intOrNull }
        ?.filter { it in 0 until count }?.distinct()

    val navigationTabs: List<Int> get() = indexList("navBarSort", 3)?.takeIf { it.isNotEmpty() } ?: listOf(0, 1, 2)
    val homeTabs: List<Int> get() = indexList("tabBarSort", 6) ?: listOf(0, 1, 2, 3, 4, 5)
    val mineTabs: List<Int> get() = indexList("mineTabs", 4) ?: listOf(0)
    val hideSearchBar: Boolean get() = bool("hideSearchBar", true)
    val hideTabBar: Boolean get() = bool("hideTabBar", true)
    val barHideType: Int get() = int("barHideType", 1).takeIf { it in 0..1 } ?: 1
    val useSideBar: Boolean get() = bool("useSideBar")
    val hideSideBarLabel: Boolean get() = bool("hideSideBarLabel")
    val optTabletNav: Boolean get() = bool("optTabletNav", true)
    val enableMYBar: Boolean get() = bool("enableMYBar", true)
    val floatingNavBar: Boolean get() = bool("floatingNavBar")
    val directExitOnBack: Boolean get() = bool("directExitOnBack")
    val enableSearchWord: Boolean get() = bool("enableSearchWord")
    val feedBackEnable: Boolean get() = bool("feedBackEnable")
    val dynamicBadgeMode: Int get() = int("dynamicBadgeMode", 2).takeIf { it in 0..2 } ?: 2
    val msgBadgeMode: Int get() = int("msgBadgeMode", 2).takeIf { it in 0..2 } ?: 2

    val themeMode: ThemeMode get() = ThemeMode.entries.getOrElse(int("themeMode", 2)) { ThemeMode.SYSTEM }
    val dynamicColor: Boolean get() = bool("dynamicColor", true)
    val customColor: Long get() = long("customColor", 0)
    val pureBlack: Boolean get() = bool("isPureBlackTheme")
    val textScale: Float get() = double("textScale", 1.0).coerceIn(0.6, 2.5).toFloat()
    val fontWeight: Int get() {
        val legacy = int("appFontWeight", 3).let { if (it == -1) 3 else it }
        return int("appFontWeightV2", legacy).takeIf { it in 0..8 } ?: 3
    }
    val autoPlay: Boolean get() = bool("autoPlayEnable")
    val backgroundPlay: Boolean get() = bool("enableBackgroundPlay", true)
    val continuePlayInBackground: Boolean get() = bool("continuePlayInBackground")
    val autoPiP: Boolean get() = bool("autoPiP")
    val showDanmaku: Boolean get() = bool("enableShowDanmaku", true)
    val showLiveDanmaku: Boolean get() = bool("enableShowLiveDanmaku", true)
    val defaultVideoQuality: Int get() = int("defaultVideoQa", 127)
    val cellularVideoQuality: Int get() = int("defaultVideoQaCellular", 80)
    val defaultAudioQuality: Int get() = int("defaultAudioQa", 30251)
    val preferredCodecs: List<String> get() = (value("preferCodecs") as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content }
        ?.takeIf { it.isNotEmpty() } ?: listOf("AVC", "AV1")
    val playbackSpeed: Float get() = double("playSpeedDefault", 1.0, PreferenceBox.VIDEO).coerceIn(0.25, 4.0).toFloat()
    val longPressSpeed: Float get() = double("longPressSpeedDefault", 3.0, PreferenceBox.VIDEO).coerceIn(0.25, 4.0).toFloat()
    val playRepeat: Int get() = int("playRepeat", 0, PreferenceBox.VIDEO)
    val recordSearchHistory: Boolean get() = bool("recordSearchHistory", true)
    val buvid: String? get() = (value("buvid") as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
    val blackMids: Set<Long> get() = (value("blackMids") as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.longOrNull }
        ?.toSet().orEmpty()
    val saveReply: Boolean get() = bool("saveReply", true)
    val sponsorBlockEnabled: Boolean get() = bool("enableSponsorBlock")
    val sponsorBlockServer: String get() = string("blockServer", "https://bsb.prts.cc")
    val bufferSizeMb: Double get() = double("bufferSize", 4.0)
    val bufferSeconds: Double get() = double("bufferSec", 16.0)
    val danmakuOpacity: Float get() = double("danmakuOpacity", 1.0).coerceIn(0.0, 1.0).toFloat()
    val danmakuArea: Float get() = double("danmakuShowArea", 0.5).coerceIn(0.0, 1.0).toFloat()
    val danmakuFontScale: Float get() = double("danmakuFontScale", 1.0).toFloat()
    val danmakuDurationSeconds: Double get() = double("danmakuDuration", 7.0)
    val darkVideoPage: Boolean get() = bool("darkVideoPage")
    val defaultHomePage: Int get() = int("defaultHomePage", 0)
    val defaultDynamicType: Int get() = int("defaultDynamicType", 0)
    val defaultReplySort: Int get() = int("replySortType", 1).takeIf { it in 0..1 } ?: 1
    val defaultThreadSort: Int get() = int("reply2SortType").takeIf { it in 0..1 } ?: 0
    val foldDepth: Int get() = int("foldDepth")
    val banWordForRecommend: String get() = string("banWordForRecommend")
    val banWordForReply: String get() = string("banWordForReply")
    val banWordForDyn: String get() = string("banWordForDyn")
    val maxCacheSize: Long get() = long("maxCacheSize", 1L shl 30)
}
