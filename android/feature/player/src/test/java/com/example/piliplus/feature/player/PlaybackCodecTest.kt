package com.example.piliplus.feature.player

import androidx.media3.common.util.UnstableApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

@UnstableApi
class PlaybackCodecTest {
    private fun hex(value: String): ByteArray = value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun segmentedDanmakuPreservesSenderUnicodeTimingColorAndSkipsFutureFields() {
        // DmSegMobileReply containing one DanmakuElem and unknown field 22.
        val result = DanmakuCodec.protobuf(hex("0a23087b10d20918012019288080fc073207613632313664393a06e4bda0e5a5bdb201012a")).single()
        assertEquals(123, result.id)
        assertEquals(1234, result.timeMs)
        assertEquals(0xff0000, result.color)
        assertEquals("你好", result.text)
        assertEquals(25, result.fontSize)
        assertEquals("a6216d9", result.midHash)
    }
    @Test fun segmentedDanmakuWithoutSenderDoesNotBorrowThePreviousSender() {
        val entries = DanmakuCodec.protobuf(hex("0a0832036162633a01610a033a0162"))
        assertEquals(listOf("abc", ""), entries.map(Danmaku::midHash))
    }
    @Test fun truncatedDanmakuIsRejectedInsteadOfReadingPastBuffer() {
        assertThrows(IllegalArgumentException::class.java) { DanmakuCodec.protobuf(hex("0a7f08")) }
    }

    private fun source() = PlaybackSource.parse("BV1fixture", 7, "fixture", "", Json.parseToJsonElement("""
        {"timelength":10500,"accept_quality":[80,64],"accept_description":["1080P","720P"],"dash":{
          "video":[{"id":80,"base_url":"https://cdn.example/video.m4s?a=1&token=abc","backup_url":["https://backup.example/video.m4s"],"mime_type":"video/mp4","codecs":"avc1.640028","bandwidth":2000000,"width":1920,"height":1080,"frame_rate":"30","segment_base":{"initialization":"0-100","index_range":"101-200"}}],
          "audio":[{"id":30280,"baseUrl":"https://cdn.example/audio.m4s","mimeType":"audio/mp4","codecs":"mp4a.40.2","bandwidth":128000,"SegmentBase":{"Initialization":"0-64","indexRange":"65-99"}}]
        }}
    """).jsonObject, buildJsonObject {})

    @Test fun dashManifestContainsBothTracksIndexesAndBackupHosts() {
        val source = source()
        val text = BiliMediaSources.document(source, 80)
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(text.encodeToByteArray()))
        assertEquals(2, document.getElementsByTagName("AdaptationSet").length)
        assertEquals(2, document.getElementsByTagName("SegmentBase").length)
        assertEquals(3, document.getElementsByTagName("BaseURL").length)
        assertTrue(text.contains("audio/mp4"))
        assertTrue(text.contains("indexRange=\"65-99\""))
        assertTrue(text.contains("a=1&amp;token=abc"))
        assertTrue(text.contains("mediaPresentationDuration=\"PT10.500S\""))
        assertEquals("1080P", source.qualityNames[80])
    }
    @Test fun missingRangeFailsBeforeStartingAnIncompleteDownload() {
        val source = source().let { it.copy(audio = it.audio.map { track -> track.copy(indexRange = "") }) }
        assertThrows(IllegalArgumentException::class.java) { BiliMediaSources.document(source, 80) }
    }
    @Test fun progressivePartsAreKeptInServerOrder() {
        val source = PlaybackSource.parse("BV1fixture", 7, "fixture", "", Json.parseToJsonElement("""{"timelength":16000,"durl":[{"url":"https://cdn.example/part1.mp4"},{"url":"https://cdn.example/part2.mp4"}]}""").jsonObject, buildJsonObject {})
        assertEquals(listOf("https://cdn.example/part1.mp4", "https://cdn.example/part2.mp4"), source.progressive)
        assertTrue(source.video.isEmpty())
        assertEquals(16000, source.durationMs)
    }
}
