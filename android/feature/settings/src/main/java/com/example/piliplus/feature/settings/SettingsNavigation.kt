package com.example.piliplus.feature.settings

import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.SettingCategory
import com.example.piliplus.core.data.SettingDescriptor
import com.example.piliplus.core.data.SettingsCatalog
import kotlin.math.ceil

internal const val ABOUT_ROUTE = "about"
internal const val SETTINGS_SEARCH_ROUTE = "settingsSearch"
internal const val SETTINGS_LEFT_FRACTION = 0.4f
internal const val COLOR_ROUTE = "colorSetting"
internal const val FONT_ROUTE = "fontSetting"
internal const val DISPLAY_ROUTE = "displayModeSetting"
internal const val SPEED_ROUTE = "playSpeedSet"
internal const val QUICK_FAV_ROUTE = "quickFavSetting"
internal const val DYNAMIC_PERIOD_ROUTE = "dynamicPeriodSetting"
internal const val PROXY_ROUTE = "systemProxySetting"

internal fun settingsDetailRoute(route: String?): String? =
    route?.removePrefix("/")?.takeIf { it == COLOR_ROUTE || it == FONT_ROUTE || it == DISPLAY_ROUTE || it == SPEED_ROUTE }

internal fun settingsDialogRoute(route: String?): String? =
    route?.removePrefix("/")?.takeIf {
        it == QUICK_FAV_ROUTE || it == DYNAMIC_PERIOD_ROUTE || it == PROXY_ROUTE
    }

internal fun settingsRootItems(loggedIn: Boolean): List<SettingCategory> = buildList {
    addAll(SettingsCatalog.categories)
    add(SettingCategory("switchAccount", "切换账号"))
    if (loggedIn) add(SettingCategory("logout", "退出登录"))
    add(SettingCategory(ABOUT_ROUTE, "关于"))
}

/** Only the root splits; a page opened in portrait remains a separate page after rotation. */
internal data class SettingsNavigationState(
    val selectedCategory: String = "privacySetting",
    val page: String? = null,
    val detail: String? = null,
) {
    fun isSplit(isPortrait: Boolean): Boolean = !isPortrait && page == null && detail == null

    fun title(isPortrait: Boolean): String = when {
        page == SETTINGS_SEARCH_ROUTE -> "搜索设置"
        page != null -> SettingsCatalog.title(page)
        isPortrait -> "设置"
        else -> SettingsCatalog.title(selectedCategory)
    }

    fun open(route: String, isPortrait: Boolean): SettingsNavigationState {
        settingsDetailRoute(route)?.let { return copy(detail = it) }
        require(route == ABOUT_ROUTE || SettingsCatalog.categories.any { it.route == route })
        return if (isPortrait) copy(page = route) else copy(selectedCategory = route)
    }

    fun search(): SettingsNavigationState = copy(page = SETTINGS_SEARCH_ROUTE)
    fun back(): SettingsNavigationState = if (detail != null) copy(detail = null) else copy(page = null)
}

/** Configuration and the switch have separate actions, as in Flutter's SplitModel. */
internal data class SplitModel(val descriptor: SettingDescriptor) {
    fun configurationRoute(enabled: Boolean): String? = descriptor.route?.takeIf { enabled }
}

internal val settingsSearchOrder = listOf(
    "extraSetting", "dmSetting", "replySetting", "dynSetting", "privacySetting",
    "recommendSetting", "videoSetting", "playSetting", "styleSetting",
)

internal fun settingsSearchColumnCount(width: Float, smallCardWidth: Double): Int {
    val cardWidth = smallCardWidth.takeIf { it.isFinite() && it > 0 } ?: 240.0
    return ceil(width / (cardWidth * 2)).toInt().coerceAtLeast(1)
}

internal fun searchSettings(
    catalog: List<SettingDescriptor>,
    query: String,
    preferences: AppPreferences,
    device: SettingsDevice = SettingsDevice(),
): List<SettingDescriptor> {
    if (query.isEmpty()) return emptyList()
    return settingsSearchOrder.flatMap { SettingsCatalog.categoryItems(catalog, it) }.filter {
        val subtitle = if (it.model == "PopupModel") null
            else settingSubtitle(it, preferences, settingValue(it, preferences, device), device)
        (it.key != "autoPiP" || device.pip) &&
            (it.label.contains(query, ignoreCase = true) || subtitle?.contains(query, ignoreCase = true) == true)
    }
}
