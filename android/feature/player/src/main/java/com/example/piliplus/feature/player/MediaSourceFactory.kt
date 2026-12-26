package com.example.piliplus.feature.player

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.source.ConcatenatingMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import com.example.piliplus.core.network.BiliRepository
import java.io.File
import java.util.Locale

@UnstableApi
internal object BiliMediaSources {
    private fun xml(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

    private val decoderTypes by lazy { android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }.flatMap { it.supportedTypes.toList() }.toSet() }

    fun videoTracks(source: PlaybackSource, quality: Int, preferredCodecs: List<String>): List<DashTrack> =
        selectVideoTracks(source.video, quality, preferredCodecs, if (preferredCodecs.isEmpty()) emptySet() else decoderTypes)

    fun document(source: PlaybackSource, quality: Int, audioQuality: Int = 30280, preferredCodecs: List<String> = emptyList()): String {
        val qualityVideos = videoTracks(source, quality, preferredCodecs)
        require(qualityVideos.isNotEmpty()) { "该视频没有可播放的视频轨道" }
        val audio = listOfNotNull(selectAudioTrack(source.audio, audioQuality))
        val duration = String.format(Locale.US, "%.3f", source.durationMs.coerceAtLeast(1000) / 1000.0)
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\" type=\"static\" profiles=\"urn:mpeg:dash:profile:isoff-on-demand:2011\" minBufferTime=\"PT1.5S\" mediaPresentationDuration=\"PT${duration}S\"><Period start=\"PT0S\">")
            fun adaptation(tracks: List<DashTrack>, type: String, group: Int) {
                if (tracks.isEmpty()) return
                append("<AdaptationSet id=\"$group\" contentType=\"$type\" segmentAlignment=\"true\" startWithSAP=\"1\">")
                tracks.forEachIndexed { index, track ->
                    require(track.initialization.isNotBlank() && track.indexRange.isNotBlank()) { "DASH轨道缺少分段索引，无法建立完整音视频流" }
                    append("<Representation id=\"${group}_$index\" bandwidth=\"${track.bandwidth.coerceAtLeast(1)}\" mimeType=\"${xml(track.mime)}\" codecs=\"${xml(track.codecs)}\"")
                    if (type == "video") append(" width=\"${track.width}\" height=\"${track.height}\" frameRate=\"${xml(track.frameRate)}\"")
                    append('>')
                    track.urls.forEachIndexed { location, url -> append("<BaseURL serviceLocation=\"${group}_${index}_$location\">${xml(url)}</BaseURL>") }
                    append("<SegmentBase indexRange=\"${xml(track.indexRange)}\"><Initialization range=\"${xml(track.initialization)}\"/></SegmentBase></Representation>")
                }
                append("</AdaptationSet>")
            }
            adaptation(qualityVideos, "video", 1)
            adaptation(audio, "audio", 2)
            append("</Period></MPD>")
        }
    }

    fun manifest(context: Context, source: PlaybackSource, quality: Int, audioQuality: Int = 30280, preferredCodecs: List<String> = emptyList()): File {
        val document = document(source, quality, audioQuality, preferredCodecs)
        val directory = File(context.filesDir, "playback-manifests").apply { mkdirs() }
        return File(directory, "${source.downloadId}-$quality-${System.nanoTime()}.mpd").apply { writeText(document) }
    }

    suspend fun mediaItem(context: Context, repository: BiliRepository, source: PlaybackSource, quality: Int, audioQuality: Int = 30280, preferredCodecs: List<String> = emptyList()): Pair<MediaItem, Map<String, String>> {
        val referer = if (source.episodeId != null) "https://www.bilibili.com/bangumi/play/ep${source.episodeId}" else "https://www.bilibili.com/video/${source.bvid}"
        val url = source.video.firstOrNull()?.url ?: source.progressive.firstOrNull() ?: error("服务器未返回可播放地址，请检查账号权限")
        val headers = repository.api.mediaHeaders(url, referer)
        val uri = if (source.video.isNotEmpty()) manifest(context, source, quality, audioQuality, preferredCodecs).toURI().toString() else source.progressive.first()
        val item = MediaItem.Builder().setMediaId(source.downloadId).setUri(uri)
            .setMimeType(if (source.video.isNotEmpty()) MimeTypes.APPLICATION_MPD else MimeTypes.VIDEO_MP4)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(source.title).setArtworkUri(source.cover.takeIf(String::isNotBlank)?.let(android.net.Uri::parse))
                .setExtras(android.os.Bundle().apply {
                    putString("bvid", source.bvid); putLong("cid", source.cid); putLong("durationMs", source.durationMs); putString("cover", source.cover)
                    source.episodeId?.let { putLong("episodeId", it) }
                    source.seasonId?.let { putLong("seasonId", it) }
                    source.pugvAid?.let { putLong("pugvAid", it) }
                }).build())
            .build().withPlaybackTimeline(source.playbackTimeline())
        return item to headers
    }

    fun factory(context: Context, headers: Map<String, String>): DefaultMediaSourceFactory {
        val upstream = DefaultDataSource.Factory(context, DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers).setConnectTimeoutMs(15_000).setReadTimeoutMs(30_000))
        val cached = CacheDataSource.Factory().setCache(OfflineDownloads.streamCache(context))
            .setUpstreamDataSourceFactory(upstream).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        return DefaultMediaSourceFactory(cached)
    }

    fun source(context: Context, source: PlaybackSource, item: MediaItem, headers: Map<String, String>): MediaSource {
        val factory = factory(context, headers)
        if (source.video.isNotEmpty() || source.progressive.size <= 1) return factory.createMediaSource(item)
        return ConcatenatingMediaSource(*source.progressive.mapIndexed { index, url ->
            factory.createMediaSource(item.buildUpon().setUri(url).setMediaId("${source.downloadId}-$index").build().withPlaybackTimeline(source.playbackTimeline(), index))
        }.toTypedArray())
    }
}
