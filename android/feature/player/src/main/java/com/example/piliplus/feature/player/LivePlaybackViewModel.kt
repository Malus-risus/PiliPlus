package com.example.piliplus.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

internal data class LiveStream(val uri: String, val format: String, val codec: String, val quality: Int, val qualities: List<Int>)

internal fun liveStreams(response: JsonObject): List<LiveStream> =
    response.obj("playurl_info").obj("playurl").objects("stream").flatMap { stream ->
        stream.objects("format").flatMap { format ->
            format.objects("codec").flatMap { codec ->
                codec.objects("url_info").map { host ->
                    LiveStream(
                        https(host.text("host") + codec.text("base_url") + host.text("extra")),
                        format.text("format_name"), codec.text("codec_name"),
                        codec.number("current_qn").toInt(),
                        (codec["accept_qn"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }.orEmpty(),
                    )
                }
            }
        }
    }.filter { it.format in listOf("ts", "fmp4", "flv") && it.uri.startsWith("https://") }
        .sortedWith(compareBy<LiveStream> { if (it.format == "ts") 0 else if (it.format == "fmp4") 1 else 2 }
            .thenBy { if (it.codec == "avc") 0 else 1 })

internal data class LivePlaybackState(
    val info: JsonObject? = null,
    val roomId: Long = 0,
    val streams: List<LiveStream> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

internal class LivePlaybackViewModel(private val repository: BiliRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(LivePlaybackState())
    val state = mutableState.asStateFlow()
    private var request: Job? = null
    private var metadataRoomId = 0L

    fun load(roomId: Long, quality: Int, force: Boolean = false) {
        request?.cancel()
        request = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            try {
                val info = state.value.info?.takeIf { roomId == metadataRoomId && !force }
                    ?: repository.liveInfo(roomId)
                metadataRoomId = roomId
                val resolved = info.obj("room_info").number("room_id").takeIf { it > 0 } ?: roomId
                mutableState.update { it.copy(info = info, roomId = resolved) }
                val response = repository.livePlayInfo(resolved, quality)
                require(response.number("live_status", 1) != 0L) { "直播间当前未开播" }
                val streams = liveStreams(response)
                require(streams.isNotEmpty()) { "当前直播没有可播放的 HLS/FLV 地址" }
                mutableState.update { it.copy(streams = streams, loading = false, error = null) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableState.update { it.copy(loading = false, error = error.message ?: "直播地址加载失败") }
            }
        }
    }

    companion object {
        fun factory(repository: BiliRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = LivePlaybackViewModel(repository) as T
        }
    }
}
