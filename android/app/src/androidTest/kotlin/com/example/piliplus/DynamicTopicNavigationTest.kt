package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

class DynamicTopicNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun pickerReturnsToTheSameEditedDraftAndBackReachesTheOriginalRoot() = runBlocking {
        val queries = CopyOnWriteArrayList<String?>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val response = if (request.url.newBuilder().query(null).build().toString() == BiliEndpoints.topicPubSearch) {
                queries.add(request.url.queryParameter("keywords"))
                """{"code":0,"data":{"topic_items":[{"id":7,"name":"选中的话题"}],"page_info":{"has_more":false}}}"""
            } else """{"code":-1,"message":"未配置的请求"}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(response.toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()),
            ))
            val incoming = mutableStateOf<AppRoute?>(AppRoute("dynamicEditor", mapOf(
                "text" to "原始正文", "private" to "1", "closeComments" to "1",
                "voteId" to "77", "voteTitle" to "投票",
            )))
            fun awaitText(label: String) {
                compose.waitUntil(label, 10_000) {
                    compose.onAllNodesWithText(label).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
                }
            }
            fun show(label: String) {
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
                compose.onNodeWithText(label).assertIsDisplayed()
            }
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                awaitText("原始正文")
                compose.waitUntil("正文获得焦点", 10_000) {
                    compose.onAllNodes(hasText("原始正文") and isFocused()).fetchSemanticsNodes().size == 1
                }
                compose.onNodeWithText("原始正文").performTextReplacement("修改后的正文")
                val title = "题".repeat(19) + "🙂"
                show("标题，选填20字")
                compose.onNodeWithText("标题，选填20字").performTextReplacement(title + "多")
                show(title)
                compose.onNodeWithText(title).performTextInputSelection(TextRange(1))
                compose.onNodeWithText(title).performTextInput("插")
                show(title)
                show("选择话题")
                compose.onNodeWithText("选择话题").performClick()
                awaitText("选中的话题")
                compose.onNodeWithText("选中的话题").performClick()
                awaitText(title)
                compose.onNodeWithText("搜索话题").assertDoesNotExist()
                show("选中的话题")
                show("修改后的正文")
                show("已附加投票")
                show("关闭评论")
                show("仅自己可见")
                assertEquals(listOf(""), queries.toList())
                show("选中的话题")
                compose.onNodeWithContentDescription("移除话题").performClick()
                show("选择话题")
                show("修改后的正文")
                compose.onNodeWithContentDescription("返回").performClick()
                compose.onNodeWithTag("mine-identity").assertIsDisplayed()
                compose.onNodeWithText("发布动态").assertDoesNotExist()
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }
}
