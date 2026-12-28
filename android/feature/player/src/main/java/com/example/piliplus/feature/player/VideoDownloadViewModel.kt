package com.example.piliplus.feature.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.example.piliplus.core.network.BiliRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject

internal data class VideoDownloadState(
    val open: Boolean = false,
    val items: List<VideoPlaylistItem> = emptyList(),
    val quality: Int = 127,
    val audioQuality: Int = 30251,
    val cachePlayInfo: Boolean = true,
    val cachedCids: Set<Long> = emptySet(),
    val busyCids: Set<Long> = emptySet(),
    val confirmAll: Boolean = false,
    val notice: String? = null,
)

@androidx.annotation.OptIn(UnstableApi::class)
internal class VideoDownloadViewModel(
    private val context: Context,
    private val repository: BiliRepository,
    private val videoDanmaku: VideoDanmakuRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(VideoDownloadState())
    val state = mutableState.asStateFlow()
    private var template: PlaybackSource? = null
    private var codecs: List<String> = emptyList()
    private val preparation = Mutex()

    init {
        viewModelScope.launch {
            OfflineDownloads.entries.collect { entries ->
                mutableState.update { it.copy(cachedCids = entries.map(OfflineDownload::cid).toSet()) }
            }
        }
    }

    fun show(source: PlaybackSource, items: List<VideoPlaylistItem>, preferences: PlayerPreferences, cachePlayInfo: Boolean) {
        template = source
        codecs = preferences.preferredCodecs.toList()
        mutableState.update { it.copy(open = true, items = items.toList(), quality = preferences.videoQuality, audioQuality = preferences.audioQuality, cachePlayInfo = cachePlayInfo) }
    }
    fun dismiss() = mutableState.update { it.copy(open = false, confirmAll = false) }
    fun setQuality(quality: Int) = mutableState.update { it.copy(quality = quality) }
    fun setAudioQuality(quality: Int) = mutableState.update { it.copy(audioQuality = quality) }
    fun setCachePlayInfo(enabled: Boolean) = mutableState.update { it.copy(cachePlayInfo = enabled) }
    fun requestAll() = mutableState.update { it.copy(confirmAll = true) }
    fun cancelAll() = mutableState.update { it.copy(confirmAll = false) }
    fun confirmAll() {
        cancelAll()
        state.value.items.forEach(::enqueue)
    }
    fun enqueue(item: VideoPlaylistItem) {
        val source = template ?: return
        val options = state.value
        if (item.cid in options.cachedCids || item.cid in options.busyCids) return
        val selectedCodecs = codecs.toList()
        mutableState.update { it.copy(busyCids = it.busyCids + item.cid) }
        viewModelScope.launch {
            try {
                preparation.withLock {
                    val metadata = if (item.bvid == source.bvid || item.episodeId != null) null else repository.video(item.bvid)
                    val bvid = metadata?.text("bvid")?.takeIf(String::isNotBlank) ?: item.bvid
                    val response = if (item.episodeId == null) repository.playUrl(bvid, item.cid, options.quality)
                        else repository.pgcPlayUrl(item.episodeId, item.cid, options.quality)
                    val info = if (options.cachePlayInfo && bvid.isNotBlank()) repository.playerInfo(bvid, item.cid) else buildJsonObject {}
                    val videoTitle = metadata?.text("title") ?: source.videoTitle
                    val cover = metadata?.text("pic") ?: source.cover
                    val media = PlaybackSource.parse(bvid, item.cid, videoTitle, cover, response, info, item.episodeId, source.seasonId).copy(
                        videoTitle = videoTitle, pageTitle = item.title,
                        sortKey = options.items.indexOf(item), ownerName = metadata?.obj("owner")?.text("name") ?: source.ownerName,
                        collectionId = source.collectionId, collectionTitle = source.collectionTitle, collectionCover = source.collectionCover,
                    )
                    OfflineDownloads.enqueue(context, repository, videoDanmaku, media, options.quality, options.audioQuality, selectedCodecs)
                    mutableState.update { it.copy(cachedCids = it.cachedCids + item.cid) }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutableState.update { it.copy(notice = failure.message ?: "缓存失败") } }
            finally { mutableState.update { it.copy(busyCids = it.busyCids - item.cid) } }
        }
    }
    fun clearNotice() = mutableState.update { it.copy(notice = null) }

    companion object {
        fun factory(context: Context, repository: BiliRepository, videoDanmaku: VideoDanmakuRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = VideoDownloadViewModel(context.applicationContext, repository, videoDanmaku) as T
        }
    }
}
