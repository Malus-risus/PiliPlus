package com.example.piliplus

import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.RootFeedbackHost
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.browse.ArticleScreen
import com.example.piliplus.feature.browse.BrowseDataSource
import com.example.piliplus.feature.browse.BrowsePage
import com.example.piliplus.feature.browse.DynamicPublications
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ArticleRepostInteractionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun articleRepostUsesAuthorAndArticleCommentTargetWithExplicitCommentOptIn() = runBlocking {
        val requests = CopyOnWriteArrayList<Request>()
        val releaseComment = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val body = when (request.url.encodedPath) {
                BiliEndpoints.userInfo -> """{"code":0,"data":{"wbi_img":{
                    "img_url":"https://example.invalid/0123456789abcdef0123456789abcdef.png",
                    "sub_url":"https://example.invalid/fedcba9876543210fedcba9876543210.png"}}}"""
                BiliEndpoints.opusDetail -> """{"code":0,"data":{"item":{
                    "id_str":"9007199254740993","basic":{"comment_id_str":"9007199254740995","comment_type":12},
                    "modules":[
                      {"module_type":"MODULE_TYPE_TITLE","module_title":{"text":"设备转发专栏"}},
                      {"module_type":"MODULE_TYPE_AUTHOR","module_author":{"mid":"85","name":"专栏作者","face":"https://example.invalid/author.jpg"}},
                      {"module_type":"MODULE_TYPE_STAT","module_stat":{"forward":{"count":3}}}
                    ]}}}"""
                BiliEndpoints.dynMention -> """{"code":0,"data":{"groups":[{"group_name":"关注","items":[
                    {"uid":"91","name":"其他用户","face":"https://example.invalid/other.jpg"}
                ]}]}}"""
                BiliEndpoints.createDynamic -> """{"code":0,"data":{"dyn_id":"${700 + requests.count { it.url.encodedPath == BiliEndpoints.createDynamic }}"}}"""
                BiliEndpoints.replyAdd -> {
                    if (!releaseComment.await(30, TimeUnit.SECONDS)) throw IOException("Comment gate timed out")
                    """{"code":-403,"message":"评论被拒绝"}"""
                }
                BiliEndpoints.dynamicDetail -> """{"code":0,"data":{"item":{"id_str":"${request.url.queryParameter("id")}","modules":{}}}}"""
                else -> throw IOException("Unexpected path: ${request.url.encodedPath}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()

        withIsolatedAppGraph(client) { graph ->
            graph.sessions.importAccounts(
                """{"42":{"type":[0],"cookies":{"DedeUserID":"42","SESSDATA":"article-session","bili_jct":"article-csrf"}}}""",
            )
            val main = checkNotNull(graph.sessions.accountFor(AccountRole.MAIN)?.takeUnless { it.needsLogin })
            val page = graph.replyRepository(main.roleKey)
            val emptyReplies = object : BrowseDataSource {
                override suspend fun load(request: com.example.piliplus.feature.browse.BrowseRequest) = BrowsePage(emptyList())
            }
            try {
                compose.setContent {
                    PiliPlusTheme {
                        val feedback = rememberRootFeedbackState()
                        val publications = viewModel<DynamicPublications>(key = main.roleKey) {
                            DynamicPublications(graph.replyRepository(main.roleKey), graph.settings.preferences, main.mid) {
                                graph.sessions.ownsPage(main.roleKey)
                            }
                        }
                        RootFeedbackHost(feedback) {
                            ArticleScreen(
                                repository = page,
                                replyApi = graph.api,
                                args = mapOf("id" to "9007199254740993", "type" to "opus"),
                                replySource = emptyReplies,
                                sessionKey = main.roleKey,
                                settings = graph.settings,
                                feedback = feedback,
                                currentMid = main.mid,
                                historyApi = { null },
                                navigate = { route, _ -> error("Unexpected route: $route") },
                                onBack = {},
                                shareToMessage = { _, _ -> error("Unexpected message share") },
                                publications = publications,
                            )
                        }
                    }
                }

                awaitText("设备转发专栏")
                awaitForwardCount("3")
                compose.onNodeWithContentDescription("转发").assertIsDisplayed().performClick()
                compose.onNodeWithText("转发动态").assertIsDisplayed()
                expandEditorAndAssertCommentOff()
                compose.onNode(hasSetTextAction() and isFocused()).performTextInput("第一次转发")
                insertArticleAuthorMention()
                compose.onNodeWithText("转发").performClick()
                awaitText("转发成功")
                awaitForwardCount("4")

                assertRepost(graph, requests.single { it.url.encodedPath == BiliEndpoints.createDynamic }, "第一次转发")
                assertFalse(requests.any { it.url.encodedPath == BiliEndpoints.replyAdd })

                compose.onNodeWithContentDescription("转发").assertIsDisplayed().performClick()
                compose.onNodeWithText("转发动态").assertIsDisplayed()
                expandEditorAndAssertCommentOff()
                compose.onNode(hasSetTextAction() and isFocused()).performTextInput("第二次转发")
                insertArticleAuthorMention()
                compose.onNodeWithText("同时评论").assertIsOff().performClick().assertIsOn()
                assertFalse(requests.any { it.url.encodedPath == BiliEndpoints.replyAdd })
                compose.onNodeWithText("转发").performClick()

                awaitForwardCount("5")
                compose.onNodeWithText("转发动态").assertDoesNotExist()
                releaseComment.countDown()
                awaitText("评论失败: 评论被拒绝")
                val posts = requests.filter { it.url.encodedPath == BiliEndpoints.createDynamic }
                assertEquals(2, posts.size)
                assertRepost(graph, posts[1], "第二次转发")
                val comment = requests.single { it.url.encodedPath == BiliEndpoints.replyAdd }
                assertMainPost(graph, comment)
                val form = comment.body as FormBody
                assertEquals(
                    mapOf(
                        "oid" to "9007199254740995",
                        "type" to "12",
                        "message" to "第二次转发@专栏作者 ",
                        "at_name_to_mid" to """{"专栏作者":85}""",
                        "csrf" to "article-csrf",
                    ),
                    (0 until form.size).associate { form.name(it) to form.value(it) },
                )
                assertEquals(posts[1].header("Cookie"), comment.header("Cookie"))
            } finally {
                releaseComment.countDown()
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun assertMainPost(graph: AppGraph, request: Request) {
        assertEquals("POST", request.method)
        val bound = checkNotNull(request.tag(NetworkSession::class.java))
        assertTrue(graph.sessions.isCurrent(bound, AccountRole.MAIN))
        assertEquals("42", request.header("x-bili-mid"))
        val cookies = checkNotNull(bound.cookieHeader(request.url.toString()))
        assertTrue("SESSDATA=article-session" in cookies.split("; "))
        assertEquals(cookies, request.header("Cookie"))
    }

    private fun assertRepost(graph: AppGraph, post: Request, text: String) {
        assertMainPost(graph, post)
        assertEquals("article-csrf", post.url.queryParameter("csrf"))
        val body = Json.parseToJsonElement(Buffer().also { checkNotNull(post.body).writeTo(it) }.readUtf8()).jsonObject
        assertEquals(Json.parseToJsonElement("""{"dyn_id_str":"9007199254740993"}"""), body["web_repost_src"])
        assertEquals(
            Json.parseToJsonElement("""{"contents":[
                {"raw_text":"$text","type":1,"biz_id":""},
                {"raw_text":"@专栏作者","type":2,"biz_id":"85"},
                {"raw_text":" ","type":1,"biz_id":""}
            ]}"""),
            body.getValue("dyn_req").jsonObject["content"],
        )
    }

    private fun awaitForwardCount(count: String) = compose.waitUntil(10_000) {
        compose.onNode(hasContentDescription("转发") and hasText(count)).isDisplayed()
    }

    private fun expandEditorAndAssertCommentOff() {
        withInteractiveWindows { automation ->
            compose.onNodeWithText("说点什么吧").performTouchInput { click() }
            // The editor can accept semantics input before Android has opened its IME.
            compose.waitUntil(10_000) {
                automation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } &&
                    compose.onAllNodes(hasSetTextAction() and isFocused()).fetchSemanticsNodes().size == 1 &&
                    compose.onAllNodesWithText("同时评论").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }
        }
        compose.onNodeWithText("同时评论").assertIsDisplayed().assertIsOff()
    }

    private fun insertArticleAuthorMention() {
        compose.tapEditorTarget(compose.onNodeWithContentDescription("@"), withIme = true)
        val suggestions = hasScrollToIndexAction() and hasAnyDescendant(hasText("其他用户"))
        val author = hasAnyAncestor(suggestions) and hasText("专栏作者") and hasClickAction()
        val candidate = compose.onNode(author)
        compose.waitUntil(10_000) { candidate.isDisplayed() }
        compose.tapEditorTarget(candidate.assertIsEnabled(), withIme = false)
        compose.waitUntil(10_000) {
            compose.onAllNodes(hasSetTextAction() and isFocused()).fetchSemanticsNodes().size == 1 &&
                compose.onAllNodesWithText("输入你想@的人").fetchSemanticsNodes(atLeastOneRootRequired = false).isEmpty()
        }
    }

    private fun awaitText(text: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
    }
}
