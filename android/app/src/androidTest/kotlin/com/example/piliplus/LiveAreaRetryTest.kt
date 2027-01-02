package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.feature.browse.BrowseHomeTab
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

class LiveAreaRetryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun failedAreaAndTagReplaceRoomsAndOnlyRetryRefreshesTheTop() = runBlocking {
        val feed = CopyOnWriteArrayList<Query>()
        val rooms = CopyOnWriteArrayList<Query>()
        val initial = Query("1")
        val top = Query("1", module = "1")
        val area = Query("1", module = "0", area = "86", parent = "2")
        val tag = area.copy(sort = "online")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            val query = Query(url.queryParameter("page"), url.queryParameter("module_select"),
                url.queryParameter("area_id"), url.queryParameter("parent_area_id"), url.queryParameter("sort_type"))
            val body = when (url.toString().substringBefore('?')) {
                BiliEndpoints.liveFeedIndex -> {
                    feed += query
                    val label = if (query == top) "分区B更新" else "分区B"
                    """{"code":0,"data":{"has_more":0,"card_list":[
                        {"card_type":"area_entrance_v3","card_data":{"area_entrance_v3":{"list":[
                            {"title":"$label","area_v2_id":86,"area_v2_parent_id":2}]}}},
                        {"card_type":"small_card_v1","card_data":{"small_card_v1":{"roomid":11,"title":"推荐房间"}}}
                    ]}}"""
                }
                BiliEndpoints.liveSecondList -> {
                    rooms += query
                    when (rooms.size) {
                        1 -> """{"code":-500,"message":"分区加载失败"}"""
                        2 -> """{"code":0,"data":{"count":1,"list":[{"roomid":22,"title":"B区房间"}],
                            "new_tags":[{"name":"默认","sort_type":"default"},{"name":"人气","sort_type":"online"}]}}"""
                        else -> """{"code":-500,"message":"标签加载失败"}"""
                    }
                }
                else -> """{"code":0,"data":{}}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(0))),
                "tabBarSort" to JsonArray(listOf(JsonPrimitive(BrowseHomeTab.LIVE.ordinal))),
            ))
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, null) {} }
                }
                awaitText("推荐房间")
                assertEquals(listOf(initial), feed.toList())
                assertEquals(emptyList<Query>(), rooms.toList())
                val areaButton = compose.onNode(hasText("分区B") and hasClickAction())
                areaButton.assertIsDisplayed().performClick()
                awaitText("分区加载失败")
                areaButton.assertIsDisplayed()
                compose.onNodeWithText("推荐房间").assertDoesNotExist()
                assertEquals(listOf(initial), feed.toList())
                assertEquals(listOf(area), rooms.toList())

                compose.onNodeWithText("点击重试").assertIsDisplayed().performClick()
                // The top and room requests can finish in either order.
                awaitText("B区房间")
                awaitText("分区B更新")
                compose.onNodeWithText("推荐房间").assertDoesNotExist()
                compose.onNodeWithText("点击重试").assertDoesNotExist()
                assertEquals(listOf(initial, top), feed.toList())
                assertEquals(listOf(area, area), rooms.toList())

                compose.onNodeWithText("人气").assertIsDisplayed().performClick()
                awaitText("标签加载失败")
                compose.onNodeWithText("分区B更新").assertIsDisplayed()
                compose.onNodeWithText("点击重试").assertIsDisplayed()
                compose.onNodeWithText("B区房间").assertDoesNotExist()
                compose.onNodeWithText("人气").assertDoesNotExist()
                assertEquals(listOf(initial, top), feed.toList())
                assertEquals(listOf(area, area, tag), rooms.toList())
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun awaitText(text: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    private data class Query(
        val page: String?, val module: String? = null, val area: String? = null,
        val parent: String? = null, val sort: String? = null,
    )
}
