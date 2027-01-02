package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.browse.DynamicPublications
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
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

class ArticleRepostOwnerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun switchingMainDropsTheDraftAndReimportingTheSameMidRetiresBothResponses() = runBlocking {
        val writes = CopyOnWriteArrayList<Request>()
        val release = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (val path = request.url.encodedPath) {
                BiliEndpoints.userInfo -> """{"code":0,"data":{"wbi_img":{
                    "img_url":"https://example.invalid/0123456789abcdef0123456789abcdef.png",
                    "sub_url":"https://example.invalid/fedcba9876543210fedcba9876543210.png"}}}"""
                BiliEndpoints.opusDetail -> {
                    val title = when (request.tag(NetworkSession::class.java)?.accessKey) {
                        "fixture-a" -> "甲的专栏页面"
                        "fixture-b" -> "乙的专栏页面"
                        "fixture-new" -> "重新导入后的专栏页面"
                        else -> throw IOException("Unexpected article session")
                    }
                    """{"code":0,"data":{"item":{"id_str":"88","basic":{"comment_id_str":"89","comment_type":12},
                        "modules":[{"module_type":"MODULE_TYPE_TITLE","module_title":{"text":"$title"}},
                            {"module_type":"MODULE_TYPE_STAT","module_stat":{"forward":{"count":3}}}]}}}"""
                }
                BiliEndpoints.createDynamic, BiliEndpoints.replyAdd -> {
                    writes += request
                    if (!release.await(45, TimeUnit.SECONDS)) throw IOException("Repost gate timed out")
                    if (path == BiliEndpoints.createDynamic) """{"code":0,"data":{"dyn_id":"701"}}"""
                    else """{"code":-403,"message":"旧会话评论失败"}"""
                }
                else -> """{"code":0,"data":{}}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()

        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))), "mineTabs" to JsonArray(emptyList())))
            val sessions = graph.sessions
            sessions.importAccounts("""{
                "42":{"type":[0],"accessKey":"fixture-a","cookies":{"DedeUserID":"42","SESSDATA":"fixture-a","bili_jct":"csrf-a"}},
                "84":{"type":[1],"accessKey":"fixture-b","cookies":{"DedeUserID":"84","SESSDATA":"fixture-b","bili_jct":"csrf-b"}}
            }""")
            val incoming = mutableStateOf<AppRoute?>(AppRoute("article", mapOf("id" to "88", "type" to "opus")))
            fun awaitText(text: String) = compose.waitUntil(10_000) { compose.onNodeWithText(text).isDisplayed() }
            fun draft(text: String) {
                compose.onNodeWithContentDescription("转发").performClick()
                compose.onNodeWithText("说点什么吧").performClick()
                val input = compose.onNode(hasSetTextAction() and isFocused())
                compose.waitUntil(10_000) { input.isDisplayed() }
                input.performTextInput(text)
                compose.onNodeWithText("同时评论").assertIsOff().performClick().assertIsOn()
            }
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                awaitText("甲的专栏页面")
                draft("甲的草稿")
                sessions.select("84")
                awaitText("乙的专栏页面")
                compose.onNodeWithText("转发动态").assertDoesNotExist()
                assertTrue(writes.isEmpty())
                draft("乙的转发")
                compose.onNodeWithText("转发").performClick()
                compose.waitUntil(10_000) { writes.size >= 2 }
                val post = writes.single { it.url.encodedPath == BiliEndpoints.createDynamic }
                val comment = writes.single { it.url.encodedPath == BiliEndpoints.replyAdd }
                val bound = checkNotNull(post.tag(NetworkSession::class.java))
                assertTrue(sessions.isCurrent(bound, AccountRole.MAIN))
                assertTrue(bound === comment.tag(NetworkSession::class.java))
                for (request in writes) {
                    assertEquals("84", request.header("x-bili-mid"))
                    assertTrue("SESSDATA=fixture-b" in request.header("Cookie").orEmpty().split("; "))
                }
                assertEquals("csrf-b", post.url.queryParameter("csrf"))
                val form = comment.body as FormBody
                val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
                assertEquals("乙的转发", fields["message"])
                assertEquals("csrf-b", fields["csrf"])
                val body = Json.parseToJsonElement(Buffer().also { checkNotNull(post.body).writeTo(it) }.readUtf8()).jsonObject
                assertEquals(Json.parseToJsonElement("""{"contents":[{"raw_text":"乙的转发","type":1,"biz_id":""}]}"""),
                    body.getValue("dyn_req").jsonObject["content"])

                val key = checkNotNull(sessions.accountFor(AccountRole.MAIN)).roleKey
                val activity = compose.activity
                val job = compose.runOnIdle {
                    val owner = ViewModelProvider(activity)["publications:$key", DynamicPublications::class.java]
                    owner.viewModelScope.coroutineContext.job.children.single()
                }
                sessions.importAccounts("""{"84":{"type":[0],"accessKey":"fixture-new",
                    "cookies":{"DedeUserID":"84","SESSDATA":"fixture-new","bili_jct":"csrf-new"}}}""")
                awaitText("重新导入后的专栏页面")
                assertFalse(sessions.isCurrent(bound, AccountRole.MAIN))
                assertTrue(job.isActive)
                // Hold toast time steady until both old callbacks have run.
                compose.mainClock.autoAdvance = false
                release.countDown()
                withTimeout(10_000) { job.join() }
                assertFalse(job.isCancelled)
                compose.mainClock.advanceTimeBy(400)
                compose.onNodeWithText("转发成功").assertDoesNotExist()
                compose.onNodeWithText("评论失败: 旧会话评论失败").assertDoesNotExist()
                compose.mainClock.autoAdvance = true
                compose.waitUntil(10_000) { !compose.onNodeWithText("loading...").isDisplayed() }
                compose.onNodeWithText("转发动态").assertDoesNotExist()
                assertTrue(compose.onNode(hasContentDescription("转发") and hasText("3")).isDisplayed())
                assertEquals(2, writes.size)
            } finally {
                release.countDown()
                compose.mainClock.autoAdvance = true
                compose.activityRule.scenario.close()
            }
        }
    }
}
