package com.example.piliplus

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.DanmakuRule
import com.example.piliplus.core.data.DanmakuRuleType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DanmakuRulesNavigationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val compose = createEmptyComposeRule()
    private fun toolsIntent() = Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_VIEW).setData(Uri.parse("piliplus://tools"))
    private val activityRule = ActivityScenarioRule<MainActivity>(toolsIntent())
    @get:Rule val rules: RuleChain = RuleChain.outerRule(compose).around(activityRule)

    @Test fun guestRulesAreSavedOnlyWhenTheEntryIsPoppedByBackOrTheToolbar() {
        awaitTools()
        val settings = checkNotNull((context.applicationContext as PiliPlusApplication).graph.value).settings
        val original = settings.videoDanmakuRules.value
        val prior = listOf(DanmakuRule("local", DanmakuRuleType.WORD, "previous"))
        fun save(value: List<DanmakuRule>) = runBlocking {
            settings.editVideoDanmakuRules(settings.videoDanmakuRulesGeneration) { value }
        }
        try {
            save(prior)
            openManager()
            assertEquals(prior, settings.videoDanmakuRules.value)
            activityRule.scenario.recreate()
            awaitManager()
            assertEquals(prior, settings.videoDanmakuRules.value)

            activityRule.scenario.onActivity { it.startActivity(toolsIntent().addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
            awaitTools()
            assertEquals(prior, settings.videoDanmakuRules.value)
            pressBack()
            awaitManager()
            assertEquals(prior, settings.videoDanmakuRules.value)
            pressBack()
            awaitTools()
            compose.waitUntil(10_000) { settings.videoDanmakuRules.value.isEmpty() }

            save(prior)
            openManager()
            assertEquals(prior, settings.videoDanmakuRules.value)
            compose.onNodeWithContentDescription("返回").performClick()
            awaitTools()
            compose.waitUntil(10_000) { settings.videoDanmakuRules.value.isEmpty() }
        } finally {
            save(original)
        }
    }

    private fun openManager() {
        compose.onNodeWithText("弹幕屏蔽").performScrollTo().performClick()
        awaitManager()
    }

    private fun awaitManager() {
        awaitText("关键词(0)")
        compose.onNodeWithTag("page-frame-title").assertTextEquals("弹幕屏蔽")
        compose.onNodeWithText("previous").assertDoesNotExist()
    }

    private fun awaitTools() {
        awaitText("视频链接、BV 或 AV 号")
        compose.onNodeWithTag("page-frame-title").assertTextEquals("工具")
    }

    private fun awaitText(text: String) {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText(text).assertIsDisplayed()
    }
}
