package com.example.piliplus.feature.player

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class TrackSelectionTest {
    private fun track(id: Int, codec: String, bandwidth: Long = 100): DashTrack = DashTrack.parse(buildJsonObject {
        put("id", id); put("base_url", "https://media.invalid/track"); put("codecs", codec); put("bandwidth", bandwidth)
    })

    @Test fun videoCodecSelectionRespectsBothQualityAndDecoderSupport() {
        val avc = track(80, "avc1.640028")
        val av1 = track(80, "av01.0.08M.08")
        val hevc = track(80, "hev1.1.6.L120")
        val lower = track(64, "avc1.64001f")
        assertEquals(listOf(avc), selectVideoTracks(listOf(av1, hevc, avc, lower), 80, listOf("AVC", "AV1"), setOf("video/avc", "video/av01")))
        assertEquals(listOf(av1), selectVideoTracks(listOf(avc, av1), 80, listOf("AVC", "AV1"), setOf("video/av01")))
        assertEquals(listOf(lower), selectVideoTracks(listOf(avc, lower), 64, listOf("AVC"), setOf("video/avc")))
        assertEquals("HEVC", videoCodecFamily(hevc))
    }

    @Test fun audioSelectionKeepsExactHiResAndFallsBackToPlayableAac() {
        val hiRes = track(30251, "fLaC", 300)
        val aac = track(30280, "mp4a.40.2", 200)
        assertEquals(hiRes, selectAudioTrack(listOf(aac, hiRes), 30251))
        assertEquals(aac, selectAudioTrack(listOf(hiRes, aac), 30216))
        assertNull(selectAudioTrack(emptyList(), 30251))
    }

    @Test fun previewMovesToTheNextSpriteAtItsExactBoundary() {
        val preview = SeekPreviewData(listOf("first", "second"), listOf(0, 1, 2, 3, 4), 2, 2)
        assertEquals(SeekPreviewTile("first", 2, 2, 1, 1), preview.at(3999))
        assertEquals(SeekPreviewTile("second", 2, 2, 0, 0), preview.at(4000))
        assertNull(preview.copy(columns = 0).at(0))
        assertNull(preview.copy(images = emptyList()).at(0))
    }

    @Test fun subtitlesSkipMissingInvalidAndReversedTimestamps() {
        val response = Json.parseToJsonElement("""{"body":[{"from":1.25,"to":2.5,"content":"你好"},{"from":2,"to":1,"content":"reversed"},{"from":-1,"to":2,"content":"negative"},{"from":"NaN","to":2,"content":"invalid"},{"to":2,"content":"missing"}]}""").jsonObject
        assertEquals(listOf(SubtitleCue(1250, 2500, "你好")), parseSubtitleCues(response))
    }
}
