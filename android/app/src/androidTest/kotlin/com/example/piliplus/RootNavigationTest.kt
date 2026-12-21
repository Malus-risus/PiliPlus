package com.example.piliplus

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Navigation remains testable when recommendation or account requests fail. */
@RunWith(AndroidJUnit4::class)
class RootNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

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
        compose.onNodeWithText("搜索设置").assertIsDisplayed()

        pressBack()

        awaitRootNavigation()
        assertSelectedTab("nav-profile")
        compose.onNodeWithTag("profile-settings").assertIsDisplayed()
    }

    @Test
    fun activityRecreationRetainsSelectedTab() {
        awaitRootNavigation()
        compose.onNodeWithTag("nav-dynamics").performClick()
        assertSelectedTab("nav-dynamics")

        compose.activityRule.scenario.recreate()

        awaitRootNavigation()
        assertSelectedTab("nav-dynamics")
    }

    @Test
    fun liveDirectoryDeepLinkRecreationBackRestoresDynamicsTab() {
        awaitRootNavigation()
        compose.onNodeWithTag("nav-dynamics").performClick()
        assertSelectedTab("nav-dynamics")

        val originalActivity = compose.activity
        val uri = Uri.parse("bilibili://livearea")
        compose.activityRule.scenario.onActivity { activity ->
            activity.startActivity(
                Intent(Intent.ACTION_VIEW, uri)
                    .setPackage(activity.packageName)
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
        awaitLiveDirectoryNotice()
        compose.activityRule.scenario.onActivity { activity ->
            assertSame(originalActivity, activity)
            assertEquals(uri, activity.intent.data)
        }

        compose.activityRule.scenario.recreate()

        awaitLiveDirectoryNotice()
        pressBack()

        awaitRootNavigation()
        assertSelectedTab("nav-dynamics")
        compose.onNodeWithText(LIVE_DIRECTORY_REASON).assertDoesNotExist()
    }

    private fun awaitLiveDirectoryNotice() {
        compose.waitUntil(timeoutMillis = TIMEOUT_MS) {
            compose.onAllNodesWithText(LIVE_DIRECTORY_REASON)
                .fetchSemanticsNodes(atLeastOneRootRequired = false)
                .isNotEmpty()
        }
        compose.onNodeWithText(LIVE_DIRECTORY_REASON).assertIsDisplayed()
        compose.onNodeWithTag(ROOT_NAVIGATION).assertDoesNotExist()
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
        const val LIVE_DIRECTORY_REASON = "直播目录尚未完成迁移"
        const val TIMEOUT_MS = 10_000L
        val TAB_TAGS = listOf(
            "nav-home",
            "nav-dynamics",
            "nav-profile",
        )
    }
}
