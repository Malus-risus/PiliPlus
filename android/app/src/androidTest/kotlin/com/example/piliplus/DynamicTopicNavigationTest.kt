package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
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
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DynamicTopicNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun awaitText(label: String) {
        compose.waitUntil(label, 10_000) {
            compose.onAllNodesWithText(label).fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
        }
    }

    private fun show(label: String) {
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
        compose.onNodeWithText(label).assertIsDisplayed()
    }

    private fun awaitRoot() {
        compose.waitUntil("返回原来的根页", 10_000) {
            compose.onAllNodesWithTag("mine-identity").fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1
        }
        compose.onNodeWithTag("mine-identity").assertIsDisplayed()
    }

    private val queries = CopyOnWriteArrayList<String?>()
    private val incoming = mutableStateOf<AppRoute?>(null)

    private fun withEditor(
        args: Map<String, String>, publish: ((String) -> String)? = null, block: suspend (AppGraph) -> Unit,
    ) = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val response = when {
                request.url.newBuilder().query(null).build().toString() == BiliEndpoints.topicPubSearch -> {
                    queries.add(request.url.queryParameter("keywords"))
                    """{"code":0,"data":{"topic_items":[{"id":7,"name":"选中的话题"}],"page_info":{"has_more":false}}}"""
                }
                request.url.encodedPath == BiliEndpoints.userInfo && publish != null ->
                    """{"code":0,"data":{"isLogin":true,"mid":42,"wbi_img":{
                        "img_url":"https://example.invalid/00000000000000000000000000000000.png",
                        "sub_url":"https://example.invalid/11111111111111111111111111111111.png"}}}"""
                publish != null && request.url.encodedPath in listOf(BiliEndpoints.createDynamic, BiliEndpoints.editDyn) ->
                    publish(request.url.encodedPath)
                else -> """{"code":-1,"message":"未配置的请求"}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(response.toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf(
                "navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()),
            ))
            if (publish != null) graph.sessions.importAccounts(account("first"))
            incoming.value = AppRoute("dynamicEditor", args)
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                block(graph)
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }

    @Test fun pickerReturnsToTheSameEditedDraftAndBackReachesTheOriginalRoot() = withEditor(
        mapOf("text" to "原始正文", "private" to "1", "closeComments" to "1",
            "voteId" to "77", "voteTitle" to "投票"),
    ) {
        val original = "原始正文 投票 "
        awaitText(original)
        compose.waitUntil("正文获得焦点", 10_000) {
            compose.onAllNodes(hasText(original) and isFocused()).fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithText(original).performTextInputSelection(TextRange(0, 4))
        compose.onNodeWithText(original).performTextInput("修改后的正文")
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
        show("修改后的正文 投票 ")
        show("已附加投票")
        show("关闭评论")
        show("仅自己可见")
        assertEquals(listOf(""), queries.toList())
        show("选中的话题")
        compose.onNodeWithContentDescription("移除话题").performClick()
        show("选择话题")
        show("修改后的正文 投票 ")
        compose.onNodeWithContentDescription("返回").performClick()
        awaitRoot()
        compose.onNodeWithText("发布动态").assertDoesNotExist()
    }

    private fun account(version: String) = """{"42":{"type":[0],"cookies":{
        "DedeUserID":"42","SESSDATA":"fixture-$version","bili_jct":"fixture-$version"}}}"""

    @Test fun sameUidReplacementRetiresOldTopicActionsAndTheirLateResponses() = runBlocking {
        val headers = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val answered = CountDownLatch(1)
        val posts = CopyOnWriteArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            val body = when {
                request.url.newBuilder().query(null).build().toString() == BiliEndpoints.topicTop ->
                    """{"code":0,"data":{"top_details":{"topic_item":{"id":7,"name":"话题页${headers.incrementAndGet()}","like":7,"fav":8}}}}"""
                path == BiliEndpoints.topicFeed -> """{"code":0,"data":{"topic_card_list":{"items":[]}}}"""
                path == BiliEndpoints.likeTopic || path == BiliEndpoints.addFavTopic -> {
                    posts.add(path)
                    if (path == BiliEndpoints.likeTopic) {
                        started.countDown()
                        if (!release.await(30, TimeUnit.SECONDS)) throw IOException("等待旧请求超时")
                        answered.countDown()
                    }
                    """{"code":0}"""
                }
                else -> """{"code":-1,"message":"未配置的请求"}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))), "mineTabs" to JsonArray(emptyList())))
            graph.sessions.importAccounts(account("first"))
            incoming.value = AppRoute("topic", mapOf("id" to "7"))
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                awaitText("话题页1")
                val stale = checkNotNull(compose.onNodeWithContentDescription("收藏")
                    .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
                compose.onNodeWithContentDescription("点赞").performClick()
                assertTrue(started.await(10, TimeUnit.SECONDS))
                val owner = graph.sessions.accountFor(AccountRole.MAIN)?.roleKey
                compose.mainClock.autoAdvance = false
                try {
                    graph.sessions.importAccounts(account("second"))
                    assertNotEquals(owner, graph.sessions.accountFor(AccountRole.MAIN)?.roleKey)
                    compose.runOnUiThread { assertTrue(stale()) }
                } finally {
                    compose.mainClock.autoAdvance = true
                }
                awaitText("话题页2")
                release.countDown()
                assertTrue(answered.await(10, TimeUnit.SECONDS))
                compose.onNodeWithContentDescription("收藏").performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithContentDescription("取消收藏").fetchSemanticsNodes().size == 1
                }
                compose.onNodeWithContentDescription("点赞").assertIsDisplayed()
                compose.onNodeWithContentDescription("取消点赞").assertDoesNotExist()
                assertEquals(listOf(BiliEndpoints.likeTopic, BiliEndpoints.addFavTopic), posts.toList())
            } finally {
                release.countDown()
                compose.activityRule.scenario.close()
            }
        }
    }

    @Test fun sameUidReplacementRetiresThePickerAndLatePublicationCannotPopTheNextDraft() =
        replacePublisher(emptyMap(), BiliEndpoints.createDynamic)

    @Test fun lateEditCannotPopANewSessionEditingTheSamePost() =
        replacePublisher(mapOf("id" to "52"), BiliEndpoints.editDyn)

    private fun replacePublisher(args: Map<String, String>, endpoint: String) {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val answered = CountDownLatch(1)
        val posts = CopyOnWriteArrayList<String>()
        withEditor(mapOf("id" to "52", "text" to "原编辑"), publish = { path ->
            posts.add(path)
            if (posts.size == 1) {
                started.countDown()
                if (!release.await(30, TimeUnit.SECONDS)) throw IOException("等待旧请求超时")
                answered.countDown()
            }
            """{"code":0,"data":{}}"""
        }) { graph ->
            suspend fun replace(version: String) {
                val sessions = graph.sessions
                val owner = checkNotNull(sessions.accountFor(AccountRole.MAIN)).roleKey
                sessions.importAccounts(account(version))
                assertNotEquals(owner, sessions.accountFor(AccountRole.MAIN)?.roleKey)
            }
            fun openDraft(text: String) {
                awaitRoot()
                compose.runOnIdle { incoming.value = AppRoute("dynamicEditor", args + ("text" to text)) }
                awaitText(text)
            }
            awaitText("原编辑")
            show("选择话题")
            compose.onNodeWithText("选择话题").performClick()
            awaitText("选中的话题")
            val stale = checkNotNull(compose.onNodeWithText("选中的话题")
                .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
            compose.mainClock.autoAdvance = false
            try {
                replace("second")
                compose.runOnUiThread { assertTrue(stale()) }
            } finally {
                compose.mainClock.autoAdvance = true
            }
            try {
                openDraft("待发布")
                show("选择话题")
                compose.onNodeWithText("选中的话题").assertDoesNotExist()
                show("发布")
                compose.onNodeWithText("发布").performClick()
                assertTrue(started.await(10, TimeUnit.SECONDS))
                replace("third")
                openDraft("新草稿")
            } finally {
                release.countDown()
            }
            assertTrue(answered.await(10, TimeUnit.SECONDS))
            show("新草稿")
            show("发布")
            compose.onNodeWithText("发布").performClick()
            awaitRoot()
            compose.onNodeWithText("发布动态").assertDoesNotExist()
            assertEquals(listOf(endpoint, endpoint), posts.toList())
        }
    }
}
