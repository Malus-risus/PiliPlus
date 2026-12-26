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
    private fun mainApi(
        responses: List<ByteArray>, expectedRequests: List<ByteArray>, calls: MutableList<String>,
    ) = ReplyGrpc(BiliApiClient(client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        assertEquals("MainList", request.url.pathSegments.last())
        val payload = grpcPayload(Buffer().also { request.body!!.writeTo(it) }.readByteArray())
        val index = calls.size
        assertTrue("unexpected MainList request $index", index < responses.size)
        assertArrayEquals(expectedRequests[index], payload)
        calls += "MainList"
        Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
            .header("grpc-status", "0").body(grpcFrame(responses[index]).toResponseBody()).build()
    }.build())) { "test-device" }

    private fun mainPage(
        rows: List<ByteArray>, count: Long, offset: String, title: String,
        disabled: Long = 0, hint: String = "", pinned: ByteArray? = null, foldText: String? = null,
    ) = grpcProto(
        1 to grpcProto(4 to 0), 3 to grpcProto(1 to 123, 13 to disabled, 14 to hint, 16 to count, 17 to title),
        *rows.map { 2 to it }.toTypedArray(),
        4 to pinned, 20 to grpcProto(1 to offset),
        27 to foldText?.let { grpcProto(1 to 2, 5 to grpcProto(1 to it, 2 to grpcProto(1 to 9, 2 to "fold-page"))) },
    )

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

    @Test fun mainContinuesPastFilteredRowsAndUsesTheLastSubjectUntilVisibleCount() = runBlocking {
        fun row(id: Long, text: String) = grpcProto(2 to id, 6 to 10, 12 to grpcProto(1 to text))
        val responses = listOf(
            mainPage(listOf(row(1, "屏蔽甲"), row(2, "屏蔽乙"), row(3, "屏蔽丙")), 3, "page-2", "旧主题", hint = "旧提示"),
            mainPage(listOf(row(4, "屏蔽丁"), row(5, "屏蔽戊")), 3, "page-3", "中间主题", disabled = 1, hint = "中间提示"),
            mainPage(listOf(row(6, "可见甲"), row(7, "可见乙"), row(8, "可见丙")), 3, "still-more", "精选评论",
                disabled = 1, hint = "禁止评论", foldText = "查看折叠评论"),
        )
        val requests = listOf(
            grpcProto(1 to 123, 2 to 1, 9 to 2),
            grpcProto(1 to 123, 2 to 1, 9 to 2, 10 to grpcProto(2 to "page-2")),
            grpcProto(1 to 123, 2 to 1, 9 to 2, 10 to grpcProto(2 to "page-3")),
        )
        val calls = mutableListOf<String>()
        val prefs = AppPreferences(setting = JsonObject(mapOf("banWordForReply" to JsonPrimitive("屏蔽"))))
        val page = mainApi(responses, requests, calls).load(prefs, 123, 1, 1, 0, null, null, 0, null, null)

        assertEquals(listOf("6", "7", "8"), page.rows.map { it.string("rpid_str") })
        assertEquals(3L, page.count)
        assertEquals("精选评论", page.replyTitle)
        assertTrue(page.inputDisabled)
        assertEquals("禁止评论", page.rootText)
        assertEquals("查看折叠评论", page.foldText)
        assertNull(page.foldTitle)
        assertNull(page.nextOffset)
        assertFalse(page.hasMore)
        assertEquals(listOf("MainList", "MainList", "MainList"), calls)
    }

    @Test fun mainCountsVisiblePinnedReplyTowardPaginationEnd() = runBlocking {
        fun row(id: Long, text: String) = grpcProto(2 to id, 6 to 10, 12 to grpcProto(1 to text))
        val response = mainPage(listOf(row(2, "普通评论")), 2, "must-not-fetch", "精选评论", pinned = row(1, "置顶评论"))
        val calls = mutableListOf<String>()
        val page = mainApi(listOf(response), listOf(grpcProto(1 to 123, 2 to 1, 9 to 2)), calls)
            .load(AppPreferences(), 123, 1, 1, 0, null, null, 0, null, null)

        assertEquals(listOf("1", "2"), page.rows.map { it.string("rpid_str") })
        assertEquals(2L, page.count)
        assertNull(page.nextOffset)
        assertFalse(page.hasMore)
        assertEquals(listOf("MainList"), calls)
    }
}
