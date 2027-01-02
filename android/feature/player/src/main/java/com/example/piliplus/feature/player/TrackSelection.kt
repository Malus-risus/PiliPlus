package com.example.piliplus.feature.player

import java.util.Locale

internal fun videoCodecFamily(track: DashTrack): String = when {
    track.codecs.lowercase(Locale.ROOT).startsWith("avc") -> "AVC"
    track.codecs.lowercase(Locale.ROOT).startsWith("av01") -> "AV1"
    track.codecs.lowercase(Locale.ROOT).startsWith("hev") || track.codecs.lowercase(Locale.ROOT).startsWith("hvc") -> "HEVC"
    else -> track.codecs
}

internal fun selectVideoTracks(tracks: List<DashTrack>, quality: Int, preferredCodecs: List<String>, decoderTypes: Set<String>): List<DashTrack> {
    val candidates = tracks.filter { it.id == quality }.ifEmpty { tracks.filter { it.id == tracks.maxOfOrNull(DashTrack::id) } }
    val supported = if (preferredCodecs.isEmpty()) candidates else candidates.filter { track ->
        val mime = when (videoCodecFamily(track)) { "AVC" -> "video/avc"; "AV1" -> "video/av01"; "HEVC" -> "video/hevc"; else -> track.mime }
        mime in decoderTypes
    }.ifEmpty { candidates }
    val sorted = supported.sortedBy { track -> preferredCodecs.indexOf(videoCodecFamily(track)).takeIf { it >= 0 } ?: Int.MAX_VALUE }
    return if (preferredCodecs.isEmpty()) sorted else sorted.filter { videoCodecFamily(it) == sorted.firstOrNull()?.let(::videoCodecFamily) }
}

internal fun selectAudioTrack(tracks: List<DashTrack>, quality: Int): DashTrack? =
    tracks.filter { it.id == quality }.ifEmpty { tracks.filter { it.codecs.startsWith("mp4a", ignoreCase = true) }.ifEmpty { tracks } }.maxByOrNull(DashTrack::bandwidth)
