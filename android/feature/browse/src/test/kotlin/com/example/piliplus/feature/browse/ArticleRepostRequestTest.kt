package com.example.piliplus.feature.browse

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliEndpoints
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.NetworkSession
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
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
import org.junit.Test

class ArticleRepostRequestTest {
    @Test fun repostUsesTheDynamicIdAndCommentsOnTheArticleTarget() = runBlocking {
        for ((page, dynId) in listOf(readPage() to "9007199254740993", opusPage() to "9007199254740997")) {
            val commentFailed = CountDownLatch(1)
            val fixture = Fixture {
                if (!commentFailed.await(5, TimeUnit.SECONDS)) throw IOException("Comment failure was held until publication")
            }
            val draft = ReplyDraft().insertMentions(listOf(ReplyMention("作者", 85L)), typedAt = false).insert("正文")
            val callbacks = mutableListOf<String?>()
            fixture.source.repostArticle(42L, page, draft, comment = true,
                onPublished = { callbacks += it.getOrThrow() },
                onCommentFailure = { callbacks += it.message; commentFailed.countDown() })

            assertEquals(listOf("评论被拒绝", "789"), callbacks)
            val publish = fixture.requests.single { it.url.encodedPath == BiliEndpoints.createDynamic }
            val body = Json.parseToJsonElement(Buffer().also { publish.body!!.writeTo(it) }.readUtf8()).jsonObject
            assertEquals(Json.parseToJsonElement("""{"dyn_id_str":"$dynId"}"""), body["web_repost_src"])
            assertFalse("dyn_id_str" in body)
            val request = body.obj("dyn_req")
            assertEquals(JsonPrimitive(4), request["scene"])
            assertTrue(request.str("upload_id").startsWith("42_"))
            assertEquals(JsonNull, request["attach_card"])
            assertEquals(Json.parseToJsonElement("""[
                {"raw_text":"@作者","type":2,"biz_id":"85"},
                {"raw_text":" ","type":1,"biz_id":""},
                {"raw_text":"正文","type":1,"biz_id":""}
            ]"""), request.obj("content")["contents"])
            assertEquals("main-csrf", publish.url.queryParameter("csrf"))

            val reply = fixture.requests.single { it.url.encodedPath == BiliEndpoints.replyAdd }
            val form = reply.body as FormBody
            assertEquals(mapOf("oid" to page.commentId.toString(), "type" to page.commentType.toString(),
                "message" to "@作者 正文", "at_name_to_mid" to """{"作者":85}""", "csrf" to "main-csrf"),
                (0 until form.size).associate { form.name(it) to form.value(it) })
            assertEquals(publish.header("Cookie"), reply.header("Cookie"))
        }
    }

    @Test fun skipsUncheckedOrEmptyCommentsAndRejectsMissingDynamicId() = runBlocking {
        val fixture = Fixture()
        val page = readPage()
        fixture.source.repostArticle(42L, page, ReplyDraft(), comment = true,
            onPublished = { assertEquals("789", it.getOrThrow()) }, onCommentFailure = { throw it })
        fixture.source.repostArticle(42L, page, ReplyDraft().insert("正文"), comment = false,
            onPublished = { assertEquals("789", it.getOrThrow()) }, onCommentFailure = { throw it })
        fixture.source.repostArticle(42L, page.copy(read = null), ReplyDraft().insert("正文"), comment = true,
            onPublished = { assertEquals("err: 111", it.exceptionOrNull()?.message) }, onCommentFailure = { throw it })
        assertEquals(List(2) { BiliEndpoints.createDynamic }, fixture.requests.map { it.url.encodedPath })
    }

    @Test fun failedRepostReturnsTheServerErrorWithoutACommentRequest() = runBlocking {
        val fixture = Fixture(publishResponse = """{"code":-400,"message":"转发被拒绝"}""")
        val failures = mutableListOf<String?>()
        fixture.source.repostArticle(42L, readPage(), ReplyDraft().insert("正文"), comment = false,
            onPublished = { failures += it.exceptionOrNull()?.message }, onCommentFailure = { throw it })

        assertEquals(listOf("转发被拒绝"), failures)
        assertEquals(listOf(BiliEndpoints.createDynamic), fixture.requests.map { it.url.encodedPath })
    }

    private fun readPage() = BrowseArticlePage(111L, "read", 111L, 12,
        read = parseReadArticleDetail(Json.parseToJsonElement("""{"dyn_id_str":"9007199254740993"}""").jsonObject))

    private fun opusPage() = BrowseArticlePage(222L, "opus", 333L, 17,
        opus = parseOpusArticleDetail(Json.parseToJsonElement("""{
            "item":{"id_str":"9007199254740997","basic":{"rid_str":"444","comment_id_str":"333","comment_type":17}}
        }""").jsonObject))

    private class Fixture(
        private val publishResponse: String = """{"code":0,"data":{"dyn_id":"789"}}""",
        private val beforePublishResponse: () -> Unit = {},
    ) {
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
                BiliEndpoints.createDynamic -> {
                    beforePublishResponse()
                    publishResponse
                }
                BiliEndpoints.replyAdd -> """{"code":-403,"message":"评论被拒绝"}"""
                else -> error("Unexpected request: ${request.url}")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(json.toByteArray(Charsets.UTF_8).toResponseBody()).build()
        }.build()
        val source = BrowseDynamicSource(BiliRepository(BiliApiClient(session = session, client = client)))
    }
}
