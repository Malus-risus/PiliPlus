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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** Persistent preferences are supplied by the app's data layer; screen controls can override them. */
data class PlayerPreferences(
    val videoQuality: Int = 127,
    val audioQuality: Int = 30251,
    val speed: Float = 1f,
    val longPressSpeed: Float = 3f,
    val preferredCodecs: List<String> = listOf("AVC", "AV1"),
    val backgroundPlay: Boolean = false,
    val autoPip: Boolean = false,
    val showDanmaku: Boolean = true,
    val danmakuOpacity: Float = 1f,
    val danmakuArea: Float = 0.5f,
    val danmakuFontScale: Float = 1f,
    val danmakuDurationMs: Long = 7000,
    val repeatMode: Int = 0,
    val autoPlay: Boolean = false,
    val speeds: List<Float> = DEFAULT_PLAYBACK_SPEEDS,
    val quickDoubleTap: Boolean = true,
    val seekStepSeconds: Int = 10,
    val relativeSlide: Boolean = false,
    val slideDuration: Int = 90,
    val slideVolumeBrightness: Boolean = true,
    val slideFullscreen: Boolean = true,
    val fullscreenGestureReverse: Boolean = false,
    val autoLongPressSpeed: Boolean = false,
    val controlsDurationMs: Long = 3000,
    val fullscreenMode: Int = 0,
    val showSeekPreview: Boolean = true,
    val coinWithLike: Boolean = false,
    val danmakuStaticDurationMs: Long = 4000,
    val danmakuFullscreenFontScale: Float = 1.2f,
    val danmakuLineHeight: Float = 1.6f,
    val danmakuStrokeWidth: Float = 1.5f,
    val danmakuBlockTypes: Set<Int> = emptySet(),
    val danmakuWeight: Int = 0,
    val danmakuStaticToScroll: Boolean = false,
    val danmakuFixedVelocity: Boolean = false,
    val danmakuMassive: Boolean = false,
    val danmakuFontWeight: Int = 5,
)

internal fun isPlaybackMedia(mediaId: String?, downloadId: String): Boolean =
    downloadId.isNotBlank() && (mediaId == downloadId || mediaId?.startsWith("$downloadId-") == true)

internal data class VideoPlaybackConfiguration(
    val mediaId: String,
    val videoQuality: Int,
    val audioQuality: Int,
    val preferredCodecs: List<String>,
)

/** Flutter keeps this intent for the detail entry, including after a manual pause. */
internal class VideoPlaybackIntent(initialAutoPlay: Boolean) {
    private var autoPlay = initialAutoPlay
    private var playUrlUnavailable = false
    private var configured: VideoPlaybackConfiguration? = null
    private var lastPlayWhenReady = false
    private var detachedPlayWhenReady: Boolean? = null

    fun onConfigurationRequested(configuration: VideoPlaybackConfiguration) {
        if (configured?.mediaId == configuration.mediaId && configured != configuration) {
            autoPlay = true
            playUrlUnavailable = false
        }
    }

    fun shouldPlay(configuration: VideoPlaybackConfiguration, currentMediaId: String?, playWhenReady: Boolean): Boolean {
        onConfigurationRequested(configuration)
        if (configured?.mediaId != configuration.mediaId) return autoPlay
        if (playUrlUnavailable) return false
        if (configured != configuration) return true
        return detachedPlayWhenReady ?: if (isPlaybackMedia(currentMediaId, configuration.mediaId)) playWhenReady else lastPlayWhenReady
    }

    fun onConfigured(configuration: VideoPlaybackConfiguration, playWhenReady: Boolean) {
        configured = configuration.copy(preferredCodecs = configuration.preferredCodecs.toList())
        lastPlayWhenReady = playWhenReady
        detachedPlayWhenReady = null
    }

    fun onPlayWhenReadyChanged(playWhenReady: Boolean) {
        if (playWhenReady) { autoPlay = true; playUrlUnavailable = false }
        lastPlayWhenReady = playWhenReady
    }

    fun onDetached(playWhenReady: Boolean) {
        lastPlayWhenReady = playWhenReady
        detachedPlayWhenReady = playWhenReady
    }

    fun onPlayUrlUnavailable() { autoPlay = false; playUrlUnavailable = true }
}

internal data class VideoPlaybackState(
    val detail: JsonObject? = null,
    val source: PlaybackSource? = null,
    val related: List<JsonObject> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val danmaku: List<Danmaku> = emptyList(),
    val subtitleCues: List<SubtitleCue> = emptyList(),
    val seekPreview: SeekPreviewData? = null,
    val notice: String? = null,
)

/** Network work and authoritative video state survive configuration changes in a navigation entry. */
internal class VideoPlaybackViewModel(private val repository: BiliRepository, initialAutoPlay: Boolean = false) : ViewModel() {
    private val mutableState = MutableStateFlow(VideoPlaybackState())
    val state = mutableState.asStateFlow()
    private var request: Job? = null
    private var metadataKey = ""
    private var relatedKey = ""
    private var relatedRequest: Job? = null
    private val initialPosition = VideoStartPosition()
    private var danmakuCid = 0L
    private val loadedSegments = mutableSetOf<Long>()
    private var danmakuRequest: Job? = null
    private var subtitleRequest: Job? = null
    private var previewRequest: Job? = null
    private var previewKey = ""
    var lastOwnershipToken: String? = null
        private set
    val playbackIntent = VideoPlaybackIntent(initialAutoPlay)
    var configuredSource: PlaybackSource? = null
        private set

    fun onPlaybackAttached(token: String) { lastOwnershipToken = token }

    fun load(bvid: String, episodeId: Long?, cid: Long, quality: Int, force: Boolean = false, page: Int? = null, startMs: Long? = null, initialCid: Long? = cid, aid: Long? = null) {
        initialPosition.capture(startMs)
        request?.cancel()
        request = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            try {
                val key = "$bvid-$aid-$episodeId"
                val metadata = state.value.detail?.takeIf { !force && key == metadataKey }
                    ?: if (episodeId != null) repository.api.get("/pgc/view/web/season", mapOf("ep_id" to episodeId)) else repository.video(bvid, aid)
                mutableState.update { it.copy(detail = metadata) }
                metadataKey = key
                val episode = metadata.objects("episodes").firstOrNull { it.number("id") == episodeId }
                val requestedPage = page.takeIf { episodeId == null }
                initialPosition.bindTarget(selectVideoCid(metadata, initialCid ?: 0, requestedPage, episode?.number("cid")))
                val selected = selectVideoCid(metadata, cid, requestedPage, episode?.number("cid"))
                require(selected > 0) { "视频信息缺少分P标识，无法请求播放流" }
                val actualBvid = episode?.text("bvid")?.takeIf(String::isNotBlank)
                    ?: metadata.text("bvid").takeIf(String::isNotBlank) ?: bvid
                require(episodeId != null || actualBvid.isNotBlank()) { "视频信息缺少 BV 编号，无法请求播放流" }
                val (playUrl, info) = coroutineScope {
                    val stream = async {
                        try { if (episodeId == null) repository.playUrl(actualBvid, selected, quality) else repository.pgcPlayUrl(episodeId, selected, quality) }
                        catch (error: Exception) {
                            if (error is CancellationException) throw error
                            playbackIntent.onPlayUrlUnavailable()
                            throw error
                        }
                    }
                    val info = async { try { repository.playerInfo(actualBvid, selected) } catch (error: Exception) { if (error is CancellationException) throw error; buildJsonObject {} } }
                    stream.await() to info.await()
                }
                val title = if (episodeId == null) metadata.text("title", actualBvid)
                    else listOf(metadata.text("title"), episode?.let { it.text("long_title", it.text("title")) }.orEmpty()).filter(String::isNotBlank).joinToString(" · ").ifBlank { "番剧 ep$episodeId" }
                val cover = episode?.text("cover")?.takeIf(String::isNotBlank) ?: metadata.text("pic", metadata.text("cover"))
                val part = metadata.objects("pages").firstOrNull { it.number("cid") == selected }
                val collection = metadata.obj("ugc_season")
                val media = PlaybackSource.parse(actualBvid, selected, title, cover, playUrl, info, episodeId, metadata.number("season_id").takeIf { it > 0 }).copy(
                    videoTitle = metadata.text("title", title),
                    pageTitle = episode?.let { it.text("long_title", it.text("title")) }.orEmpty().ifBlank { part?.text("part").orEmpty().ifBlank { title } },
                    sortKey = part?.number("page")?.toInt() ?: metadata.objects("episodes").indexOfFirst { it.number("id") == episodeId }.coerceAtLeast(0),
                    ownerName = metadata.obj("owner").text("name", metadata.obj("up_info").text("uname")),
                    collectionId = collection.number("id").takeIf { it > 0 },
                    collectionTitle = collection.text("title"),
                    collectionCover = collection.text("cover"),
                )
                val streamData = (playUrl["video_info"] as? JsonObject) ?: playUrl
                val noDash = streamData["dash"].let { it == null || it == JsonNull }
                val noDurl = streamData["durl"].let { it == null || it == JsonNull }
                if (noDash && noDurl) playbackIntent.onPlayUrlUnavailable()
                mutableState.update { it.copy(detail = metadata, source = media, loading = false, error = null) }
                loadRelated(actualBvid)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableState.update { it.copy(loading = false, error = error.message ?: "视频加载失败") }
            }
        }
    }

    fun resolveStartPosition(previousPositionMs: Long?, media: PlaybackSource): Long =
        initialPosition.resolve(media.cid, previousPositionMs, media.serverPositionMs, media.durationMs)

    /** Configuration commands returned normally; this does not assert READY or actual playback. */
    fun onMediaConfigured(media: PlaybackSource, configuration: VideoPlaybackConfiguration, positionAccepted: Boolean, playWhenReady: Boolean) {
        initialPosition.consumeIfConfigured(media.cid, positionAccepted)
        configuredSource = media
        playbackIntent.onConfigured(configuration, playWhenReady)
    }

    fun requestDanmaku(cid: Long, segment: Long) {
        if (cid != danmakuCid) {
            danmakuRequest?.cancel()
            danmakuCid = cid
            loadedSegments.clear()
            mutableState.update { it.copy(danmaku = emptyList()) }
        }
        if (segment in loadedSegments) return
        danmakuRequest?.cancel()
        danmakuRequest = viewModelScope.launch {
            try {
                val entries = loadDanmaku(repository, cid, segment)
                if (danmakuCid != cid) return@launch
                mutableState.update { it.copy(danmaku = (it.danmaku + entries).distinctBy { dm -> Triple(dm.id, dm.timeMs, dm.text) }.sortedBy(Danmaku::timeMs).takeLast(100_000)) }
                loadedSegments += segment
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutableState.update { it.copy(notice = "弹幕暂时不可用：" + failure.message.orEmpty()) } }
        }
    }

    fun requestSubtitle(track: SubtitleTrack?) {
        subtitleRequest?.cancel()
        mutableState.update { it.copy(subtitleCues = emptyList()) }
        if (track == null) return
        subtitleRequest = viewModelScope.launch {
            try {
                val response = Json.parseToJsonElement(repository.api.raw(track.url).decodeToString()).jsonObject
                mutableState.update { it.copy(subtitleCues = parseSubtitleCues(response)) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { mutableState.update { it.copy(notice = "字幕加载失败：" + failure.message.orEmpty()) } }
        }
    }

    fun requestSeekPreview(bvid: String, cid: Long) {
        val key = "$bvid-$cid"
        if (key == previewKey) return
        previewKey = key
        previewRequest?.cancel()
        mutableState.update { it.copy(seekPreview = null) }
        previewRequest = viewModelScope.launch {
            try {
                val response = repository.api.get("/x/player/videoshot", mapOf("bvid" to bvid, "cid" to cid, "index" to 1))
                mutableState.update { it.copy(seekPreview = SeekPreviewData.parse(response)) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { previewKey = "" }
        }
    }

    fun clearNotice() = mutableState.update { it.copy(notice = null) }

    fun addSentDanmaku(item: Danmaku) = mutableState.update { it.copy(danmaku = it.danmaku + item) }

    private fun loadRelated(bvid: String) {
        if (bvid.isBlank() || bvid == relatedKey) return
        relatedKey = bvid; relatedRequest?.cancel()
        mutableState.update { it.copy(related = emptyList()) }
        relatedRequest = viewModelScope.launch {
            try {
                val response = repository.api.get("/x/web-interface/archive/related", mapOf("bvid" to bvid))
                val list = response.objects("items").ifEmpty { response.objects("list") }.filter { it.text("bvid").isNotBlank() }
                mutableState.update { it.copy(related = list) }
            } catch (error: Exception) { if (error is CancellationException) throw error; relatedKey = "" }
        }
    }
    companion object {
        fun factory(repository: BiliRepository, initialAutoPlay: Boolean): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = VideoPlaybackViewModel(repository, initialAutoPlay) as T
        }
    }
}
