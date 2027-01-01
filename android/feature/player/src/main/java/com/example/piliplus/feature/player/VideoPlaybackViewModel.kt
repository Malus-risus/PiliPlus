package com.example.piliplus.feature.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.piliplus.core.data.Account
import com.example.piliplus.core.data.AccountRole
import com.example.piliplus.core.network.ApiException
import com.example.piliplus.core.network.BiliRepository
import com.example.piliplus.core.network.avToBv
import com.example.piliplus.core.network.findEpisode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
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
    val voiceBalance: Boolean = false,
)

internal fun isPlaybackMedia(mediaId: String?, downloadId: String): Boolean =
    downloadId.isNotBlank() && (mediaId == downloadId || mediaId?.startsWith("$downloadId-") == true)

internal fun JsonObject.findPgcEpisode(episodeId: Long?, pugv: Boolean, aidHint: Long? = null): JsonObject? {
    // An explicit miss must reach the PUGV probe instead of falling back to the first episode.
    if (episodeId != null) return pgcEpisodes().firstOrNull { it.playbackEpisodeId(pugv) == episodeId }
    return try {
        findEpisode(null, pugv, aidHint)?.episode
    } catch (_: ApiException) {
        null
    }
}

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

data class SeasonAccounts(val main: String?, val heartbeat: String?, val video: String? = null, val mainKey: String? = main) {
    companion object {
        fun from(roles: Map<AccountRole, Account?>, guestMainKey: String): SeasonAccounts {
            fun key(role: AccountRole) = roles[role]?.takeUnless { it.needsLogin }?.roleKey
            val main = key(AccountRole.MAIN)
            return SeasonAccounts(main, key(AccountRole.HEARTBEAT), key(AccountRole.VIDEO), main ?: guestMainKey)
        }
    }
}

internal data class VideoPlaybackState(
    val detail: JsonObject? = null,
    val seasonAccounts: SeasonAccounts? = null,
    val isPugv: Boolean = false,
    val pugvSeasonId: Long? = null,
    val source: PlaybackSource? = null,
    val related: List<JsonObject> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val danmaku: List<Danmaku> = emptyList(),
    val danmakuSendingClosed: Boolean = false,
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
    private var lastPlayingDanmakuTick = -1L
    private val danmakuRequests = mutableMapOf<Long, Job>()
    private val closedDanmakuCids = mutableSetOf<Long>()
    private var subtitleRequest: Job? = null
    private var previewRequest: Job? = null
    private var previewKey = ""
    var lastOwnershipToken: String? = null
        private set
    val playbackIntent = VideoPlaybackIntent(initialAutoPlay)
    // Flutter disables reporting for the controller lifetime if it starts paused or signed out.
    val reportPlayback = repository.canReportPlayback()
    var configuredSource: PlaybackSource? = null
        private set

    fun onPlaybackAttached(token: String) { lastOwnershipToken = token }

    private suspend fun loadPgcSeason(
        seasonId: Long?, episodeId: Long?, pugv: Boolean, allowFallback: Boolean,
    ): Pair<JsonObject, Boolean> {
        var firstError: Exception? = null
        val first = try {
            repository.pgcSeason(seasonId = seasonId, epId = episodeId, pugv = pugv)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            firstError = error
            null
        }
        val firstEpisode = first?.findPgcEpisode(episodeId, pugv)
        val firstIsPugv = pugv || firstEpisode?.text("from") == "pugv"
        if (first != null && (firstIsPugv || firstEpisode != null || episodeId == null || !allowFallback)) {
            return first to firstIsPugv
        }
        if (!allowFallback) throw firstError ?: IllegalStateException("剧集为空")
        val fallback = try {
            repository.pgcSeason(seasonId = seasonId, epId = episodeId, pugv = true)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            if (first != null) return first to firstIsPugv
            throw firstError ?: error
        }
        if (episodeId != null && fallback.findPgcEpisode(episodeId, true) == null) {
            if (first != null) return first to firstIsPugv
            throw firstError ?: IllegalStateException("剧集为空")
        }
        return fallback to true
    }

    fun load(
        bvid: String, episodeId: Long?, cid: Long, quality: Int, force: Boolean = false, page: Int? = null,
        startMs: Long? = null, initialCid: Long? = cid, aid: Long? = null,
        seasonId: Long? = null, pugvAid: Long? = null, pugv: Boolean? = null, voiceBalance: Boolean = false,
        seasonAccounts: SeasonAccounts? = null,
    ) {
        initialPosition.capture(startMs)
        request?.cancel()
        request = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            try {
                val seasonHint = seasonId?.takeIf { it > 0 }
                val knownPugv = episodeId != null && state.value.source?.pugvAid != null
                val seasonRequest = seasonHint != null || episodeId != null || pugv == true || pugvAid != null
                val initialPugv = pugv == true || pugvAid != null || (pugv == null && knownPugv)
                val allowFallback = pugv == null && pugvAid == null && !knownPugv
                val key = "$bvid-$aid-$episodeId-$seasonHint-${pugv ?: pugvAid != null}-${pugvAid ?: 0}"
                val cached = state.value.detail?.takeIf {
                    !force && key == metadataKey && state.value.seasonAccounts == seasonAccounts
                }
                val (metadata, pugvMode) = when {
                    cached != null -> cached to state.value.isPugv
                    seasonRequest -> loadPgcSeason(seasonHint, episodeId, initialPugv, allowFallback)
                    else -> repository.video(bvid, aid) to false
                }
                ensureActive()
                val episode = if (seasonRequest) metadata.findPgcEpisode(episodeId, pugvMode, pugvAid ?: aid) else null
                val resolvedSeasonId = seasonHint ?: metadata.number("season_id").takeIf { it > 0 } ?: episode?.number("season_id")?.takeIf { it > 0 }
                // A course can be favorited even when the episode stream is unavailable.
                metadataKey = key
                mutableState.update { it.copy(detail = metadata, seasonAccounts = seasonAccounts, isPugv = pugvMode,
                    pugvSeasonId = resolvedSeasonId.takeIf { pugvMode }) }
                val resolvedEpisodeId = episodeId ?: episode?.playbackEpisodeId(pugvMode)
                require(!seasonRequest || resolvedEpisodeId != null) { "剧集编号缺失" }
                fun targetCid(requested: Long?): Long = if (seasonRequest) {
                    requested?.takeIf { it > 0 } ?: episode?.number("cid") ?: 0L
                } else selectVideoCid(metadata, requested ?: 0L, page)
                initialPosition.bindTarget(targetCid(initialCid))
                val selected = targetCid(cid)
                require(selected > 0) { "视频信息缺少分P标识，无法请求播放流" }
                val episodeAid = episode?.number("aid")?.takeIf { it > 0 }
                val resolvedPugvAid = if (pugvMode) {
                    episodeAid ?: pugvAid?.takeIf { it > 0 } ?: metadata.number("aid").takeIf { it > 0 } ?: aid?.takeIf { it > 0 }
                } else null
                val episodeBvid = episode?.text("bvid")?.takeIf(String::isNotBlank)
                val convertedBvid = if (pugvMode) resolvedPugvAid?.let(::avToBv) else null
                val actualBvid = episodeBvid ?: convertedBvid
                    ?: metadata.text("bvid").takeIf(String::isNotBlank)
                    ?: bvid.takeIf(String::isNotBlank)
                    ?: ""
                require(resolvedEpisodeId != null || actualBvid.isNotBlank()) { "视频信息缺少 BV 编号，无法请求播放流" }
                val (playUrl, info) = coroutineScope {
                    val stream = async {
                        try {
                            if (resolvedEpisodeId == null) repository.playUrl(actualBvid, selected, quality, voiceBalance = voiceBalance)
                            else repository.pgcPlayUrl(
                                resolvedEpisodeId, selected, quality,
                                bvid = actualBvid.takeIf(String::isNotBlank),
                                seasonId = resolvedSeasonId,
                                pugv = pugvMode,
                                voiceBalance = voiceBalance,
                            )
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            playbackIntent.onPlayUrlUnavailable()
                            throw error
                        }
                    }
                    val info = async { try { repository.playerInfo(actualBvid, selected) } catch (error: Exception) { if (error is CancellationException) throw error; buildJsonObject {} } }
                    stream.await() to info.await()
                }
                val title = if (resolvedEpisodeId == null) metadata.text("title", actualBvid)
                    else listOf(metadata.text("title"), episode?.let { it.text("long_title", it.text("title")) }.orEmpty()).filter(String::isNotBlank).joinToString(" · ").ifBlank { "番剧 ep$resolvedEpisodeId" }
                val cover = episode?.text("cover")?.takeIf(String::isNotBlank) ?: metadata.text("pic", metadata.text("cover"))
                val part = metadata.objects("pages").firstOrNull { it.number("cid") == selected }
                val collection = metadata.obj("ugc_season")
                val episodeIndex = metadata.pgcEpisodes().indexOfFirst { it === episode }
                val media = PlaybackSource.parse(actualBvid, selected, title, cover, playUrl, info, resolvedEpisodeId, resolvedSeasonId).copy(
                    videoTitle = metadata.text("title", title),
                    pageTitle = episode?.let { it.text("long_title", it.text("title")) }.orEmpty().ifBlank { part?.text("part").orEmpty().ifBlank { title } },
                    sortKey = part?.number("page")?.toInt() ?: episodeIndex.coerceAtLeast(0),
                    ownerName = metadata.obj("owner").text("name", metadata.obj("up_info").text("uname")),
                    collectionId = collection.number("id").takeIf { it > 0 },
                    collectionTitle = collection.text("title"),
                    collectionCover = collection.text("cover"),
                    pugvAid = resolvedPugvAid,
                )
                val streamData = (playUrl["video_info"] as? JsonObject) ?: playUrl
                val noDash = streamData["dash"].let { it == null || it == JsonNull }
                val noDurl = streamData["durl"].let { it == null || it == JsonNull }
                if (noDash && noDurl) playbackIntent.onPlayUrlUnavailable()
                mutableState.update { it.copy(detail = metadata, source = media, loading = false, error = null) }
                loadRelated(actualBvid)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                ensureActive()
                mutableState.update { it.copy(loading = false, error = error.message ?: "视频加载失败") }
            }
        }
    }

    fun resolveStartPosition(previousPositionMs: Long?, media: PlaybackSource): Long =
        initialPosition.resolve(media.cid, previousPositionMs, media.serverPositionMs, media.durationMs)

    /** Configuration commands returned normally; this does not assert READY or actual playback. */
    fun onMediaConfigured(media: PlaybackSource, configuration: VideoPlaybackConfiguration, positionAccepted: Boolean, playWhenReady: Boolean) {
        initialPosition.consumeIfConfigured(media.cid, positionAccepted)
        bindDanmakuSource(media.cid)
        configuredSource = media
        playbackIntent.onConfigured(configuration, playWhenReady)
    }

    internal fun bindDanmakuSource(cid: Long) {
        if (cid == danmakuCid) return
        danmakuCid = cid
        lastPlayingDanmakuTick = -1L
        danmakuRequests.values.forEach { it.cancel() }
        danmakuRequests.clear()
        mutableState.update { it.copy(danmaku = emptyList(), danmakuSendingClosed = cid in closedDanmakuCids) }
    }

    internal fun onDanmakuPosition(
        cid: Long, positionMs: Long, playing: Boolean,
        fetch: suspend (BiliRepository, Long, Long) -> DanmakuSegment,
    ) {
        if (!playing || cid != danmakuCid) return
        val tick = positionMs / 100
        if (tick == lastPlayingDanmakuTick) return
        lastPlayingDanmakuTick = tick
        requestDanmaku(cid, danmakuSegmentIndex(positionMs), fetch)
    }

    fun requestDanmaku(cid: Long, segment: Long, fetch: suspend (BiliRepository, Long, Long) -> DanmakuSegment) {
        if (cid <= 0 || cid != danmakuCid || segment in danmakuRequests) return
        val request = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val reply = fetch(repository, cid, segment)
                ensureActive()
                if (reply.sendingClosed) closedDanmakuCids += cid
                mutableState.update {
                    val entries = (it.danmaku + reply.entries).distinctBy { dm -> Triple(dm.id, dm.timeMs, dm.text) }
                        .sortedBy(Danmaku::timeMs).takeLast(100_000)
                    it.copy(danmaku = entries, danmakuSendingClosed = cid in closedDanmakuCids)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                ensureActive()
                danmakuRequests.remove(segment)
            }
        }
        danmakuRequests[segment] = request
        request.start()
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

    fun addSentDanmaku(item: Danmaku) = mutableState.update { it.copy(danmaku = it.danmaku + item.copy(isSelf = true)) }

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
