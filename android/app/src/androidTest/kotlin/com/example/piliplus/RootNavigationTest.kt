package com.example.piliplus

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.piliplus.core.data.AppPreferences
import com.example.piliplus.feature.browse.BrowseHomeTab
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Navigation remains testable when recommendation or account requests fail. */
@RunWith(AndroidJUnit4::class)
class RootNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun waterfallUsesTheHorizontalLayoutDefaultUnlessExplicitlySet() {
        val empty = AppPreferences()
        assertEquals(false, LaunchNavigation(empty, tablet = false).dynamicsWaterfallFlow)
        assertEquals(true, LaunchNavigation(empty, tablet = true).dynamicsWaterfallFlow)
        val horizontal = mapOf("horizontalScreen" to JsonPrimitive(true))
        assertEquals(true, LaunchNavigation(AppPreferences(JsonObject(horizontal)), tablet = false).dynamicsWaterfallFlow)
        val off = horizontal + ("dynamicsWaterfallFlow" to JsonPrimitive(false))
        assertEquals(false, LaunchNavigation(AppPreferences(JsonObject(off)), tablet = true).dynamicsWaterfallFlow)
    }

    @Test
    fun coldStartShowsRootNavigationWithHomeSelected() {
        awaitRootNavigation()

        assertSelectedTab("nav-home")
    }

    @Test
    fun bottomTabsSwitchAndLeaveOnlyOneSelected() {
        awaitRootNavigation()

        for (tag in TAB_TAGS.drop(1) + TAB_TAGS.first()) {
            compose.onNodeWithTag(tag).performClick()
            assertSelectedTab(tag)
        }
    }

    @Test
    fun settingsBackRestoresProfileTab() {
        awaitRootNavigation()
        compose.onNodeWithTag("nav-profile").performClick()
        assertSelectedTab("nav-profile")

        compose.onNodeWithTag("profile-settings").performClick()
        compose.waitUntil(timeoutMillis = TIMEOUT_MS) {
            compose.onAllNodesWithTag(ROOT_NAVIGATION)
                .fetchSemanticsNodes(atLeastOneRootRequired = false)
                .isEmpty()
        }
        compose.onNodeWithTag(ROOT_NAVIGATION).assertDoesNotExist()
        compose.onNodeWithText(" 搜索").assertIsDisplayed().assertHasClickAction()

        pressBack()

        awaitRootNavigation()
        assertSelectedTab("nav-profile")
        compose.onNodeWithTag("profile-settings").assertIsDisplayed()
    }

    @Test
    fun savedTabOrderDoesNotSwitchTheOpenSettingsStackOrApplyOnActivityRecreation() {
        awaitRootNavigation()
        compose.onNodeWithTag("nav-profile").performClick()
        compose.onNodeWithTag("profile-settings").performClick()
        compose.onNodeWithText(" 搜索").assertIsDisplayed()

        lateinit var graph: AppGraph
        compose.activityRule.scenario.onActivity { activity ->
            graph = checkNotNull((activity.application as PiliPlusApplication).graph.value)
        }
        val original = graph.settings.preferences.value
        val active = graph.launchNavigation
        val changes = mapOf(
            "navBarSort" to JsonArray(listOf(JsonPrimitive(2), JsonPrimitive(0))),
            "tabBarSort" to JsonArray(listOf(JsonPrimitive(2), JsonPrimitive(0))),
            "defaultHomePage" to JsonPrimitive(2),
            "dynamicsWaterfallFlow" to JsonPrimitive(!active.dynamicsWaterfallFlow),
            "smallCardWidth" to JsonPrimitive(if (active.dynamicCardWidth == 180f) 240 else 180),
        )
        try {
            val saved = runBlocking {
                changes.forEach { (key, value) -> graph.settings.set(key, value) }
                withTimeout(TIMEOUT_MS) {
                    graph.settings.preferences.first { snapshot -> changes.all { (key, value) -> snapshot.value(key) == value } }
                }
            }
            compose.onNodeWithText(" 搜索").assertIsDisplayed()
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText(" 搜索").assertIsDisplayed()
            pressBack()
            awaitRootNavigation()
            assertSelectedTab("nav-profile")
            assertEquals(listOf(0, 1, 2), active.rootIds)
            assertEquals(BrowseHomeTab.entries, active.homeTabs)

            assertEquals(active, graph.launchNavigation)
            val nextLaunch = LaunchNavigation(saved, tablet = false)
            assertEquals(!active.dynamicsWaterfallFlow, nextLaunch.dynamicsWaterfallFlow)
            assertEquals(if (active.dynamicCardWidth == 180f) 240f else 180f, nextLaunch.dynamicCardWidth, 0f)
            assertEquals(listOf(2, 0), nextLaunch.rootIds)
            assertEquals(listOf(BrowseHomeTab.HOT, BrowseHomeTab.LIVE), nextLaunch.homeTabs)
            assertEquals(2, nextLaunch.initialRootId)
        } finally {
            runBlocking {
                changes.keys.forEach { key ->
                    val value = original.value(key)
                    if (value != null) graph.settings.set(key, value) else graph.settings.reset(key)
                }
                withTimeout(TIMEOUT_MS) {
                    graph.settings.preferences.first { snapshot -> changes.keys.all { snapshot.value(it) == original.value(it) } }
                }
            }
        }
    }

    @Test
    fun activityRecreationRetainsSelectedTab() {
        awaitRootNavigation()
        compose.onNodeWithTag("nav-dynamics").performClick()
        assertSelectedTab("nav-dynamics")
        compose.onNodeWithText("投稿").performClick()
        compose.onNodeWithText("投稿").assertIsSelected()

        compose.activityRule.scenario.recreate()

        awaitRootNavigation()
        assertSelectedTab("nav-dynamics")
        compose.onNodeWithText("投稿").assertIsSelected()
    }

    private fun awaitRootNavigation() {
        compose.waitUntil(timeoutMillis = TIMEOUT_MS) {
            compose.onAllNodesWithTag(ROOT_NAVIGATION)
                .fetchSemanticsNodes(atLeastOneRootRequired = false)
                .isNotEmpty()
        }
        compose.onNodeWithTag(ROOT_NAVIGATION).assertIsDisplayed()
    }

    private fun assertSelectedTab(selected: String) {
        compose.onNodeWithTag(ROOT_NAVIGATION).assertIsDisplayed()
        TAB_TAGS.forEach { tag ->
            val tab = compose.onNodeWithTag(tag).assertIsDisplayed()
            if (tag == selected) tab.assertIsSelected() else tab.assertIsNotSelected()
        }
    }

    private companion object {
        const val ROOT_NAVIGATION = "root-navigation"
        const val TIMEOUT_MS = 10_000L
        val TAB_TAGS = listOf(
            "nav-home",
            "nav-dynamics",
            "nav-profile",
        )
    }
}
