package com.example.piliplus.core.data

import com.example.piliplus.core.data.ReplyWire.blobs
import com.example.piliplus.core.data.ReplyWire.number
import com.example.piliplus.core.data.ReplyWire.text
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliHttp
import com.google.protobuf.UnknownFieldSet
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val IM_SERVICE = "bilibili.im.interface.v1.ImInterface"

data class ShareContact(val mid: Long, val name: String, val avatar: String)

class ShareGrpc(private val api: BiliApiClient, private val buvid: suspend () -> String) {
    suspend fun feedUnread(): Map<String, Long> {
        val response = BiliGrpc(api, buvid).request(IM_SERVICE, "GetTotalUnread", grpcProto(1 to 2, 2 to 1))
        return UnknownFieldSet.parseFrom(response).blobs(2).flatMap { feed ->
            UnknownFieldSet.parseFrom(feed).blobs(1)
        }.associate { bytes ->
            val entry = UnknownFieldSet.parseFrom(bytes)
            entry.text(1).orEmpty() to (entry.number(2) ?: 0L)
        }
    }

    suspend fun recent(): List<ShareContact> {
        val response = BiliGrpc(api, buvid).request(IM_SERVICE, "ShareList", grpcProto(1 to 5))
        currentCoroutineContext().ensureActive()
        return UnknownFieldSet.parseFrom(response).blobs(1).map { bytes ->
            val contact = UnknownFieldSet.parseFrom(bytes)
            ShareContact(contact.number(1) ?: 0L, contact.text(2).orEmpty(), contact.text(3).orEmpty())
        }
    }

    suspend fun share(sender: Long, receiver: Long, content: JsonObject, message: String): Boolean = try {
        val grpc = BiliGrpc(api.boundTo("${BiliHttp.appBaseUrl}/$IM_SERVICE/SendMsg"), buvid)
        suspend fun send(type: Int, body: JsonObject) {
            val msg = grpcProto(
                1 to sender, 2 to 1, 3 to receiver, 5 to type, 6 to body.toString(),
                8 to System.currentTimeMillis() / 1000, 12 to 0, 16 to 1,
            )
            val request = grpcProto(1 to msg, 5 to UUID.randomUUID().toString())
            UnknownFieldSet.parseFrom(grpc.request(IM_SERVICE, "SendMsg", request))
            currentCoroutineContext().ensureActive()
        }

        send(if ((content["source"] as? JsonPrimitive)?.isString == true) 14 else 7, content)
        if (message.isNotEmpty()) send(1, JsonObject(mapOf("content" to JsonPrimitive(message))))
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        false
    }
}
