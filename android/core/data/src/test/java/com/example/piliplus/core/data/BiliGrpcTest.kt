package com.example.piliplus.core.data

import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BiliGrpcTest {
    @Test fun dynamicListsKeepTheirOwnCursorFieldsAndRejectUnrelatedRequests() = runBlocking {
        val calls = mutableListOf<Pair<String, ByteArray>>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = Buffer().also { request.body!!.writeTo(it) }
            calls += request.url.encodedPath to grpcPayload(body.readByteArray())
            Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
                .header("grpc-status", "0").body(grpcFrame(byteArrayOf()).toResponseBody()).build()
        }.build()
        val lists = DynamicListGrpc(BiliApiClient(client = client)) { "test-device" }
        val id = "9007199254740993"
        val last = 9007199254740995L
        lists.load(id, false, 1, null, null)
        lists.load(id, false, 2, last, "ignored")
        lists.load(id, true, 1, null, null)
        lists.load(id, true, 2, last, "next")
        assertEquals(listOf("LikeList", "LikeList", "RepostList", "RepostList").map {
            "/bilibili.app.dynamic.v2.Dynamic/$it"
        }, calls.map { it.first })
        assertArrayEquals(grpcProto(1 to id, 5 to 1), calls[0].second)
        assertArrayEquals(grpcProto(1 to id, 4 to last, 5 to 2), calls[1].second)
        assertArrayEquals(grpcProto(1 to id, 6 to 1), calls[2].second)
        assertArrayEquals(grpcProto(1 to id, 4 to "next", 6 to 1), calls[3].second)
    }

    @Test fun cancellingReplyLoadCancelsTheInFlightCallBeforeItReturns() = runBlocking {
        val started = CompletableDeferred<Call>()
        val release = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            started.complete(chain.call())
            release.await(10, TimeUnit.SECONDS)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_2).code(200).message("OK")
                .header("grpc-status", "0").body(grpcFrame(byteArrayOf()).toResponseBody()).build()
        }.build()
        val grpc = BiliGrpc(BiliApiClient(client = client)) { "test-device" }
        val job = async { grpc.request("bilibili.main.community.reply.v1.Reply", "MainList", byteArrayOf()) }
        try {
            val call = withTimeout(5_000) { started.await() }
            withTimeout(2_000) { job.cancelAndJoin() }
            assertTrue(call.isCanceled())
        } finally {
            release.countDown()
        }
    }

    @Test fun sharingAndDanmakuDoNotOpenOtherMethodsOrServices() {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected request") }.build()
        val grpc = BiliGrpc(BiliApiClient(client = client)) { error("Unexpected device lookup") }
        for ((service, method) in listOf(
            "bilibili.im.interface.v1.ImInterface" to "RemoveSession",
            "bilibili.im.interface.v1.Other" to "SendMsg",
            "bilibili.community.service.dm.v1.DM" to "DmView",
            "bilibili.app.dynamic.v2.Dynamic" to "DynSpace",
            "bilibili.app.dynamic.v2.Dynamic" to "LikeListExtra",
            "bilibili.app.dynamic.v2.Other" to "RepostList",
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { grpc.request(service, method, byteArrayOf()) }
            }
        }
    }

    private fun status(vararg details: ByteArray): String {
        val bytes = grpcProto(1 to 2, 2 to "UNKNOWN", *details.map { 3 to grpcProto(2 to it) }.toTypedArray())
        return Base64.getEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun request(detail: String, listener: Boolean = false, fallback: String? = "fallback") = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_2).code(200).message("OK")
                .header("grpc-status", "2").header("grpc-status-details-bin", detail)
                .apply { if (fallback != null) header("grpc-message", fallback) }
                .body(byteArrayOf().toResponseBody()).build()
        }.build()
        val grpc = BiliGrpc(BiliApiClient(client = client)) { "test-device" }
        if (listener) grpc.request("bilibili.app.listener.v1.Listener", "Playlist", byteArrayOf())
        else grpc.request("bilibili.main.community.reply.v1.Reply", "MainList", byteArrayOf())
    }

    @Test fun replyUsesFirstBusinessCodeAndJoinsAllMessages() {
        val detail = status(grpcProto(1 to 12061, 2 to "UNKNOWN : 12061 : 禁止评论"),
            grpcProto(1 to 12002, 2 to "补充说明"))
        val error = assertThrows(ApiException::class.java) { request(detail) }
        assertEquals(12061, error.code)
        assertEquals("UNKNOWN : 12061 : 禁止评论\n补充说明", error.message)
    }

    @Test fun replyKeepsCodeWithoutDetailMessage() {
        val error = assertThrows(ApiException::class.java) { request(status(grpcProto(1 to 12002))) }
        assertEquals(12002, error.code)
        assertEquals("fallback", error.message)
    }

    @Test fun listenerKeepsMessageAndDoesNotBorrowALaterCode() {
        val detail = status(grpcProto(2 to "UNKNOWN : -400 : 音频不可用"), grpcProto(1 to 12002, 2 to "请重试"))
        val error = assertThrows(IllegalStateException::class.java) { request(detail, listener = true) }
        assertEquals("UNKNOWN : -400 : 音频不可用\n请重试", error.message)
    }

    @Test fun malformedDetailsFallBackToGrpcMessageOrStatus() {
        val detail = status(grpcProto(1 to 12061, 2 to "禁止评论"), byteArrayOf(8))
        assertEquals("fallback", assertThrows(IllegalStateException::class.java) { request(detail) }.message)
        assertEquals("grpc: 2", assertThrows(IllegalStateException::class.java) {
            request("!", listener = true, fallback = null)
        }.message)
    }
}
