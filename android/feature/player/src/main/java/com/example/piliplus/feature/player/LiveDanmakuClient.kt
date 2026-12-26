package com.example.piliplus.feature.player

import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.*
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.InflaterInputStream

internal data class LiveChat(val name: String, val text: String, val color: Int = 0xffffff, val uid: Long = 0, val mode: Int = 1, val id: Long = 0)
internal data class LivePacket(val operation: Int, val body: ByteArray)

internal object LiveDanmakuCodec {
    private const val MAX_BYTES = 8 * 1024 * 1024

    fun packet(operation: Int, body: ByteArray): ByteArray {
        require(body.size <= MAX_BYTES - 16) { "弹幕包过大" }
        return ByteBuffer.allocate(16 + body.size).order(ByteOrder.BIG_ENDIAN)
            .putInt(16 + body.size).putShort(16).putShort(1).putInt(operation).putInt(1).put(body).array()
    }

    fun decode(bytes: ByteArray): List<LivePacket> {
        val packets = ArrayList<LivePacket>()
        var decodedBytes = 0
        fun read(data: ByteArray, depth: Int) {
            require(depth <= 4 && data.size <= MAX_BYTES) { "弹幕压缩包过大或层级过深" }
            var offset = 0
            while (offset < data.size) {
                require(data.size - offset >= 16) { "截断的弹幕包头" }
                val buffer = ByteBuffer.wrap(data, offset, data.size - offset).order(ByteOrder.BIG_ENDIAN)
                val length = buffer.int
                val header = buffer.short.toInt() and 0xffff
                val version = buffer.short.toInt() and 0xffff
                val operation = buffer.int
                require(header >= 16 && length >= header && length <= data.size - offset) { "弹幕包头错误" }
                val body = data.copyOfRange(offset + header, offset + length)
                if (version == 2) read(inflate(body), depth + 1) else {
                    require(version in 0..1) { "不支持的弹幕压缩格式" }
                    decodedBytes += body.size
                    require(decodedBytes <= MAX_BYTES) { "弹幕包过大" }
                    packets += LivePacket(operation, body)
                }
                offset += length
            }
        }
        read(bytes, 0)
        return packets
    }

    private fun inflate(bytes: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        InflaterInputStream(ByteArrayInputStream(bytes)).use { input ->
            val chunk = ByteArray(8192)
            while (true) {
                val count = input.read(chunk)
                if (count < 0) break
                require(output.size() + count <= MAX_BYTES) { "弹幕压缩包过大" }
                output.write(chunk, 0, count)
            }
        }
        return output.toByteArray()
    }
}

internal fun liveChat(message: JsonObject): LiveChat? {
    if (!message.text("cmd").startsWith("DANMU_MSG")) return null
    val info = message["info"] as? JsonArray ?: return null
    val text = (info.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) ?: return null
    val appearance = info.getOrNull(0) as? JsonArray
    val legacyUser = info.getOrNull(2) as? JsonArray
    val content = appearance?.getOrNull(15) as? JsonObject
    val user = content?.obj("user")
    val extra = (content?.get("extra") as? JsonPrimitive)?.contentOrNull?.let {
        runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull()
    }
    val color = (extra?.get("color") as? JsonPrimitive)?.longOrNull
        ?: (appearance?.getOrNull(3) as? JsonPrimitive)?.longOrNull ?: 0xffffff
    val mode = (extra?.get("mode") as? JsonPrimitive)?.longOrNull
        ?: (appearance?.getOrNull(1) as? JsonPrimitive)?.longOrNull ?: 1
    return LiveChat(
        user?.obj("base")?.text("name")?.takeIf(String::isNotBlank)
            ?: (legacyUser?.getOrNull(1) as? JsonPrimitive)?.contentOrNull ?: "观众",
        text, color.takeIf { it in 0..0xffffff }?.toInt() ?: 0xffffff,
        user?.number("uid")?.takeIf { it > 0 } ?: (legacyUser?.getOrNull(0) as? JsonPrimitive)?.longOrNull ?: 0,
        mode.takeIf { it in listOf(1L, 4L, 5L) }?.toInt() ?: 1,
        extra?.text("id_str")?.toLongOrNull() ?: 0,
    )
}

/** protover=2 requests zlib; callbacks from a replaced socket cannot alter the new connection. */
internal class LiveDanmakuClient(private val repository: BiliRepository, private val roomId: Long, private val scope: CoroutineScope) : Closeable {
    private val client = OkHttpClient.Builder().readTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS).build()
    private val mutableMessages = MutableSharedFlow<LiveChat>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val mutableEvents = MutableSharedFlow<JsonObject>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val mutableStatus = MutableStateFlow("连接弹幕中")
    val messages: SharedFlow<LiveChat> = mutableMessages
    val events: SharedFlow<JsonObject> = mutableEvents
    val status: StateFlow<String> = mutableStatus
    private var socket: WebSocket? = null
    private var heartbeat: Job? = null
    private var reconnect: Job? = null
    private var hostIndex = 0
    @Volatile private var generation = 0
    @Volatile private var closed = false

    suspend fun connect() {
        try { open() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { scheduleReconnect(failure.message ?: "网络中断") }
    }

    private suspend fun open() {
        if (closed) return
        val token = repository.liveDanmakuToken(roomId)
        val hosts = token.objects("host_list")
        require(hosts.isNotEmpty() && token.text("token").isNotBlank()) { "未获取到直播弹幕服务器" }
        val host = hosts[hostIndex % hosts.size]
        val url = "wss://${host.text("host")}:${host.number("wss_port", 443)}/sub"
        val headers = repository.api.mediaHeaders(url, "https://live.bilibili.com/$roomId")
        val cookie = repository.api.mediaHeaders("https://live.bilibili.com/$roomId")
            .entries.firstOrNull { it.key.equals("cookie", true) }?.value.orEmpty()
        val buvid = cookie.split(';').firstOrNull { it.trim().startsWith("buvid3=") }?.trim()?.removePrefix("buvid3=").orEmpty()
        val uid = try { repository.nav().number("mid") }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { 0L }
        if (closed) return
        val authentication = buildJsonObject {
            put("uid", uid); put("roomid", roomId); put("protover", 2); put("platform", "web"); put("type", 2); put("key", token.text("token"))
            if (buvid.isNotBlank()) put("buvid", buvid)
        }.toString().encodeToByteArray()
        val request = Request.Builder().url(url).apply { headers.forEach { (name, value) -> header(name, value) } }.build()
        val ready = CompletableDeferred<Unit>()
        val disconnected = CompletableDeferred<IOException>()
        val attempt = ++generation
        heartbeat?.cancel(); socket?.cancel()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            fun active() = !closed && attempt == generation
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!active()) { webSocket.cancel(); return }
                if (!webSocket.send(LiveDanmakuCodec.packet(7, authentication).toByteString())) ready.completeExceptionally(IOException("弹幕认证发送失败"))
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (!active()) return
                if (bytes.size > 8 * 1024 * 1024) { mutableStatus.value = "弹幕包过大"; return }
                try {
                    for (packet in LiveDanmakuCodec.decode(bytes.toByteArray())) when (packet.operation) {
                        8 -> {
                            val result = Json.parseToJsonElement(packet.body.decodeToString()).jsonObject
                            if (result.number("code") != 0L) { ready.completeExceptionally(IOException("弹幕认证失败 ${result.number("code")}")); webSocket.cancel() }
                            else {
                                ready.complete(Unit)
                                mutableStatus.value = "弹幕已连接"
                                heartbeat?.cancel()
                                heartbeat = scope.launch {
                                    while (isActive && active()) {
                                        if (!webSocket.send(LiveDanmakuCodec.packet(2, "[object Object]".encodeToByteArray()).toByteString())) {
                                            disconnected.complete(IOException("心跳发送失败")); webSocket.cancel(); break
                                        }
                                        delay(30_000)
                                    }
                                }
                            }
                        }
                        3 -> if (packet.body.size >= 4) mutableStatus.value = "弹幕已连接 · 人气 ${ByteBuffer.wrap(packet.body).int}"
                        5 -> {
                            val message = Json.parseToJsonElement(packet.body.decodeToString()).jsonObject
                            liveChat(message)?.let(mutableMessages::tryEmit)
                            mutableEvents.tryEmit(message)
                            when (message.text("cmd")) {
                                "PREPARING" -> mutableStatus.value = "主播已下播"
                                "LIVE" -> mutableStatus.value = "主播已开播，请刷新播放地址"
                            }
                        }
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { mutableStatus.value = "弹幕数据异常：${failure.message.orEmpty()}" }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val failure = IOException(t.message ?: "网络中断", t)
                ready.completeExceptionally(failure); disconnected.complete(failure)
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, reason) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                val failure = IOException(reason.ifBlank { "弹幕连接已关闭" })
                ready.completeExceptionally(failure); disconnected.complete(failure)
            }
        })
        try {
            if (withTimeoutOrNull(20_000) { ready.await(); true } != true) throw IOException("弹幕认证超时")
            // Keep the connection job alive so a failure immediately after authentication cannot lose its retry.
            throw disconnected.await()
        } finally {
            if (attempt == generation) { generation++; heartbeat?.cancel(); socket?.cancel(); socket = null }
        }
    }

    @Synchronized
    private fun scheduleReconnect(reason: String) {
        if (closed || reconnect?.isActive == true) return
        mutableStatus.value = "弹幕连接中断，正在重连：$reason"
        heartbeat?.cancel()
        reconnect = scope.launch {
            var wait = 2000L
            while (isActive && !closed) {
                delay(wait)
                hostIndex = if (hostIndex == Int.MAX_VALUE) 0 else hostIndex + 1
                try { open(); return@launch }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { mutableStatus.value = failure.message ?: "弹幕重连失败"; wait = (wait * 2).coerceAtMost(30_000) }
            }
        }
    }

    override fun close() {
        closed = true; generation++; heartbeat?.cancel(); reconnect?.cancel(); socket?.cancel()
        client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown()
    }
}
