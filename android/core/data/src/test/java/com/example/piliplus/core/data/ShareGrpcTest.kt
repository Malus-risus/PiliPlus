package com.example.piliplus.core.data

import com.example.piliplus.core.network.AnonymousSession
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.NetworkSession
import com.google.protobuf.UnknownFieldSet
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class ShareGrpcTest {
    private val sender = 9007199254740993L
    private val receiver = 4294967297L
    private val live = JsonObject(mapOf("source" to JsonPrimitive("直播"), "sourceID" to JsonPrimitive("42")))
    private val started = System.currentTimeMillis() / 1000

    private fun client(
        method: String, session: NetworkSession = AnonymousSession, respond: (Request, ByteArray) -> Response,
    ): ShareGrpc {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("/bilibili.im.interface.v1.ImInterface/$method", request.url.encodedPath)
            val frame = Buffer().also { request.body!!.writeTo(it) }.readByteArray()
            respond(request, grpcPayload(frame))
        }.build()
        return ShareGrpc(BiliApiClient(session, http)) { "test-device" }
    }

    private fun Request.reply(payload: ByteArray = byteArrayOf(), status: Int = 0) =
        Response.Builder().request(this).protocol(Protocol.HTTP_2).code(200).message("OK")
            .header("grpc-status", status.toString()).body(grpcFrame(payload).toResponseBody()).build()

    @Test fun unreadUsesTheMessageFeedMapAndIgnoresPrivateTotals() = runBlocking {
        val api = client("GetTotalUnread") { request, bytes ->
            assertArrayEquals(byteArrayOf(8, 2, 16, 1), bytes)
            request.reply(grpcProto(1 to grpcProto(1 to 101), 2 to grpcProto(
                1 to grpcProto(1 to "sys_msg", 2 to receiver), 1 to grpcProto(1 to "reply", 2 to 8),
                1 to grpcProto(1 to "at"), 1 to grpcProto(1 to "like", 2 to 3),
            ), 4 to 123))
        }
        assertEquals(mapOf("sys_msg" to receiver, "reply" to 8L, "at" to 0L, "like" to 3L), api.feedUnread())
    }

    @Test fun recentRequestsFiveAndPreservesOrderAndDefaults() = runBlocking {
        val api = client("ShareList") { request, bytes ->
            assertEquals("test-device", request.header("buvid"))
            assertArrayEquals(byteArrayOf(8, 5), bytes)
            request.reply(grpcProto(
                1 to grpcProto(1 to receiver, 2 to "甲", 3 to "avatar", 4 to 1),
                1 to grpcProto(1 to 9), 2 to 0,
            ))
        }
        assertEquals(listOf(ShareContact(receiver, "甲", "avatar"), ShareContact(9, "", "")), api.recent())
    }

    @Test fun recentPropagatesErrors() {
        val api = client("ShareList") { request, _ -> request.reply(status = 2) }
        assertThrows(IllegalStateException::class.java) { runBlocking { api.recent() } }
    }

    private fun assertSend(bytes: ByteArray, type: Int, json: String): UUID {
        val request = UnknownFieldSet.parseFrom(bytes)
        val msg = UnknownFieldSet.parseFrom(request.getField(1).lengthDelimitedList.single())
        val timestamp = msg.getField(8).varintList.single()
        assertTrue(timestamp in started..(System.currentTimeMillis() / 1000))
        val id = UUID.fromString(request.getField(5).lengthDelimitedList.single().toStringUtf8())
        assertEquals(4, id.version())
        val expected = grpcProto(
            1 to sender, 2 to 1, 3 to receiver, 5 to type, 6 to json, 8 to timestamp, 12 to 0, 16 to 1,
        )
        assertArrayEquals(grpcProto(1 to expected, 5 to id.toString()), bytes)
        return id
    }

    @Test fun liveCardThenExactTextStayOnTheOriginalAccount() = runBlocking {
        fun account(key: String) = object : NetworkSession by AnonymousSession {
            override fun bind(url: String): NetworkSession = this
            override fun accessKeyFor(url: String) = key
            override suspend fun buvidFor(url: String) = "device-$key"
        }
        val first = account("fixture-a")
        var active: NetworkSession = first
        val session = object : NetworkSession by AnonymousSession {
            override fun bind(url: String) = active
        }
        val ids = mutableListOf<UUID>()
        val api = client("SendMsg", session) { request, bytes ->
            assertSame(first, request.tag(NetworkSession::class.java))
            assertTrue(request.header("authorization") == "identify_v1 fixture-a")
            assertEquals("device-fixture-a", request.header("buvid"))
            for ((header, field) in listOf("x-bili-device-bin" to 3, "x-bili-metadata-bin" to 6)) {
                val encoded = Base64.getDecoder().decode(request.header(header)!!)
                val value = UnknownFieldSet.parseFrom(encoded).getField(field).lengthDelimitedList.single()
                assertEquals("device-fixture-a", value.toStringUtf8())
            }
            ids += if (ids.isEmpty()) assertSend(bytes, 14, """{"source":"直播","sourceID":"42"}""")
            else assertSend(bytes, 1, """{"content":"  看\"直播\"\n "}""")
            active = account("fixture-b")
            request.reply(grpcProto(1 to 42))
        }
        assertTrue(api.share(sender, receiver, live, "  看\"直播\"\n "))
        assertEquals(2, ids.size)
        assertNotEquals(ids[0], ids[1])
    }

    @Test fun numericSourceUsesShareV2AndEmptyMessageSkipsText() = runBlocking {
        var calls = 0
        val api = client("SendMsg") { request, bytes ->
            calls++
            assertSend(bytes, 7, """{"source":14}""")
            request.reply()
        }
        assertTrue(api.share(sender, receiver, JsonObject(mapOf("source" to JsonPrimitive(14))), ""))
        assertEquals(1, calls)
    }

    @Test fun failedOrMalformedCardNeverSendsText() = runBlocking {
        for (status in listOf(2, 0)) {
            var calls = 0
            val api = client("SendMsg") { request, _ ->
                calls++
                if (status == 0) request.reply(byteArrayOf(8)) else request.reply(status = status)
            }
            assertFalse(api.share(sender, receiver, live, "附言"))
            assertEquals(1, calls)
        }
    }

    @Test fun whitespaceIsSentAndTextFailureReturnsFalse() = runBlocking {
        var calls = 0
        val api = client("SendMsg") { request, bytes ->
            if (++calls == 1) request.reply() else {
                assertSend(bytes, 1, """{"content":"  "}""")
                request.reply(status = 2)
            }
        }
        assertFalse(api.share(sender, receiver, live, "  "))
        assertEquals(2, calls)
    }

    @Test fun cancellationPropagatesAndStopsTheShare() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        var calls = 0
        val api = client("SendMsg") { request, bytes ->
            calls++
            assertSend(bytes, 14, live.toString())
            started.complete(Unit)
            release.await(10, TimeUnit.SECONDS)
            request.reply()
        }
        val result = CompletableDeferred<Throwable?>()
        val sending = launch {
            result.complete(runCatching { api.share(sender, receiver, live, "附言") }.exceptionOrNull())
        }
        try {
            withTimeout(5_000) { started.await() }
            withTimeout(2_000) { sending.cancelAndJoin() }
            assertTrue(result.await() is CancellationException)
            assertEquals(1, calls)
        } finally {
            release.countDown()
        }
    }
}
