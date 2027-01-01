package com.example.piliplus.feature.player

import com.example.piliplus.core.network.BiliApiClient
import com.example.piliplus.core.network.BiliHttp
import com.example.piliplus.core.data.grpcVarint
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.example.piliplus.core.data.BiliGrpc
import com.example.piliplus.core.data.grpcProto as listenerProto

// Field numbers follow lib/grpc/bilibili/app/listener/v1.pb.dart.
internal class ListenerMessage(bytes: ByteArray) {
    private val fields = mutableMapOf<Int, MutableList<Any>>()
    init {
        val reader = DanmakuCodec.Reader(bytes)
        while (!reader.finished) {
            val tag = reader.varint()
            require(tag in 8..0xffffffffL) { "无效音频字段" }
            val key = tag.toInt() ushr 3
            val value: Any = when (val wire = tag.toInt() and 7) {
                0 -> reader.varint()
                2 -> reader.bytes()
                else -> { reader.skip(wire); continue }
            }
            fields.getOrPut(key) { mutableListOf() }.add(value)
        }
    }

    fun number(key: Int) = fields[key]?.lastOrNull() as? Long ?: 0L
    fun bytes(key: Int) = fields[key].orEmpty().filterIsInstance<ByteArray>()
    fun text(key: Int) = bytes(key).lastOrNull()?.decodeToString().orEmpty()
    fun child(key: Int) = bytes(key).lastOrNull()?.let(::ListenerMessage)
    fun children(key: Int) = bytes(key).map(::ListenerMessage)
    fun firstChild(key: Int) = bytes(key).firstOrNull()?.let(::ListenerMessage)
    fun subId(): Long {
        val packed = bytes(4).firstOrNull { it.isNotEmpty() } ?: return number(4)
        return DanmakuCodec.Reader(packed).varint()
    }
}

internal data class AuItem(val oid: Long, val subId: Long, val detail: JsonObject, val mainKey: String? = null) {
    val url get() = "${BiliHttp.baseUrl}/audio/au$oid"
    val playItem get() = auPlayItem(oid, subId)
    val stat get() = detail["stat"] as? JsonObject
}

internal fun auPlayItem(oid: Long, subId: Long = oid): ByteArray {
    require(oid > 0 && subId > 0) { "此音频链接缺少有效的 AU 编号" }
    // subId is a packed repeated int64.
    return listenerProto(1 to 3, 3 to oid, 4 to grpcVarint(subId))
}

internal data class AuPage(val items: List<AuItem>, val prev: String?, val next: String?)

internal fun auPage(reply: ListenerMessage, mainKey: String? = null): AuPage {
    val pagination = reply.child(7)
    val items = reply.bytes(4).mapNotNull { bytes ->
        val value = ListenerMessage(bytes)
        val item = value.child(1) ?: return@mapNotNull null
        val oid = item.number(3)
        if (item.number(1) != 3L || oid <= 0) return@mapNotNull null
        val arc = value.child(2) ?: return@mapNotNull null
        val owner = value.child(4)
        val stats = value.child(5)
        val mv = value.child(11)
        val partMessages = value.children(3)
        val firstPart = partMessages.firstOrNull()
        val parts = partMessages.mapNotNull { part ->
            val partSubId = part.number(2)
            if (partSubId <= 0) return@mapNotNull null
            buildJsonObject {
                put("oid", part.number(1).takeIf { it > 0 } ?: oid)
                put("subId", partSubId)
                put("title", part.text(3))
                put("duration", part.number(4))
                put("page", part.number(5))
            }
        }
        val subId = item.subId().takeIf { it > 0 } ?: firstPart?.number(2)?.takeIf { it > 0 } ?: oid
        AuItem(oid, subId, buildJsonObject {
            put("title", arc.text(2)); put("pic", https(arc.text(3))); put("desc", arc.text(4))
            put("duration", arc.number(5)); put("pubdate", arc.number(8)); put("displayedOid", arc.text(9))
            put("copyright", arc.number(10))
            putJsonObject("owner") {
                put("mid", owner?.number(1)); put("name", owner?.text(2)); put("face", owner?.text(3))
            }
            if (stats != null) putJsonObject("stat") {
                listOf("like", "coin", "favorite", "reply", "share", "view", "hasLike", "hasCoin", "hasFav")
                    .forEachIndexed { index, name -> put(name, stats.number(index + 1)) }
            }
            if (mv != null) { put("mvAid", mv.number(3)); put("mvCid", mv.subId()) }
            if (parts.isNotEmpty()) put("parts", buildJsonArray { parts.forEach { add(it) } })
        }, mainKey)
    }
    return AuPage(items, pagination?.text(2)?.takeIf { it.isNotBlank() && reply.number(2) == 0L },
        pagination?.text(1)?.takeIf { it.isNotBlank() && reply.number(3) == 0L })
}

internal fun auSource(item: AuItem, reply: ListenerMessage): PlaybackSource {
    val info = reply.firstChild(4)?.child(2) ?: error(reply.text(3).ifBlank { "无法获取播放地址" })
    val dash = info.child(5)
    val durl = info.child(4)?.firstChild(1)
    val tracks = (dash?.bytes(3)?.map(::ListenerMessage) ?: listOfNotNull(durl)).mapNotNull { audio ->
        val urlKey = if (dash != null) 2 else 6
        val urls = (listOf(audio.text(urlKey)) + audio.bytes(urlKey + 1).map { it.decodeToString() })
            .map(::https).filter { it.toHttpUrlOrNull()?.scheme == "https" }.distinct()
        val url = urls.firstOrNull() ?: return@mapNotNull null
        DashTrack(audio.number(1).toInt(), url, urls.drop(1), if (dash != null) audio.text(5) else "",
            if (dash != null) audio.text(6) else "", audio.number(4), 0, 0, "", "", "")
    }
    require(tracks.isNotEmpty()) { info.text(12).ifBlank { reply.text(3).ifBlank { "无法获取播放地址" } } }
    val duration = info.number(10).takeIf { it > 0 } ?: durl?.number(2)?.takeIf { it > 0 }
        ?: (dash?.number(1)?.takeIf { it > 0 } ?: item.detail.number("duration")) * 1000
    return PlaybackSource("", item.oid, title = item.detail.text("title"), cover = item.detail.text("pic"),
        durationMs = duration, video = emptyList(), audio = tracks, ownerName = item.detail.obj("owner").text("name"))
}

internal class AudioListenerRepository(api: BiliApiClient, buvid: suspend () -> String) {
    private val grpc = BiliGrpc(api, buvid)
    private val args = listenerProto(1 to 80, 3 to 4048, 4 to 2, 5 to 1)

    suspend fun playlist(oid: Long, memberId: Long?, order: Int, cursor: String? = null, mainKey: String? = null): AuPage {
        val anchor = if (cursor == null) auPlayItem(oid) else byteArrayOf()
        return auPage(request("Playlist", listenerProto(
            1 to if (cursor != null) null else if (memberId == null) 3 else 1,
            2 to (memberId ?: oid), 3 to anchor, 5 to args, 7 to listenerProto(1 to order),
            8 to listenerProto(1 to 20, 2 to cursor),
        )), mainKey)
    }

    suspend fun play(oid: Long, subId: Long) = request("PlayURL", listenerProto(1 to auPlayItem(oid, subId), 2 to args))
    suspend fun like(item: AuItem, liked: Boolean) = request("ThumbUp", listenerProto(1 to item.playItem, 2 to if (liked) 0 else 1)).text(1)
    suspend fun coin(item: AuItem, count: Int, like: Boolean) = request("CoinAdd", listenerProto(1 to item.playItem, 2 to count, 3 to if (like) 1 else 0))
    suspend fun triple(item: AuItem) = request("TripleLike", listenerProto(1 to item.playItem)).number(3) != 0L

    private suspend fun request(method: String, data: ByteArray) =
        ListenerMessage(grpc.request("bilibili.app.listener.v1.Listener", method, data))
}
