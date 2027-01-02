package com.example.piliplus.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.SettingsRepository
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

internal fun audioRepeatMode(value: Int): Int = value.takeIf { it in 0..3 } ?: 1

internal data class AudioPlaybackState(
    val detail: JsonObject? = null,
    val source: PlaybackSource? = null,
    val playlist: List<VideoPlaylistItem> = emptyList(),
    val au: AuItem? = null,
    val auPage: AuPage? = null,
    val order: Int = 1,
    val paging: Boolean = false,
    val notice: String? = null,
    val loading: Boolean = true,
    val error: String? = null,
)

internal class AudioPlaybackViewModel(private val repository: BiliRepository, private val listener: AudioListenerRepository? = null) : ViewModel() {
    private val mutableState = MutableStateFlow(AudioPlaybackState())
    val state = mutableState.asStateFlow()
    private var request: Job? = null
    private var pageRequest: Job? = null
    private var metadataKey = ""
    private var memberId: Long? = null
    private var anchor = 0L
    private val initialPosition = VideoStartPosition()
    val playbackIntent = VideoPlaybackIntent(true)
    var configuredSource: PlaybackSource? = null
        private set
    var lastOwnershipToken: String? = null
        private set

    fun onPlaybackAttached(token: String) { lastOwnershipToken = token }
    fun resolveStartPosition(previousPositionMs: Long?, media: PlaybackSource): Long =
        initialPosition.resolve(media.cid, previousPositionMs, 0, media.durationMs)
    fun onMediaConfigured(media: PlaybackSource, configuration: VideoPlaybackConfiguration, playWhenReady: Boolean) {
        initialPosition.consumeIfConfigured(media.cid, positionAccepted = true)
        configuredSource = media
        playbackIntent.onConfigured(configuration, playWhenReady)
    }

    fun load(bvid: String, cid: Long, quality: Int, force: Boolean = false, startMs: Long? = null, initialCid: Long? = cid) {
        initialPosition.capture(startMs)
        request?.cancel()
        request = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            try {
                val metadata = state.value.detail?.takeIf { metadataKey == bvid && !force }
                    ?: repository.video(bvid)
                mutableState.update { it.copy(detail = metadata) }
                metadataKey = bvid
                initialPosition.bindTarget(selectVideoCid(metadata, initialCid ?: 0, null))
                val selected = selectVideoCid(metadata, cid, null)
                require(selected > 0) { "视频缺少音频分P标识" }
                val (stream, info) = coroutineScope {
                    val stream = async { repository.playUrl(bvid, selected, quality) }
                    val info = async {
                        try { repository.playerInfo(bvid, selected) }
                        catch (error: Exception) { if (error is CancellationException) throw error; buildJsonObject {} }
                    }
                    stream.await() to info.await()
                }
                val source = PlaybackSource.parse(bvid, selected, metadata.text("title", bvid), metadata.text("pic"), stream, info).copy(
                    pageTitle = metadata.objects("pages").firstOrNull { it.number("cid") == selected }?.text("part").orEmpty().ifBlank { metadata.text("title", bvid) },
                    ownerName = metadata.obj("owner").text("name"),
                )
                require(source.audio.isNotEmpty()) { "该视频没有独立音频轨道" }
                val playlist = state.value.playlist.takeIf { items -> items.any { it.bvid == bvid && it.cid == selected } }
                    ?: videoPlaylist(metadata, source)
                mutableState.update { it.copy(detail = metadata, source = source, playlist = playlist, loading = false, error = null) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableState.update { it.copy(loading = false, error = error.message ?: "音频加载失败") }
            }
        }
    }

    fun audioHeaders(media: PlaybackSource, url: String) =
        repository.api.mediaHeaders(url, state.value.au?.url ?: "https://www.bilibili.com/video/${media.bvid}")

    fun loadAu(oid: Long, ownerId: Long? = null, startMs: Long? = null, force: Boolean = false, subId: Long? = null,
        mainKey: String? = null) {
        val service = requireNotNull(listener)
        initialPosition.capture(startMs)
        initialPosition.bindTarget(oid)
        if (anchor == 0L) anchor = oid
        memberId = ownerId?.takeIf { it > 0 }
        val selectedSubId = subId?.takeIf { it > 0 }
        request?.cancel()
        pageRequest?.cancel()
        request = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, paging = false, error = null) }
            try {
                require(oid > 0) { "此音频链接缺少有效的 AU 编号" }
                val cached = state.value.auPage?.takeIf { !force && it.items.any { song -> song.oid == oid } }
                val (page, reply) = coroutineScope {
                    val songs = async { cached ?: service.playlist(oid, memberId, state.value.order, mainKey = mainKey) }
                    val stream = async { service.play(oid, selectedSubId ?: cached?.items?.find { it.oid == oid }?.subId ?: oid) }
                    songs.await() to stream.await()
                }
                val current = page.items.firstOrNull { it.oid == oid } ?: error("播放列表中未找到该音频")
                val source = auSource(current, reply)
                val selected = selectedSubId?.let { current.copy(subId = it) } ?: current
                mutableState.update { it.copy(detail = current.detail, source = source, au = selected,
                    auPage = page, loading = false, error = null) }
                if (page.items.lastOrNull() == current) loadPage(false, mainKey = mainKey)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutableState.update { it.copy(loading = false, error = failure.message ?: "音频加载失败") } }
        }
    }

    fun loadPage(previous: Boolean, order: Int? = null, mainKey: String? = null) {
        val current = state.value
        val service = listener ?: return
        val page = current.auPage ?: return
        if (current.loading || current.paging || order == current.order) return
        val cursor = if (order != null) null else (if (previous) page.prev else page.next) ?: return
        pageRequest = viewModelScope.launch {
            mutableState.update { it.copy(paging = true) }
            try {
                val result = service.playlist(if (cursor == null) requireNotNull(current.au).oid else anchor,
                    memberId, order ?: current.order, cursor, mainKey)
                mutableState.update { state ->
                    val items = state.auPage?.items.orEmpty()
                    val merged = when {
                        order != null -> result.also { require(it.items.any { song -> song.oid == current.au?.oid }) { "播放列表中未找到该音频" } }
                        previous -> page.copy(items = (result.items + items).distinctBy(AuItem::oid), prev = result.prev.takeUnless { it == cursor })
                        else -> page.copy(items = (items + result.items).distinctBy(AuItem::oid), next = result.next.takeUnless { it == cursor })
                    }
                    state.copy(auPage = merged, order = order ?: state.order)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutableState.update { it.copy(notice = failure.message ?: "播放列表加载失败") } }
            finally { mutableState.update { it.copy(paging = false) } }
        }
    }

    fun removeSong(oid: Long) = mutableState.update { state ->
        val page = state.auPage
        if (page == null || state.au?.oid == oid) state
        else state.copy(auPage = page.copy(items = page.items.filterNot { it.oid == oid }))
    }

    fun clearNotice() = mutableState.update { it.copy(notice = null) }

    companion object {
        fun factory(repository: BiliRepository, settings: SettingsRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                AudioPlaybackViewModel(repository, AudioListenerRepository(repository.api, settings::deviceBuvid)) as T
        }
    }
}
