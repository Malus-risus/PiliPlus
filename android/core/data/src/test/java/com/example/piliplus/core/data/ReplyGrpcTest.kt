package com.example.piliplus.core.data

import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.string
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class ReplyGrpcTest {
    @Test fun detailFiltersParentsAndPassesTheOriginalFoldPaginationBack() = runBlocking {
        val blocked = 9007199254740993L
        fun row(id: Long, parent: Long, text: String) = grpcProto(
            2 to id, 6 to 10, 7 to parent, 12 to grpcProto(1 to text),
        )
        val pagination = grpcProto(1 to 20, 2 to "opaque-fold")
        val root = grpcProto(1 to row(blocked, 10, "隐藏"), 1 to row(12, blocked, "可见"), 2 to 10, 11 to 2)
        val detail = grpcProto(1 to grpcProto(4 to 1), 2 to grpcProto(1 to 42, 13 to 1, 14 to "禁止评论"),
            3 to root, 11 to grpcProto(1 to 2, 5 to grpcProto(1 to "查看折叠评论", 2 to pagination)))
        val calls = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val method = request.url.pathSegments.last()
            assertEquals("/bilibili.main.community.reply.v1.Reply/" + method, request.url.encodedPath)
            calls += method
            val payload = grpcPayload(Buffer().also { request.body!!.writeTo(it) }.readByteArray())
            val result = when (method) {
                "DetailList" -> detail
                "FoldList" -> {
                    assertArrayEquals(grpcProto(1 to 123, 2 to 1, 4 to pagination), payload)
                    grpcProto(1 to row(13, 10, "额外回复"), 3 to "已展开")
                }
                else -> error(method)
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
                .header("grpc-status", "0").body(grpcFrame(result).toResponseBody()).build()
        }.build()
        val api = ReplyGrpc(BiliApiClient(client = client)) { "test-device" }
        val prefs = AppPreferences(setting = JsonObject(mapOf("banWordForReply" to JsonPrimitive("隐藏"))))
        val first = api.load(prefs, 123, 1, 1, 0, 10, null, 12, null, null)
        assertEquals(listOf("10", "12"), first.rows.map { it.string("rpid_str") })
        assertFalse("replies" in first.rows.first())
        assertEquals(blocked.toString(), first.removedRows.single().string("rpid_str"))
        assertFalse("content" in first.removedRows.single())
        assertTrue(first.inputDisabled)
        assertEquals("禁止评论", first.rootText)
        assertEquals("查看折叠评论", first.foldText)
        val folded = api.load(prefs, 123, 1, 2, 0, 10, null, 0, null, requireNotNull(first.foldToken))
        assertEquals("13", folded.rows.single().string("rpid_str"))
        assertEquals("已展开", folded.foldTitle)
        assertFalse(folded.hasMore)
        assertEquals(listOf("DetailList", "FoldList"), calls)
    }
}
