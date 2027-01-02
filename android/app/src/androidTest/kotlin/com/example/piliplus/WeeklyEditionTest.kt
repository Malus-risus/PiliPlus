package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.espresso.Espresso.pressBack
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WeeklyEditionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun weeklyPickerIgnoresDisabledRowsAndRetriesTheSelectedEdition() = withWeekly { requests ->
        val initial = listOf(BiliEndpoints.popularSeriesList to null, BiliEndpoints.popularSeriesOne to "31")
        val switch = BiliEndpoints.popularSeriesOne to "30"
        awaitText(VIDEO_31)
        compose.onNodeWithText("每周必看 31").assertIsDisplayed()
        compose.onNodeWithText(REMINDER).assertIsDisplayed()
        compose.onNodeWithText("已经到底了").assertDoesNotExist()
        assertEquals(initial, requests.toList())
        listOf(NAME_31, NO_NUMBER, NAME_30).forEach { compose.onNodeWithText(it).assertDoesNotExist() }

        compose.onNode(hasText(LABEL_31) and hasClickAction()).assertIsDisplayed().performClick()
        val choose30 = dialogRow(NAME_30)
        choose30.assertIsDisplayed().assertIsEnabled()
        for (name in listOf(NAME_31, NO_NUMBER)) {
            val row = dialogRow(name)
            row.assertIsDisplayed().assertIsNotEnabled().performTouchInput { click() }
            row.assertIsDisplayed()
            choose30.assertIsDisplayed()
            assertEquals(initial, requests.toList())
        }

        choose30.performClick()
        awaitText(EDITION_ERROR)
        compose.onNode(isDialog()).assertDoesNotExist()
        assertEquals(initial + switch, requests.toList())

        compose.onNodeWithText("重试").assertIsDisplayed().performClick()
        awaitText(VIDEO_30)
        compose.onNodeWithText("每周必看 30").assertIsDisplayed()
        compose.onNodeWithText(VIDEO_31).assertDoesNotExist()
        compose.onNodeWithText(EDITION_ERROR).assertDoesNotExist()
        compose.onNode(hasText(LABEL_30) and hasClickAction()).assertIsDisplayed().performClick()
        dialogRow(NAME_30).assertIsDisplayed().assertIsNotEnabled()
        dialogRow(NAME_31).assertIsDisplayed().assertIsEnabled()
        pressBack()
        awaitText(VIDEO_30)
        pressBack()
        awaitText("每周必看")
        assertEquals(initial + listOf(switch, switch), requests.toList())
    }

    @Test fun weeklyConfigNullLeavesVideosVisibleWithoutAnEditionPicker() = withWeekly(hasConfig = false) { requests ->
        awaitText(VIDEO_31)
        compose.onNodeWithText("每周必看").assertIsDisplayed()
        listOf(LABEL_31, NAME_31, NO_NUMBER, NAME_30).forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNode(hasClickAction() and (hasText("每周必看") or hasText(REMINDER))).assertDoesNotExist()
        compose.onNode(isDialog()).assertDoesNotExist()
        assertEquals(listOf(BiliEndpoints.popularSeriesList to null, BiliEndpoints.popularSeriesOne to "31"),
            requests.toList())
    }

    private fun dialogRow(name: String) = compose.onNode(hasText(name) and hasAnyAncestor(isDialog()))

    private fun awaitText(text: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    private fun withWeekly(
        hasConfig: Boolean = true,
        checkPage: (List<Pair<String, String?>>) -> Unit,
    ) = runBlocking {
        val requests = CopyOnWriteArrayList<Pair<String, String?>>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val key = request.url.encodedPath to request.url.queryParameter("number")
            val body = if (key.first !in WEEKLY_PATHS) {
                when (key.first) {
                    BiliEndpoints.userInfo -> WBI_KEYS
                    BiliEndpoints.hotList -> """{"code":0,"data":{"list":[]}}"""
                    else -> """{"code":0,"data":{}}"""
                }
            } else {
                requests += key
                when (key) {
                    BiliEndpoints.popularSeriesList to null ->
                        """{"code":0,"data":{"list":[{"number":31,"name":"$NAME_31"},{"name":"$NO_NUMBER"},{"number":30,"name":"$NAME_30"}]}}"""
                    BiliEndpoints.popularSeriesOne to "31" ->
                        edition(31, VIDEO_31, if (hasConfig) config(31, LABEL_31) else "null")
                    BiliEndpoints.popularSeriesOne to "30" -> if (requests.count { it == key } == 1) {
                        """{"code":-500,"message":"$EDITION_ERROR"}"""
                    } else {
                        edition(30, VIDEO_30, config(30, LABEL_30))
                    }
                    else -> """{"code":-400,"message":"未配置的测试请求"}"""
                }
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(0))),
                "tabBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "showHotRcmd" to JsonPrimitive(true),
            ))
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, null) {} }
                }
                awaitText("每周必看")
                compose.onNode(hasText("每周必看") and hasClickAction()).performClick()
                checkPage(requests)
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun config(number: Int, label: String) =
        """{"number":$number,"name":"每周必看 $number","label":"$label","media_id":${number * 100}}"""

    private fun edition(number: Int, title: String, config: String) =
        """{"code":0,"data":{"config":$config,"reminder":"$REMINDER","list":[{"aid":$number,"title":"$title","owner":{},"stat":{}}]}}"""

    private companion object {
        val WEEKLY_PATHS = setOf(BiliEndpoints.popularSeriesList, BiliEndpoints.popularSeriesOne)
        const val LABEL_31 = "第31期精选"
        const val LABEL_30 = "第30期精选"
        const val NAME_31 = "第31期目录"
        const val NAME_30 = "第30期目录"
        const val NO_NUMBER = "未编号期"
        const val VIDEO_31 = "第31期示例视频"
        const val VIDEO_30 = "第30期示例视频"
        const val REMINDER = "每周五更新"
        const val EDITION_ERROR = "第30期加载失败"
        const val WBI_KEYS = """{"code":0,"data":{"wbi_img":{"img_url":"https://example.invalid/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://example.invalid/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
    }
}
