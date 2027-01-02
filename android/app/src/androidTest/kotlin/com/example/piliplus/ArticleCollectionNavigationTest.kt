package com.example.piliplus

import android.content.ClipData
import android.content.ClipboardManager
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.assertion.ViewAssertions.doesNotExist
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.designsystem.PiliPlusTheme
import com.example.piliplus.core.network.BiliEndpoints
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ArticleCollectionNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun awaitText(text: String) = compose.onNodeWithText(text).also { node ->
        compose.waitUntil(10_000) { node.isDisplayed() }
    }

    private fun menu(action: String) {
        compose.onNodeWithContentDescription("显示菜单").performClick()
        awaitText(action).performClick()
    }

    private fun showDocument(url: String, title: String) {
        onView(isAssignableFrom(WebView::class.java)).check { view, error ->
            if (error != null) throw error
            (view as WebView).loadDataWithBaseURL(url, "<title>$title</title>", "text/html", "UTF-8", url)
        }
        awaitText(title)
    }

    @Test fun openBrowserKeepsHistoryWhileMainChangesAndSystemBackLeavesThePage() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"code":0,"data":{}}""".toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList())))
            val sessions = graph.sessions
            val incoming = mutableStateOf<AppRoute?>(AppRoute("webview", mapOf("url" to "about:blank", "inApp" to "true")))
            fun awaitSession(expected: String?) = compose.waitUntil(10_000) {
                val fields = CookieManager.getInstance().getCookie("https://www.bilibili.com").orEmpty().split("; ")
                fields.filter { it.startsWith("SESSDATA=") } == listOfNotNull(expected)
            }
            fun awaitMain(marker: String?) = awaitSession(marker?.let { "SESSDATA=cookie-$it" })
            fun storedSession() = sessions.webViewCookies().single { it.startsWith("SESSDATA=") }.substringBefore(';')
            try {
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                }
                awaitText("about:blank")
                val first = "https://example.invalid/article/88"
                val second = "https://example.invalid/article/89"
                showDocument(first, "网页甲")
                showDocument(second, "网页乙")
                var originalView: WebView? = null
                onView(isAssignableFrom(WebView::class.java)).check { view, error ->
                    if (error != null) throw error
                    originalView = view as WebView
                }
                try {
                    sessions.importAccounts(roleAccountFixture(100, "a", AccountRole.MAIN))
                    sessions.importAccounts(roleAccountFixture(200, "b", AccountRole.HEARTBEAT))
                    awaitMain("a")
                    sessions.select("200")
                    awaitMain("b")
                    sessions.importAccounts(roleAccountFixture(200, "renewed", AccountRole.MAIN))
                    awaitMain("renewed")

                    sessions.importAccounts(startupAccounts)
                    sessions.select(requireNotNull(sessions.accountFor(AccountRole.VIDEO)).id)
                    val owner = requireNotNull(sessions.accountFor(AccountRole.MAIN))
                    val original = storedSession()
                    awaitSession(original)
                    sessions.checkStartupRefresh(1_700_000_000L, infoSeconds = 60) { true }
                    val refreshed = requireNotNull(sessions.accountFor(AccountRole.MAIN))
                    assertTrue(owner.roleKey == refreshed.roleKey)
                    assertEquals(owner.credentialRevision + 1, refreshed.credentialRevision)
                    val renewed = storedSession()
                    assertTrue(renewed != original)
                    awaitSession(renewed)
                } finally {
                    sessions.select(null)
                    awaitMain(null)
                }
                awaitText("网页乙")
                menu("返回")
                awaitText("网页甲")
                showDocument(second, "网页乙")
                onView(isAssignableFrom(WebView::class.java)).check { view, error ->
                    if (error != null) throw error
                    assertTrue(view === originalView)
                    assertTrue((view as WebView).canGoBack())
                }
                pressBack()
                compose.waitForIdle()
                onView(isAssignableFrom(WebView::class.java)).check(doesNotExist())
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun opusCollectionKeepsTheBrowserPreferenceAndReturnsThroughItsOwnStack() = runBlocking {
        val collection = "9007199254740993"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val id = request.url.queryParameter("id")
            val data = when (request.url.encodedPath) {
                BiliEndpoints.userInfo -> """{"wbi_img":{
                    "img_url":"https://example.invalid/0123456789abcdef0123456789abcdef.png",
                    "sub_url":"https://example.invalid/fedcba9876543210fedcba9876543210.png"}}"""
                BiliEndpoints.opusDetail -> if (id == "90") """{"fallback":{"id":"42"}}""" else """{"item":{
                    "id_str":"$id","basic":{"comment_id_str":"$id","comment_type":12},"modules":[
                    {"module_type":"MODULE_TYPE_TITLE","module_title":{"text":"专栏正文$id"}},
                    {"module_type":"MODULE_TYPE_COLLECTION","module_collection":{
                        "id":$collection,"title":"进入文集","name":"文集","count":2}},
                    {"module_type":"MODULE_TYPE_CONTENT","module_content":{"paragraphs":[]}},
                    {"module_type":"MODULE_TYPE_STAT","module_stat":{"comment":{"count":0}}}
                ]}}"""
                BiliEndpoints.articleView -> """{"title":"正文接口标题","author":{"mid":85,"name":"旧版作者"},
                    "opus":{"content":{"paragraphs":[]}}}"""
                BiliEndpoints.articleInfo -> """{"title":"回退标题$id","stats":{"share":3}}"""
                BiliEndpoints.articleList -> """{"list":{"id":$id,"name":"文集$id","articles_count":2},
                    "author":{"mid":85,"name":"文集作者"},"articles":[
                    {"id":1,"title":"首篇","dyn_id_str":"90"},{"id":2,"title":"续篇","dyn_id_str":"89"}]}"""
                BiliEndpoints.memberInfo -> {
                    val mid = request.url.queryParameter("mid")
                    """{"mid":$mid,"name":"成员$mid"}"""
                }
                else -> "{}"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"code":0,"data":$data}""".toResponseBody()).build()
        }.build()
        withIsolatedAppGraph(client) { graph ->
            graph.settings.setAll(mapOf("navBarSort" to JsonArray(listOf(JsonPrimitive(2))),
                "mineTabs" to JsonArray(emptyList()), "openInBrowser" to JsonPrimitive(true)))
            val incoming = mutableStateOf<AppRoute?>(AppRoute("article", mapOf("id" to "88", "type" to "opus")))
            val opened = mutableListOf<String>()
            val browser = object : UriHandler {
                override fun openUri(uri: String) { opened += uri }
            }
            try {
                val restoration = StateRestorationTester(compose)
                restoration.setContent {
                    val owner = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
                    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    CompositionLocalProvider(LocalUriHandler provides browser, LocalViewModelStoreOwner provides owner) {
                        PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                    }
                }
                val open = compose.onNodeWithContentDescription("浏览器打开")
                awaitText("专栏正文88")
                open.performClick()
                awaitText("进入文集").performClick()
                awaitText("文集$collection")
                open.performClick()
                compose.runOnIdle {
                    assertEquals(listOf("https://www.bilibili.com/opus/88",
                        "https://www.bilibili.com/read/mobile-readlist/rl$collection"), opened)
                }
                awaitText("文集作者").performClick()
                awaitText("成员85")
                pressBack()
                awaitText("续篇").performClick()
                awaitText("专栏正文89")
                pressBack()
                awaitText("文集$collection")
                awaitText("首篇").performClick()
                awaitText("回退标题42")
                compose.onNodeWithText("正文接口标题").assertDoesNotExist()
                restoration.emulateSavedInstanceStateRestore()
                awaitText("回退标题42")
                open.performClick()
                compose.runOnIdle {
                    assertEquals(3, opened.size)
                    assertEquals("https://www.bilibili.com/read/cv42", opened.last())
                }
                pressBack()
                awaitText("文集$collection")
                pressBack()
                awaitText("专栏正文88")

                // A rejected initial URL exercises the app's browser chrome without contacting a website.
                compose.runOnIdle {
                    incoming.value = AppRoute("webview", mapOf("url" to "about:blank", "inApp" to "true"))
                }
                awaitText("about:blank")
                compose.onNodeWithTag("page-frame-title").assertDoesNotExist()
                val clipboard = checkNotNull(compose.activity.getSystemService(ClipboardManager::class.java))
                fun copied() = compose.runOnIdle { clipboard.primaryClip?.getItemAt(0)?.text?.toString() }
                try {
                    compose.runOnIdle { clipboard.setPrimaryClip(ClipData.newPlainText("fixture", "保留")) }
                    menu("复制链接")
                    assertEquals("保留", copied())
                    compose.onNodeWithText("已复制").assertDoesNotExist()

                    // Supply a local document to the actual WebView without loading a remote site.
                    val url = "https://example.invalid/article/88"
                    showDocument(url, "本地文章")
                    menu("复制链接")
                    awaitText("已复制")
                    assertEquals(url, copied())
                } finally {
                    compose.runOnUiThread { clipboard.setPrimaryClip(ClipData.newPlainText("fixture", "")) }
                }
                menu("清除缓存")
                awaitText("已清理")
                menu("返回")
                awaitText("专栏正文88")
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }
}
