package com.example.piliplus

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * ActivityScenario tracks lifecycle events by its original launch intent. Keep that fixture
 * equal to the real VIEW intent while exercising an additional onNewIntent delivery.
 */
@RunWith(AndroidJUnit4::class)
class LiveDirectoryNavigationTest {
    private val compose = createEmptyComposeRule()
    private val activityRule = ActivityScenarioRule<MainActivity>(liveDirectoryIntent())

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(compose).around(activityRule)

    @Test
    fun liveDirectoryDeepLinkRecreationBackRestoresDynamicsTab() {
        awaitLiveDirectoryNotice()
        pressBack()
        awaitRootNavigation()
        compose.onNodeWithTag("nav-dynamics").performClick()
        compose.onNodeWithTag("nav-dynamics").assertIsSelected()

        val scenario = activityRule.scenario
        val originalActivity = scenario.activity()
        scenario.onActivity { activity ->
            activity.startActivity(liveDirectoryIntent().addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        awaitLiveDirectoryNotice()
        scenario.onActivity { activity ->
            assertSame(originalActivity, activity)
            assertEquals(LIVE_DIRECTORY_URI, activity.intent.data)
        }

        scenario.recreate()

        awaitLiveDirectoryNotice()
        scenario.onActivity { activity ->
            assertNotSame(originalActivity, activity)
            assertEquals(LIVE_DIRECTORY_URI, activity.intent.data)
        }
        pressBack()

        awaitRootNavigation()
        compose.onNodeWithTag("nav-dynamics").assertIsSelected()
        compose.onNodeWithText(LIVE_DIRECTORY_REASON).assertDoesNotExist()
    }

    private fun awaitLiveDirectoryNotice() {
        compose.waitUntil(timeoutMillis = TIMEOUT_MS) {
            compose.onAllNodesWithText(LIVE_DIRECTORY_REASON)
                .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText(LIVE_DIRECTORY_REASON).assertIsDisplayed()
        compose.onNodeWithTag(ROOT_NAVIGATION).assertDoesNotExist()
    }

    private fun awaitRootNavigation() {
        compose.waitUntil(timeoutMillis = TIMEOUT_MS) {
            compose.onAllNodesWithTag(ROOT_NAVIGATION)
                .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithTag(ROOT_NAVIGATION).assertIsDisplayed()
    }

    private fun ActivityScenario<MainActivity>.activity(): MainActivity {
        var result: MainActivity? = null
        onActivity { result = it }
        return checkNotNull(result)
    }

    private companion object {
        const val ROOT_NAVIGATION = "root-navigation"
        const val LIVE_DIRECTORY_REASON = "直播目录尚未完成迁移"
        const val TIMEOUT_MS = 10_000L
        val LIVE_DIRECTORY_URI: Uri = Uri.parse("bilibili://livearea")

        fun liveDirectoryIntent(): Intent {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            return Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(LIVE_DIRECTORY_URI)
                .setPackage(context.packageName)
                .addCategory(Intent.CATEGORY_BROWSABLE)
        }
    }
}
