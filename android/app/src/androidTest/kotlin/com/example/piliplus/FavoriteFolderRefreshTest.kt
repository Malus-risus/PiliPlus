package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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

class FavoriteFolderRefreshTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun failedPullRefreshKeepsFolderAndRetriesWithoutSelectingTheOldVideo() = runBlocking {
        val pages = CopyOnWriteArrayList<String>()
        val unexpected = CopyOnWriteArrayList<String>()
        val releaseRefresh = CountDownLatch(1)
        fun folder(id: Int, title: String) = """{"code":0,"data":{
            "info":{"id":7,"mid":100,"attr":2,"title":"回归收藏夹","media_count":1},
            "medias":[{"id":$id,"type":2,"title":"$title"}],"has_more":false}}"""
        val client = OkHttpClient.Builder().readTimeout(65, TimeUnit.SECONDS).addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            val body = when (val call = "${request.method} ${url.encodedPath}") {
                "GET ${BiliEndpoints.favResourceList}" -> {
                    if (request.tag(NetworkSession::class.java)?.accessKey != "fixture-main") {
                        unexpected += "Wrong folder session"
                        throw IOException("Wrong folder session")
                    }
                    pages += listOf("media_id", "pn", "ps", "order").joinToString(":") { url.queryParameter(it).orEmpty() }
                    when (pages.size) {
                        1 -> folder(11, "视频X")
                        2 -> {
                            if (!releaseRefresh.await(60, TimeUnit.SECONDS)) throw IOException("Refresh gate timed out")
                            """{"code":-500,"message":"收藏夹刷新失败"}"""
                        }
                        3 -> folder(22, "视频Y")
                        else -> throw IOException("Unexpected folder request ${pages.size}")
                    }
                }
                "GET ${BiliEndpoints.userInfo}" -> """{"code":0,"data":{"isLogin":true,"mid":100,"uname":"测试"}}"""
                "GET ${BiliEndpoints.userStatOwner}" -> """{"code":0,"data":{"dynamic_count":0}}"""
                else -> {
                    unexpected += call
                    throw IOException("Unexpected request: $call")
                }
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("Fixture")
                .body(body.toResponseBody()).build()
        }.build()
        val firstPage = "7:1:20:mtime"
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()),
            ))
            graph.sessions.importAccounts("""{"100":{"type":[0],"accessKey":"fixture-main",
                "cookies":{"SESSDATA":"fixture-main","bili_jct":"fixture-csrf","DedeUserID":"100"}}}""")
            val incoming = mutableStateOf<AppRoute?>(AppRoute("favoriteFolder", mapOf("mediaId" to "7")))
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                awaitText("视频X")
                compose.onNodeWithText("回归收藏夹").assertIsDisplayed()
                assertEquals(listOf(firstPage), pages.toList())
                compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("视频X")))
                    .performTouchInput { swipeDown() }
                compose.waitUntil("folder refresh started", 10_000) { pages.size >= 2 }
                compose.onNodeWithContentDescription("更多").assertIsNotEnabled()
                compose.onNodeWithText("视频X").assertIsDisplayed().performTouchInput { longClick() }
                assertNoSelection()
                releaseRefresh.countDown()

                awaitText("收藏夹刷新失败")
                compose.onNodeWithText("回归收藏夹").assertIsDisplayed()
                compose.onNodeWithText("视频X").assertDoesNotExist()
                assertNoSelection()
                assertEquals(listOf(firstPage, firstPage), pages.toList())
                compose.onNodeWithText("点击重试").performScrollTo().assertIsDisplayed().performClick()

                awaitText("视频Y")
                compose.onNodeWithText("回归收藏夹").assertIsDisplayed()
                compose.onNodeWithText("视频X").assertDoesNotExist()
                compose.onNodeWithText("收藏夹刷新失败").assertDoesNotExist()
                compose.onNodeWithText("点击重试").assertDoesNotExist()
                assertNoSelection()
                compose.onNodeWithText("视频Y").assertIsDisplayed().performTouchInput { longClick() }
                compose.onNodeWithText("已选: 1").assertIsDisplayed()
                compose.onNodeWithText("视频Y").assertIsSelected()
                compose.onNodeWithContentDescription("取消").performClick()
                assertNoSelection()
                compose.onNodeWithText("视频Y").assertIsDisplayed()
                compose.onNodeWithContentDescription("返回").performClick()
                compose.onNodeWithTag("mine-identity").assertIsDisplayed()
                compose.onNodeWithText("回归收藏夹").assertDoesNotExist()
            } finally {
                releaseRefresh.countDown()
                compose.activityRule.scenario.close()
            }
        }
        assertEquals(listOf(firstPage, firstPage, firstPage), pages.toList())
        assertEquals(emptyList<String>(), unexpected.toList())
    }

    private fun awaitText(text: String) = compose.waitUntil(text, 10_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun assertNoSelection() {
        compose.onNodeWithText("已选:", substring = true).assertDoesNotExist()
        compose.onNode((hasText("视频X") or hasText("视频Y")) and isSelected()).assertDoesNotExist()
    }
}
