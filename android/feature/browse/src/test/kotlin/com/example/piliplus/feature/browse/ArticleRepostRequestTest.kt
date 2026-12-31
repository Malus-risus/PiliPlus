package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.util.Collections
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleRepostRequestTest {
    @Test fun articleRouteArgumentsReachTheExistingDynamicEditorRequest() = runBlocking {
        for ((page, dynId) in listOf(readPage() to "9007199254740993", opusPage() to "9007199254740997")) {
            val fixture = Fixture()
            val arguments = articleRepostArgs(page)
            assertEquals(mapOf("repostId" to dynId), arguments)
            fixture.source.perform(BrowseAction("publishDynamic", "dynamicEditor", checkNotNull(arguments),
                values = mapOf("text" to "正文"), currentMid = 42L))

            val publish = fixture.requests.single()
            assertEquals(BiliEndpoints.createDynamic, publish.url.encodedPath)
            val body = Json.parseToJsonElement(Buffer().also { publish.body!!.writeTo(it) }.readUtf8()).jsonObject
            assertEquals(Json.parseToJsonElement("""{"dyn_id_str":"$dynId"}"""), body["web_repost_src"])
            val request = body.obj("dyn_req")
            assertEquals(JsonPrimitive(4), request["scene"])
            assertTrue(request.str("upload_id").startsWith("42_"))
            assertEquals("main-csrf", publish.url.queryParameter("csrf"))
        }
    }

    @Test fun missingArticleDynamicIdDoesNotCreateRepostArguments() {
        assertNull(articleRepostArgs(readPage().copy(read = null)))
    }

    private fun readPage() = BrowseArticlePage(111L, "read", 111L, 12,
        read = parseReadArticleDetail(Json.parseToJsonElement("""{"dyn_id_str":"9007199254740993"}""").jsonObject))

    private fun opusPage() = BrowseArticlePage(222L, "opus", 333L, 17,
        opus = parseOpusArticleDetail(Json.parseToJsonElement("""{
            "item":{"id_str":"9007199254740997","basic":{"rid_str":"444","comment_id_str":"333","comment_type":17}}
        }""").jsonObject))

    private class Fixture {
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        private val session = object : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession = this
            override val csrf: String = "main-csrf"
            override fun csrfFor(url: String): String = csrf
            override fun cookieHeader(url: String): String = "DedeUserID=42; SESSDATA=main-cookie"
        }
        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val json = when (request.url.encodedPath) {
                BiliEndpoints.createDynamic -> """{"code":0,"data":{"dyn_id":"789"}}"""
                BiliEndpoints.replyAdd -> """{"code":-403,"message":"评论被拒绝"}"""
                else -> error("Unexpected request: ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(json.toByteArray(Charsets.UTF_8).toResponseBody()).build()
        }.build()
        val source = BrowseDynamicSource(BiliRepository(BiliApiClient(session = session, client = client)))
    }
}
