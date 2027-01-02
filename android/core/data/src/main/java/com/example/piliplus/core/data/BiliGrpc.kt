package com.example.piliplus.core.data

import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliHttp
import com.example.piliplus.core.network.NetworkSession
import com.example.piliplus.core.network.awaitResponse
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.Base64
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import com.google.protobuf.UnknownFieldSet

private fun ByteArrayOutputStream.varint(value: Long) {
    require(value >= 0)
    var rest = value
    while (rest >= 128) {
        write(rest.toInt() or 128)
        rest = rest ushr 7
    }
    write(rest.toInt())
}

fun grpcVarint(value: Long): ByteArray = ByteArrayOutputStream().apply { varint(value) }.toByteArray()

fun grpcProto(vararg fields: Pair<Int, Any?>): ByteArray {
    val output = ByteArrayOutputStream()
    for ((key, value) in fields) {
        if (value == null) continue
        if (value is Number) {
            output.varint(key * 8L)
            output.varint(value.toLong())
        } else {
            val data = if (value is String) value.encodeToByteArray() else value as ByteArray
            output.varint(key * 8L + 2)
            output.varint(data.size.toLong())
            output.write(data)
        }
    }
    return output.toByteArray()
}

fun grpcFrame(bytes: ByteArray): ByteArray {
    val gzip = bytes.size > 64
    val payload = if (gzip) ByteArrayOutputStream().apply {
        GZIPOutputStream(this).use { it.write(bytes) }
    }.toByteArray() else bytes
    return ByteArrayOutputStream().apply {
        DataOutputStream(this).use { it.writeBoolean(gzip); it.writeInt(payload.size); it.write(payload) }
    }.toByteArray()
}

private const val MAX_REPLY = 8 * 1024 * 1024

fun grpcPayload(frame: ByteArray): ByteArray {
    require(frame.size in 5..MAX_REPLY && frame[0].toInt() in 0..1 &&
        ByteBuffer.wrap(frame, 1, 4).int == frame.size - 5) { "无效gRPC 响应" }
    if (frame[0].toInt() == 0) return frame.copyOfRange(5, frame.size)
    return GZIPInputStream(frame.inputStream(5, frame.size - 5)).use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            require(output.size() + count <= MAX_REPLY) { "gRPC 响应过大" }
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }
}

private fun grpcError(bytes: ByteArray): Pair<Int?, String> {
    val details = UnknownFieldSet.parseFrom(bytes).getField(3).lengthDelimitedList.map { detail ->
        val value = UnknownFieldSet.parseFrom(detail).getField(2).lengthDelimitedList.last()
        UnknownFieldSet.parseFrom(value)
    }
    val code = details.firstOrNull()?.getField(1)?.varintList?.lastOrNull()?.toInt()
    return code to details.joinToString("\n") { status ->
        status.getField(2).lengthDelimitedList.lastOrNull()?.toStringUtf8().orEmpty()
    }
}

class BiliGrpc(private val api: BiliApiClient, private val buvid: suspend () -> String) {
    private val client by lazy { api.httpClient.newBuilder().followRedirects(false).build() }

    suspend fun request(service: String, method: String, data: ByteArray): ByteArray = withContext(Dispatchers.IO) {
        require(service == "bilibili.app.listener.v1.Listener" || service == "bilibili.main.community.reply.v1.Reply" ||
            service == DYNAMIC_SERVICE && (method == "LikeList" || method == "RepostList") ||
            service == "bilibili.im.interface.v1.ImInterface" && (method == "ShareList" || method == "SendMsg" || method == "GetTotalUnread") ||
            service == "bilibili.community.service.dm.v1.DM" && method == "DmSegMobile")
        require(method.isNotEmpty() && method.all { it.isLetterOrDigit() })
        val url = "${BiliHttp.appBaseUrl}/$service/$method"
        val session = api.session.bind(url)
        val device = session.buvidFor(url) ?: buvid()
        val key = session.accessKeyFor(url)?.takeIf(String::isNotBlank)
        fun binary(vararg fields: Pair<Int, Any?>) = Base64.getEncoder().encodeToString(grpcProto(*fields))
        val locale = grpcProto(1 to "zh", 2 to "Hans", 3 to "CN")
        val request = Request.Builder().url(url).tag(NetworkSession::class.java, session)
            .header("User-Agent", BiliApiClient.APP_USER_AGENT).header("grpc-encoding", "gzip")
            .header("gzip-accept-encoding", "gzip,identity").header("te", "trailers").header("buvid", device)
            .header("x-bili-gaia-vtoken", "").header("x-bili-aurora-zone", "").header("x-bili-exps-bin", "")
            .header("x-bili-trace-id", "11111111111111111111111111111111:1111111111111111:0:0")
            .header("bili-http-engine", "cronet").header("x-bili-network-bin", binary(1 to 1))
            .header("x-bili-locale-bin", binary(1 to locale, 2 to locale, 4 to "Asia/Shanghai"))
            .header("x-bili-fawkes-req-bin", binary(1 to "android_hd", 2 to "prod", 3 to UUID.randomUUID().toString().take(8)))
            .header("x-bili-device-bin", binary(1 to 5, 2 to 2001100, 3 to device, 4 to "android_hd", 5 to "android",
                7 to "master", 8 to "android", 9 to "android", 10 to "15", 13 to "2.0.1"))
            .header("x-bili-metadata-bin", binary(1 to key, 2 to "android_hd", 3 to "android", 4 to 2001100,
                5 to "master", 6 to device, 7 to "android"))
            .apply { if (key != null) header("authorization", "identify_v1 $key") }
            .post(grpcFrame(data).toRequestBody("application/grpc".toMediaType())).build()
        client.newCall(request).awaitResponse { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val source = response.body.source()
            require(!source.request(MAX_REPLY + 1L)) { "gRPC 响应过大" }
            val frame = source.readByteArray()
            val trailers = if (response.header("grpc-status") == null) response.trailers() else response.headers
            val status = trailers["grpc-status"]
            if (status != "0") {
                val detail = trailers["grpc-status-details-bin"] ?: response.header("grpc-status-details-bin")
                val (code, text) = detail?.let { runCatching {
                    grpcError(Base64.getDecoder().decode(it))
                }.getOrNull() } ?: (null to "")
                val message = text.takeIf(String::isNotBlank)
                    ?: trailers["grpc-message"] ?: response.header("grpc-message") ?: "grpc: $status"
                if (code != null) throw ApiException(code, message)
                error(message)
            }
            grpcPayload(frame)
        }
    }
}
