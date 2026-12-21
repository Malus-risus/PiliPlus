package com.example.piliplus.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

internal data class AudioPlaybackState(
    val detail: JsonObject? = null,
    val source: PlaybackSource? = null,
    val artworkBytes: ByteArray? = null,
    val loading: Boolean = true,
    val error: String? = null,
)

internal class AudioPlaybackViewModel(private val repository: BiliRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(AudioPlaybackState())
    val state = mutableState.asStateFlow()
    private var request: Job? = null
    private var artworkRequest: Job? = null
    private var metadataKey = ""
    private var artworkKey = ""

    fun load(bvid: String, cid: Long, quality: Int, force: Boolean = false) {
        request?.cancel()
        request = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            try {
                val metadata = state.value.detail?.takeIf { metadataKey == bvid && !force }
                    ?: repository.video(bvid)
                metadataKey = bvid
                val selected = cid.takeIf { it > 0 } ?: metadata.number("cid").takeIf { it > 0 }
                    ?: metadata.objects("pages").firstOrNull()?.number("cid") ?: 0
                require(selected > 0) { "视频缺少音频分P标识" }
                val (stream, info) = coroutineScope {
                    val stream = async { repository.playUrl(bvid, selected, quality) }
                    val info = async {
                        try { repository.playerInfo(bvid, selected) }
                        catch (error: Exception) { if (error is CancellationException) throw error; buildJsonObject {} }
                    }
                    stream.await() to info.await()
                }
                val source = PlaybackSource.parse(bvid, selected, metadata.text("title", bvid), metadata.text("pic"), stream, info)
                require(source.audio.isNotEmpty()) { "该视频没有独立音频轨道" }
                mutableState.update { it.copy(detail = metadata, source = source, loading = false, error = null) }
                loadArtwork(source.cover, force)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableState.update { it.copy(loading = false, error = error.message ?: "音频加载失败") }
            }
        }
    }

    private fun loadArtwork(url: String, force: Boolean) {
        if (url == artworkKey && !force) return
        artworkKey = url
        artworkRequest?.cancel()
        mutableState.update { it.copy(artworkBytes = null) }
        if (url.isBlank()) return
        artworkRequest = viewModelScope.launch {
            try {
                val bytes = repository.api.raw(https(url))
                mutableState.update { it.copy(artworkBytes = bytes) }
            } catch (error: Exception) { if (error is CancellationException) throw error }
        }
    }

    companion object {
        fun factory(repository: BiliRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = AudioPlaybackViewModel(repository) as T
        }
    }
}
