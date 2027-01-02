package com.example.piliplus

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.espresso.Espresso.pressBack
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
import org.junit.Rule
import org.junit.Test

class ArticleCollectionNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun opusCollectionKeepsTheBrowserPreferenceAndReturnsThroughItsOwnStack() = runBlocking {
        val collection = "9007199254740993"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val id = request.url.queryParameter("id")
            val data = when (request.url.encodedPath) {
                BiliEndpoints.userInfo -> """{"wbi_img":{
                    "img_url":"https://example.invalid/0123456789abcdef0123456789abcdef.png",
                    "sub_url":"https://example.invalid/fedcba9876543210fedcba9876543210.png"}}"""
                BiliEndpoints.opusDetail -> """{"item":{
                    "id_str":"$id","basic":{"comment_id_str":"$id","comment_type":12},"modules":[
                    {"module_type":"MODULE_TYPE_TITLE","module_title":{"text":"专栏正文$id"}},
                    {"module_type":"MODULE_TYPE_COLLECTION","module_collection":{
                        "id":$collection,"title":"进入文集","name":"文集","count":2}},
                    {"module_type":"MODULE_TYPE_CONTENT","module_content":{"paragraphs":[]}},
                    {"module_type":"MODULE_TYPE_STAT","module_stat":{"comment":{"count":0}}}
                ]}}"""
                BiliEndpoints.articleList -> """{"list":{"id":$id,"name":"文集$id","articles_count":2},
                    "author":{"mid":85,"name":"文集作者"},"articles":[
                    {"id":1,"title":"首篇","dyn_id_str":"88"},{"id":2,"title":"续篇","dyn_id_str":"89"}]}"""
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
                compose.setContent {
                    val preferences by graph.settings.preferences.collectAsStateWithLifecycle()
                    CompositionLocalProvider(LocalUriHandler provides browser) {
                        PiliPlusTheme { PiliPlusApp(graph, preferences, incoming.value) { incoming.value = null } }
                    }
                }
                fun awaitText(text: String) = compose.onNodeWithText(text).also { node ->
                    compose.waitUntil(10_000) { node.isDisplayed() }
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
                pressBack()
                awaitText("专栏正文88")
            } finally {
                compose.activityRule.scenario.close()
            }
        }
    }
}
