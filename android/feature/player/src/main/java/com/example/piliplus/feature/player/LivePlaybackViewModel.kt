package com.example.piliplus.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class LiveStream(val uri: String, val format: String, val codec: String, val quality: Int, val qualities: List<Int>, val protocol: String = "") {
    val key: String get() = "$protocol/$format/$codec"
}

internal fun liveQualityLabel(quality: Int): String = when (quality) {
    80 -> "流畅"; 150 -> "高清"; 250 -> "超清"; 400 -> "蓝光"; 10000 -> "原画"
    15000 -> "2K"; 20000 -> "4K"; 25000 -> "4K 原画"; 30000 -> "杜比"; else -> quality.toString()
}

internal fun liveStreams(response: JsonObject): List<LiveStream> =
    response.obj("playurl_info").obj("playurl").objects("stream").flatMap { stream ->
        stream.objects("format").filter { it.text("format_name") in listOf("ts", "fmp4", "flv") }.flatMap { format ->
            format.objects("codec").flatMap { codec ->
                val quality = codec.number("current_qn").toInt()
                codec.objects("url_info").mapNotNull { host ->
                    if (host.text("host").isBlank() || codec.text("base_url").isBlank()) return@mapNotNull null
                    val uri = https(host.text("host") + codec.text("base_url") + host.text("extra"))
                    if (uri.toHttpUrlOrNull()?.scheme != "https") null else LiveStream(
                        uri, format.text("format_name"), codec.text("codec_name"), quality,
                        ((codec["accept_qn"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }.orEmpty() + quality).filter { it > 0 }.distinct(),
                        stream.text("protocol_name"),
                    )
                }
            }
        }
    }.distinctBy { it.key to it.uri }

internal data class LivePlaybackState(
    val info: JsonObject? = null,
    val roomId: Long = 0,
    val streams: List<LiveStream> = emptyList(),
    val qualityNames: Map<Int, String> = emptyMap(),
    val loading: Boolean = true,
    val error: String? = null,
    val chats: List<LiveChat> = emptyList(),
    val danmaku: List<Danmaku> = emptyList(),
    val status: String = "连接弹幕中",
    val message: String = "",
    val sending: Boolean = false,
    val accountMid: Long = 0,
    val title: String = "",
    val watched: String = "",
    val onlineCount: Long = 0,
    val notice: String? = null,
)

internal class LivePlaybackViewModel(private val repository: BiliRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(LivePlaybackState())
    val state = mutableState.asStateFlow()
    private var request: Job? = null
    private var metadataRoomId = 0L
    private var client: LiveDanmakuClient? = null
    private var clientRoomId = 0L
    private var chatJob: Job? = null
    private var viewerJob: Job? = null
    private var positionMs = 0L
    private var blockedWords: List<String> = emptyList()
    private var blockedUids: Set<Long> = emptySet()

    fun load(roomId: Long, quality: Int, force: Boolean = false, preferredStream: List<String> = emptyList(), onlyAudio: Boolean = false) {
        request?.cancel()
        request = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            try {
                require(roomId > 0) { "直播链接缺少有效的直播间编号" }
                val info = state.value.info?.takeIf { roomId == metadataRoomId && !force } ?: try { repository.liveInfo(roomId) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) { mutableState.update { it.copy(notice = failure.message ?: "直播信息加载失败") }; null }
                val resolved = info?.obj("room_info")?.number("room_id")?.takeIf { it > 0 } ?: roomId
                val response = repository.livePlayInfo(resolved, quality, onlyAudio)
                require(response.number("live_status", 1) == 1L) { "当前直播间未开播" }
                val streams = liveStreams(response).sortedBy { if (preferredStream.size == 3 &&
                    it.protocol == preferredStream[0] && it.format == preferredStream[1] && it.codec == preferredStream[2]) 0 else 1 }
                require(streams.isNotEmpty()) { "无法获取播放地址" }
                val actualRoom = response.number("room_id").takeIf { it > 0 } ?: resolved
                val names = response.obj("playurl_info").obj("playurl").objects("g_qn_desc").associate { it.number("qn").toInt() to it.text("desc") }
                if (info != null) metadataRoomId = roomId
                mutableState.update { it.copy(info = info, roomId = actualRoom, streams = streams, qualityNames = names,
                    title = info?.obj("room_info")?.text("title").orEmpty(), watched = info?.obj("watched_show")?.text("text_large").orEmpty(), loading = false, error = null) }
                startChat(actualRoom, force)
                loadViewer(actualRoom)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutableState.update { it.copy(loading = false, error = failure.message ?: "直播地址加载失败") } }
        }
    }

    private fun startChat(roomId: Long, force: Boolean) {
        if (clientRoomId == roomId && client != null && !force) return
        chatJob?.cancel(); client?.close()
        if (clientRoomId != roomId) mutableState.update { it.copy(chats = emptyList(), danmaku = emptyList()) }
        clientRoomId = roomId
        val connection = LiveDanmakuClient(repository, roomId, viewModelScope)
        client = connection
        chatJob = viewModelScope.launch {
            coroutineScope {
                launch { connection.messages.collect(::addChat) }
                launch { connection.status.collect { value -> mutableState.update { it.copy(status = value) } } }
                launch { connection.events.collect { message ->
                    when (message.text("cmd")) {
                        "ROOM_CHANGE" -> mutableState.update { it.copy(title = message.obj("data").text("title", it.title)) }
                        "WATCHED_CHANGE" -> mutableState.update { it.copy(watched = message.obj("data").text("text_large", it.watched)) }
                        "ONLINE_RANK_COUNT" -> mutableState.update { it.copy(onlineCount = message.obj("data").number("count")) }
                    }
                } }
                launch {
                    if (state.value.chats.isEmpty()) try {
                        val history = repository.liveDanmakuHistory(roomId).objects("room").mapNotNull {
                            val text = it.text("text").takeIf(String::isNotBlank) ?: return@mapNotNull null
                            LiveChat(it.text("nickname", "观众"), text, it.number("color", 0xffffff).toInt(), it.number("uid"))
                        }.filterNot { blocked(it) }
                        mutableState.update { it.copy(chats = (history + it.chats).takeLast(500)) }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { }
                }
                connection.connect()
            }
        }
    }

    private fun loadViewer(roomId: Long) {
        viewerJob?.cancel()
        viewerJob = viewModelScope.launch {
            try {
                val account = repository.nav()
                mutableState.update { it.copy(accountMid = account.number("mid")) }
                if (account.number("mid") <= 0) return@launch
                val info = repository.api.get("https://api.live.bilibili.com/xlive/web-room/v1/index/getInfoByUser",
                    mapOf("room_id" to roomId, "from" to 0, "not_mock_enter_effect" to 1, "web_location" to 444.8), wbi = true)
                val shield = info.obj("shield_info")
                blockedWords = (shield["keyword_list"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                blockedUids = shield.objects("shield_user_list").map { it.number("uid") }.toSet()
                mutableState.update {
                    val blockedIds = it.chats.filter(::blocked).map(LiveChat::id).toSet()
                    it.copy(chats = it.chats.filterNot(::blocked), danmaku = it.danmaku.filterNot { dm -> dm.id in blockedIds || blockedWords.any { word -> word.isNotBlank() && dm.text.contains(word) } })
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
        }
    }

    private fun blocked(chat: LiveChat): Boolean = chat.uid in blockedUids || blockedWords.any { it.isNotBlank() && chat.text.contains(it) }
    private fun addChat(chat: LiveChat) {
        if (blocked(chat)) return
        val visible = chat.copy(id = chat.id.takeIf { it > 0 } ?: System.nanoTime())
        val entry = Danmaku(visible.id, positionMs, chat.mode, chat.color, chat.text)
        mutableState.update { it.copy(chats = (it.chats + visible).takeLast(500), danmaku = (it.danmaku + entry).takeLast(500)) }
    }
    fun onPosition(value: Long) { positionMs = value }
    fun setMessage(value: String) = mutableState.update { it.copy(message = value) }
    fun sendDanmaku() {
        val current = state.value
        if (current.sending || current.message.isBlank()) return
        if (current.accountMid <= 0) { mutableState.update { it.copy(notice = "账号未登录") }; return }
        mutableState.update { it.copy(sending = true) }
        viewModelScope.launch {
            try {
                repository.api.post("https://api.live.bilibili.com/msg/send",
                    mapOf("roomid" to current.roomId, "msg" to current.message, "color" to 16777215, "mode" to 1, "fontsize" to 25,
                        "rnd" to System.currentTimeMillis() / 1000, "bubble" to 0, "room_type" to 0, "jumpfrom" to 0,
                        "reply_mid" to 0, "reply_attr" to 0, "replay_dmid" to "", "reply_type" to 0, "reply_uname" to "",
                        "statistics" to "{\"appId\":100,\"platform\":5}"),
                    query = repository.api.signWbi(mapOf("web_location" to 444.8)))
                mutableState.update { it.copy(message = if (it.message == current.message) "" else it.message) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutableState.update { it.copy(notice = failure.message ?: "发送失败") } }
            finally { mutableState.update { it.copy(sending = false) } }
        }
    }
    fun clearNotice() = mutableState.update { it.copy(notice = null) }
    fun dismissError() = mutableState.update { it.copy(error = null) }

    override fun onCleared() { client?.close(); super.onCleared() }

    companion object {
        fun factory(repository: BiliRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = LivePlaybackViewModel(repository) as T
        }
    }
}
