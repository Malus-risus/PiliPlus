package com.example.piliplus

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchLinkNavigationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val compose = createEmptyComposeRule()
    private val activityRule = ActivityScenarioRule<MainActivity>(searchIntent())

    @get:Rule val rules: RuleChain = RuleChain.outerRule(compose).around(activityRule)

    @Test fun repeatedViewLinksSurviveRecreationAndEachAddExactlyOneResult() {
        val resolved = context.packageManager.resolveActivity(searchIntent(), PackageManager.MATCH_DEFAULT_ONLY)
        assertEquals(MainActivity::class.java.name, resolved?.activityInfo?.name)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, resolved?.activityInfo?.launchMode)
        awaitResults()

        val scenario = activityRule.scenario
        val arrivals = CountDownLatch(2)
        lateinit var original: MainActivity
        scenario.onActivity { activity ->
            original = activity
            activity.addOnNewIntentListener { if (it.data == searchIntent().data) arrivals.countDown() }
        }
        // Hold the next Compose frame so both OS deliveries precede consumption.
        compose.mainClock.autoAdvance = false
        try {
            repeat(2) { context.startActivity(searchIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            assertTrue("Both links must reach the original Activity", arrivals.await(15, TimeUnit.SECONDS))
            scenario.recreate()
        } finally {
            compose.mainClock.autoAdvance = true
        }
        scenario.onActivity { assertNotSame(original, it) }
        awaitResults()
        repeat(2) {
            pressBack()
            awaitResults()
        }
        pressBack()
        compose.onNodeWithTag("root-navigation").assertIsDisplayed()
        compose.onNodeWithText(KEYWORD).assertDoesNotExist()
    }

    private fun searchIntent() = Intent(Intent.ACTION_VIEW, Uri.parse("https://search.bilibili.com/all?keyword=$KEYWORD"))
        .setPackage(context.packageName)
        .addCategory(Intent.CATEGORY_BROWSABLE)

    private fun awaitResults() {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText(KEYWORD).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText(KEYWORD).assertIsDisplayed()
        compose.onNodeWithTag("root-navigation").assertDoesNotExist()
    }

    private companion object {
        const val KEYWORD = "PiliPlusLinkDelivery42"
    }
}
