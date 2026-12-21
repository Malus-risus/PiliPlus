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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.InflaterInputStream

internal data class LiveChat(val name: String, val text: String, val color: Int = 0xffffff)

/** Bilibili's 16-byte websocket header; protover=2 requests supported zlib packets. */
internal class LiveDanmakuClient(private val repository: BiliRepository, private val roomId: Long, private val scope: CoroutineScope) : Closeable {
    private val client = OkHttpClient.Builder().readTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS).build()
    private val mutableMessages = MutableSharedFlow<LiveChat>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val mutableStatus = MutableStateFlow("连接弹幕中")
    val messages: SharedFlow<LiveChat> = mutableMessages
    val status: StateFlow<String> = mutableStatus
    private var socket: WebSocket? = null
    private var heartbeat: Job? = null
    private var reconnect: Job? = null
    @Volatile private var closed = false

    suspend fun connect() {
        if (closed) return
        val token = repository.api.get("https://api.live.bilibili.com/xlive/web-room/v1/index/getDanmuInfo", mapOf("id" to roomId, "web_location" to 444.8), wbi = true)
        val host = token.objects("host_list").firstOrNull() ?: error("未获取到直播弹幕服务器")
        val url = "wss://${host.text("host")}:${host.number("wss_port", 443)}/sub"
        val headers = repository.api.mediaHeaders(url, "https://live.bilibili.com/$roomId")
        val cookie = repository.api.mediaHeaders("https://live.bilibili.com/$roomId")
            .entries.firstOrNull { it.key.equals("cookie", true) }?.value.orEmpty()
        val buvid = cookie.split(';').firstOrNull { it.trim().startsWith("buvid3=") }?.trim()?.removePrefix("buvid3=").orEmpty()
        val uid = try { repository.api.get("/x/web-interface/nav").number("mid") } catch (error: Exception) { if (error is CancellationException) throw error; 0L }
        val authentication = buildJsonObject {
            put("uid", uid); put("roomid", roomId); put("protover", 2); put("platform", "web"); put("type", 2); put("key", token.text("token"))
            if (buvid.isNotBlank()) put("buvid", buvid)
        }.toString().encodeToByteArray()
        val request = Request.Builder().url(url).apply { headers.forEach { (name, value) -> header(name, value) } }.build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (closed) { webSocket.close(1000, "离开直播间"); return }
                webSocket.send(packet(7, authentication).toByteString())
                heartbeat?.cancel()
                heartbeat = scope.launch { while (isActive && !closed) { webSocket.send(packet(2, "[object Object]".encodeToByteArray()).toByteString()); delay(30_000) } }
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (bytes.size > 8 * 1024 * 1024) return
                try { consume(bytes.toByteArray(), 0) } catch (error: Exception) { mutableStatus.value = "弹幕数据异常：${error.message.orEmpty()}" }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { scheduleReconnect(t.message ?: "网络中断") }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { if (!closed) scheduleReconnect(reason) }
        })
    }
    private fun scheduleReconnect(reason: String) {
        if (closed) return
        mutableStatus.value = "弹幕连接中断，正在重连：$reason"
        heartbeat?.cancel(); reconnect?.cancel()
        reconnect = scope.launch {
            var wait = 2000L
            while (isActive && !closed) {
                delay(wait)
                try { connect(); return@launch }
                catch (error: Exception) { if (error is CancellationException) throw error; mutableStatus.value = error.message ?: "弹幕重连失败"; wait = (wait * 2).coerceAtMost(30_000) }
            }
        }
    }
    private fun packet(operation: Int, body: ByteArray): ByteArray = ByteBuffer.allocate(16 + body.size).order(ByteOrder.BIG_ENDIAN)
        .putInt(16 + body.size).putShort(16).putShort(1).putInt(operation).putInt(1).put(body).array()
    private fun inflate(bytes: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        InflaterInputStream(ByteArrayInputStream(bytes)).use { input ->
            val chunk = ByteArray(8192)
            while (true) { val count = input.read(chunk); if (count < 0) break; require(output.size() + count <= 8 * 1024 * 1024) { "弹幕压缩包过大" }; output.write(chunk, 0, count) }
        }
        return output.toByteArray()
    }
    private fun consume(bytes: ByteArray, depth: Int) {
        require(depth <= 4) { "弹幕压缩层级过深" }
        var offset = 0
        while (offset + 16 <= bytes.size) {
            val buffer = ByteBuffer.wrap(bytes, offset, bytes.size - offset).order(ByteOrder.BIG_ENDIAN)
            val length = buffer.int; val header = buffer.short.toInt() and 0xffff; val version = buffer.short.toInt() and 0xffff; val operation = buffer.int
            require(header >= 16 && length >= header && length <= bytes.size - offset) { "弹幕包头错误" }
            val body = bytes.copyOfRange(offset + header, offset + length)
            when {
                version == 2 -> consume(inflate(body), depth + 1)
                operation == 8 -> {
                    val result = Json.parseToJsonElement(body.decodeToString()).jsonObject
                    mutableStatus.value = if (result.number("code") == 0L) "弹幕已连接" else "弹幕认证失败 ${result.number("code")}"
                }
                operation == 3 && body.size >= 4 -> mutableStatus.value = "弹幕已连接 · 人气 ${ByteBuffer.wrap(body).int}"
                operation == 5 -> {
                    val message = Json.parseToJsonElement(body.decodeToString()).jsonObject
                    val command = message.text("cmd")
                    if (command.startsWith("DANMU_MSG")) {
                        val info = message["info"] as? JsonArray
                        if (info != null) {
                            val user = info.getOrNull(2) as? JsonArray
                            val appearance = info.getOrNull(0) as? JsonArray
                            mutableMessages.tryEmit(LiveChat((user?.getOrNull(1) as? JsonPrimitive)?.contentOrNull ?: "观众", (info.getOrNull(1) as? JsonPrimitive)?.contentOrNull.orEmpty(), (appearance?.getOrNull(3) as? JsonPrimitive)?.intOrNull ?: 0xffffff))
                        }
                    } else if (command == "PREPARING") mutableStatus.value = "主播已下播"
                    else if (command == "LIVE") mutableStatus.value = "主播已开播，请刷新播放地址"
                }
            }
            offset += length
        }
    }
    override fun close() {
        closed = true; heartbeat?.cancel(); reconnect?.cancel(); socket?.close(1000, "离开直播间")
        client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown()
    }
}
