package com.example.piliplus

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.platform.app.InstrumentationRegistry
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.designsystem.RootFeedbackHost
import com.example.piliplus.core.designsystem.RootFeedbackState
import com.example.piliplus.core.designsystem.rememberRootFeedbackState
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.feature.browse.DynamicPublications
import com.example.piliplus.feature.browse.VideoDynamicShareSheet
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class VideoShareOwnerTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun lateSuccessCannotDismissTheNextAccountsLoadingOrReplaceItsNotice() =
        publishAfterBack(switchMain = true, success = true)

    @Test fun lateFailureCannotDismissTheNextAccountsLoadingOrReplaceItsNotice() =
        publishAfterBack(switchMain = true, success = false)

    @Test fun leavingTheVideoWithoutSwitchingMainStillPublishesAndFetchesTheCreatedDynamic() =
        publishAfterBack(switchMain = false, success = true)

    private fun publishAfterBack(switchMain: Boolean, success: Boolean) = runBlocking {
        val started = CompletableDeferred<Request>()
        val release = CountDownLatch(1)
        val answered = CopyOnWriteArrayList<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.encodedPath) {
                BiliEndpoints.createDynamic -> {
                    started.complete(request)
                    if (!release.await(45, TimeUnit.SECONDS)) throw IOException("Video publish gate timed out")
                    if (success) """{"code":0,"data":{"dyn_id":"789"}}"""
                    else """{"code":-400,"message":"旧账号发布失败"}"""
                }
                BiliEndpoints.dynamicDetail -> """{"code":0,"data":{"item":{"id_str":"789","modules":{
                    "module_author":{"mid":100},"module_dynamic":{"desc":{"text":"视频分享"}}}}}}"""
                else -> """{"code":-400,"message":"Unexpected fixture request"}"""
            }
            answered += request
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(body.toResponseBody()).build()
        }.build()

        withIsolatedAppGraph(client) { graph ->
            val sessions = graph.sessions
            sessions.importAccounts("""{
                "100":{"type":[0],"accessKey":"fixture-a","cookies":{"DedeUserID":"100","SESSDATA":"fixture-a","bili_jct":"csrf-a"}},
                "200":{"type":[1],"accessKey":"fixture-b","cookies":{"DedeUserID":"200","SESSDATA":"fixture-b","bili_jct":"csrf-b"}}
            }""")
            val onVideo = mutableStateOf(true)
            lateinit var feedback: RootFeedbackState
            lateinit var publications: DynamicPublications
            try {
                compose.setContent {
                    PiliPlusTheme {
                        val host = rememberRootFeedbackState()
                        val roles by sessions.roleAccounts.collectAsStateWithLifecycle()
                        val main = checkNotNull(roles[AccountRole.MAIN]?.takeUnless { it.needsLogin })
                        val key = main.roleKey
                        val model: DynamicPublications = viewModel(key = "publications:$key") {
                            DynamicPublications(graph.replyRepository(key), graph.settings.preferences, main.mid) {
                                sessions.accountFor(AccountRole.MAIN)?.takeUnless { it.needsLogin }?.roleKey == key
                            }
                        }
                        SideEffect {
                            feedback = host
                            publications = model
                        }
                        RootFeedbackHost(host) {
                            if (onVideo.value) {
                                val repository = remember(key) { graph.replyRepository(key) }
                                VideoDynamicShareSheet(
                                    repository, main.mid, rid = 170001, dynType = 8, picture = null,
                                    title = "夹具视频", author = "作者", authorMid = 55, commentAid = 170001,
                                    navigate = { route, _ -> error(route) }, publications = model, feedback = host,
                                    onDismiss = { onVideo.value = false },
                                )
                            }
                        }
                    }
                }
                val (host, owner) = compose.runOnIdle { feedback to publications }
                val scope = owner.viewModelScope.coroutineContext.job
                assertTrue(scope.children.none())
                val publish = compose.onNodeWithText("立即发布")
                publish.assertIsDisplayed().assertIsEnabled().performClick()
                val post = withTimeout(10_000) { started.await() }
                val publication = scope.children.single()
                assertEquals("POST", post.method)
                assertEquals("100", post.header("x-bili-mid"))
                assertEquals("fixture-a", post.tag(NetworkSession::class.java)?.accessKey)
                assertTrue("SESSDATA=fixture-a" in post.header("Cookie").orEmpty())
                assertEquals("csrf-a", post.url.queryParameter("csrf"))
                val json = Json.parseToJsonElement(Buffer().also { checkNotNull(post.body).writeTo(it) }.readUtf8()).jsonObject
                assertEquals(Json.parseToJsonElement("""{"revs_id":{"dyn_type":8,"rid":170001}}"""), json["web_repost_src"])
                dismissLoadingByBack(host, "loading...")
                publish.assertIsDisplayed().assertIsNotEnabled()

                var dismissals = 0
                if (switchMain) {
                    sessions.selectTemporarily("200", AccountRole.MAIN)
                    assertEquals(200L, sessions.accountFor(AccountRole.MAIN)?.mid)
                    compose.waitUntil(10_000) { compose.runOnUiThread { publications !== owner } }
                    publish.assertIsDisplayed().assertIsEnabled()
                } else {
                    compose.runOnIdle { onVideo.value = false }
                    publish.assertDoesNotExist()
                    compose.runOnIdle { assertSame(owner, publications) }
                }

                // Hold toast time steady while the real publication job finishes on Dispatchers.Main.
                compose.mainClock.autoAdvance = false
                if (switchMain) {
                    compose.runOnIdle {
                        assertSame(host, feedback)
                        host.showLoading("新账号加载中") { dismissals++ }
                        host.showNotice("新账号提示")
                    }
                    compose.mainClock.advanceTimeBy(300)
                    compose.onNodeWithText("新账号加载中").assertIsDisplayed()
                    compose.onNodeWithText("新账号提示").assertIsDisplayed()
                    compose.runOnIdle { assertTrue(host.loadingIsExist) }
                }
                assertTrue(publication.isActive)
                release.countDown()
                withTimeout(10_000) { publication.join() }
                assertFalse(publication.isCancelled)
                compose.mainClock.advanceTimeBy(300)
                if (switchMain) {
                    compose.onNodeWithText("新账号提示").assertIsDisplayed()
                    compose.onNodeWithText("转发成功").assertDoesNotExist()
                    compose.onNodeWithText("旧账号发布失败").assertDoesNotExist()
                    compose.runOnIdle { assertEquals(0, dismissals) }
                    compose.mainClock.autoAdvance = true
                    dismissLoadingByBack(host, "新账号加载中")
                    compose.runOnIdle { assertEquals(1, dismissals) }
                    publish.assertIsDisplayed().assertIsEnabled()
                    assertTrue(scope.children.none())
                    assertSame(post, answered.single())
                } else {
                    compose.onNodeWithText("转发成功").assertIsDisplayed()
                    withTimeout(10_000) { scope.children.toList().joinAll() }
                    assertEquals(2, answered.size)
                    assertSame(post, answered.first())
                    val detail = answered.last()
                    assertEquals("GET", detail.method)
                    assertEquals(BiliEndpoints.dynamicDetail, detail.url.encodedPath)
                    assertEquals("789", detail.url.queryParameter("id"))
                    assertEquals("csrf-a", detail.url.queryParameter("csrf"))
                    assertEquals("fixture-b", detail.tag(NetworkSession::class.java)?.accessKey)
                }
            } finally {
                release.countDown()
                compose.mainClock.autoAdvance = true
                compose.activityRule.scenario.close()
            }
        }
    }

    private fun dismissLoadingByBack(host: RootFeedbackState, message: String) {
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.runOnIdle { assertTrue(host.loadingIsExist) }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(10_000) { compose.onAllNodesWithText(message).fetchSemanticsNodes().isEmpty() }
        compose.runOnIdle { assertFalse(host.loadingIsExist) }
    }
}
