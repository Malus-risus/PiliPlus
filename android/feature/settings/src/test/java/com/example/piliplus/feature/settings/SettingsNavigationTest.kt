package com.example.piliplus.feature.settings

import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.core.data.SettingsCatalog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsNavigationTest {
    private val categories = listOf(
        "privacySetting", "recommendSetting", "videoSetting", "playSetting", "dmSetting",
        "replySetting", "dynSetting", "styleSetting", "extraSetting", "webdavSetting",
    )

    @Test
    fun categoriesAndLoggedOutActionsMatchThePinnedOrder() {
        assertEquals(categories, SettingsCatalog.categories.map { it.route })
        val items = settingsRootItems(loggedIn = false)
        assertEquals(categories + listOf("switchAccount", "about"), items.map { it.route })
        assertEquals(listOf("切换账号", "关于"), items.takeLast(2).map { it.title })
    }

    @Test
    fun logoutIsBetweenSwitchAccountAndAboutOnlyWhenLoggedIn() {
        val items = settingsRootItems(loggedIn = true)
        assertEquals(categories + listOf("switchAccount", "logout", "about"), items.map { it.route })
        assertEquals(listOf("切换账号", "退出登录", "关于"), items.takeLast(3).map { it.title })
        assertFalse(settingsRootItems(loggedIn = false).any { it.route == "logout" })
    }

    @Test
    fun sponsorBlockReplacesOldMetadataAndIsTheSecondOtherSettingsRow() {
        val pinned = SettingsCatalog.normalize(emptyList()).single { it.key == "enableSponsorBlock" }
        val old = pinned.copy(category = "playSetting", sourceOrder = Int.MAX_VALUE, model = "NormalModel")
        val catalog = SettingsCatalog.normalize(listOf(old))
        val rows = SettingsCatalog.categoryItems(catalog, "extraSetting")
        assertEquals(listOf("enableDocProvider", "enableSponsorBlock", "pgcSkipType"), rows.take(3).map { it.key })
        assertEquals(pinned, catalog.single { it.key == "enableSponsorBlock" })
        assertEquals("SplitModel", pinned.model)
        assertEquals("sponsorBlock", pinned.route)
        assertEquals(JsonPrimitive(false), pinned.defaultValue)
        assertFalse(SettingsCatalog.categoryItems(catalog, "playSetting").any { it.key == pinned.key })
    }

    @Test
    fun sponsorBlockConfigurationTracksItsIndependentSwitch() {
        val descriptor = SettingsCatalog.normalize(emptyList()).single { it.key == "enableSponsorBlock" }
        val model = SplitModel(descriptor)
        assertNull(model.configurationRoute(AppPreferences().bool(descriptor.key)))
        for (enabled in listOf(true, false)) {
            val preferences = AppPreferences(JsonObject(mapOf(descriptor.key to JsonPrimitive(enabled))))
            assertEquals(if (enabled) "sponsorBlock" else null, model.configurationRoute(preferences.bool(descriptor.key)))
        }
    }

    @Test
    fun portraitOpensSeparatePagesAndReturnsToSettings() {
        val root = SettingsNavigationState()
        assertEquals("设置", root.title(isPortrait = true))
        assertFalse(root.isSplit(isPortrait = true))
        val page = root.open("styleSetting", isPortrait = true)
        assertEquals("styleSetting", page.page)
        assertEquals("外观设置", page.title(isPortrait = true))
        assertEquals(root, page.back())
    }

    @Test
    fun landscapeStartsAtPrivacyAndSelectsEmbeddedPages() {
        val root = SettingsNavigationState()
        assertEquals("privacySetting", root.selectedCategory)
        assertEquals("隐私设置", root.title(isPortrait = false))
        assertTrue(root.isSplit(isPortrait = false))
        assertEquals(0.4f, SETTINGS_LEFT_FRACTION, 0f)
        for (route in listOf("webdavSetting", "about")) {
            val selected = root.open(route, isPortrait = false)
            assertEquals(route, selected.selectedCategory)
            assertNull(selected.page)
            assertTrue(selected.isSplit(isPortrait = false))
            assertEquals(SettingsCatalog.title(route), selected.title(isPortrait = false))
        }
    }

    @Test
    fun rotationKeepsAnOpenedPortraitPageSeparate() {
        val page = SettingsNavigationState().open("replySetting", isPortrait = true)
        assertFalse(page.isSplit(isPortrait = false))
        assertEquals("评论设置", page.title(isPortrait = false))
    }

    @Test
    fun searchReturnsToTheSelectedRootAndRejectsUnknownCategories() {
        val root = SettingsNavigationState().open("extraSetting", isPortrait = false)
        val search = root.search()
        assertEquals("搜索设置", search.title(isPortrait = false))
        assertFalse(search.isSplit(isPortrait = false))
        assertEquals(root, search.back())
        assertThrows(IllegalArgumentException::class.java) { root.open("unknown", isPortrait = true) }
    }
}
