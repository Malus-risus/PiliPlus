package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.RootFeedbackHost
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.browse.BrowseScreen
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ReplyReportRetryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun businessFailureKeepsTheFormAndTheRowUntilTheRetrySucceeds() = runBlocking {
        val comment = "待举报的评论"
        val otherComment = "保留的另一条评论"
        val description = "具体说明和出现位置"
        val failure = "暂时无法举报"
        val forms = CopyOnWriteArrayList<List<Pair<String, String>>>()
        val attempts = AtomicInteger()
        val finishRetry = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                BiliEndpoints.replyList -> """{"code":0,"data":{"page":{"count":2},"replies":[
                    {"oid":123,"type":1,"rpid_str":"9007199254740993","root":0,
                        "member":{"mid":200,"uname":"作者甲"},"content":{"message":"$comment"}},
                    {"oid":123,"type":1,"rpid":456,"root":0,
                        "member":{"mid":300,"uname":"作者乙"},"content":{"message":"$otherComment"}}
                ]}}"""
                BiliEndpoints.replyReport -> {
                    check(request.method == "POST")
                    check(request.tag(NetworkSession::class.java)?.accessKey == "fixture-report-account")
                    val form = request.body as FormBody
                    val attempt = attempts.incrementAndGet()
                    forms.add((0 until form.size).map { form.name(it) to form.value(it) })
                    when (attempt) {
                        1 -> """{"code":-400,"message":"$failure"}"""
                        2 -> {
                            check(finishRetry.await(30, TimeUnit.SECONDS))
                            """{"code":0}"""
                        }
                        else -> """{"code":-400,"message":"重复提交"}"""
                    }
                }
                else -> error("unexpected endpoint " + request.url.encodedPath)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()

        withIsolatedAppGraph(client) { graph ->
            graph.sessions.importAccounts("""{"100":{"name":"测试账号","accessKey":"fixture-report-account",
                "type":[0],"cookies":{"SESSDATA":"fixture-report-cookie","bili_jct":"fixture-report-csrf"}}}""")
            val mid = graph.sessions.accounts.value.single().mid
            try {
                lateinit var feedback: RootFeedbackState
                compose.setContent {
                    PiliPlusTheme {
                        feedback = rememberRootFeedbackState()
                        RootFeedbackHost(feedback) {
                            BrowseScreen("reply", mapOf("oid" to "123", "type" to "1"), { _, _ -> }, graph.api,
                                currentMid = mid, showTopBar = false, showRouteLinks = false, videoReplies = true,
                                searchSettings = graph.settings, searchFeedback = feedback)
                        }
                    }
                }
                awaitText(comment)
                val row = compose.onNodeWithText(comment, useUnmergedTree = true)
                val reason = compose.onNodeWithText("虚假不实信息*")
                val details = compose.onNode(hasSetTextAction())
                val blacklist = compose.onNodeWithText(" 拉黑该用户")
                val submit = compose.onNodeWithText("确定")
                fun openReport() {
                    row.assertIsDisplayed().performTouchInput { longClick() }
                    compose.onNodeWithText("举报").performClick()
                }

                openReport()
                compose.onNodeWithText("取消").performClick()
                submit.assertDoesNotExist()
                row.assertIsDisplayed()
                assertEquals(0, attempts.get())

                openReport()
                reason.performScrollTo().performClick()
                details.performScrollTo().performTextReplacement(description)
                blacklist.performClick()
                submit.performClick()
                awaitText(failure)
                assertEquals(1, attempts.get())
                row.assertExists()
                reason.assertIsSelected()
                details.assertTextContains(description)
                blacklist.assertIsOn()

                submit.performClick()
                compose.waitUntil(10_000) { forms.size >= 2 && compose.runOnIdle { feedback.loadingIsExist } }
                // Dispatch the button action directly to exercise the guard behind the loading window.
                submit.performClick()
                row.assertExists()
                submit.assertExists()
                finishRetry.countDown()
                awaitText("举报成功")
                submit.assertDoesNotExist()
                row.assertDoesNotExist()
                compose.onNodeWithText(otherComment, useUnmergedTree = true).assertIsDisplayed()

                val expected = mapOf("add_blacklist" to "true", "gaia_source" to "main_h5", "oid" to "123",
                    "platform" to "android", "reason" to "22", "rpid" to "9007199254740993",
                    "scene" to "main", "type" to "1", "content" to description, "csrf" to "fixture-report-csrf")
                val captured = forms.toList()
                assertEquals(2, captured.size)
                assertEquals(captured[0], captured[1])
                assertEquals(expected.size, captured[0].size)
                assertEquals(expected, captured[0].toMap())
                assertEquals(2, attempts.get())
            } finally {
                finishRetry.countDown()
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun awaitText(text: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text, useUnmergedTree = true)
                .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
    }
}
