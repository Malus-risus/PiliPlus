package com.example.piliplus.feature.player

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.DeflaterOutputStream
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class LiveDanmakuCodecTest {
    private fun compressed(bytes: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        DeflaterOutputStream(output).use { it.write(bytes) }
        return LiveDanmakuCodec.packet(5, output.toByteArray()).also { ByteBuffer.wrap(it).putShort(6, 2) }
    }

    @Test fun concatenatedAndZlibPacketsPreserveTheirOperationsAndUnicode() {
        val chat = LiveDanmakuCodec.packet(5, "你好".encodeToByteArray())
        val auth = LiveDanmakuCodec.packet(8, "{\"code\":0}".encodeToByteArray())
        val packets = LiveDanmakuCodec.decode(compressed(chat + auth))
        assertEquals(listOf(5, 8), packets.map(LivePacket::operation))
        assertEquals("你好", packets[0].body.decodeToString())
        assertEquals("{\"code\":0}", packets[1].body.decodeToString())
    }

    @Test fun invalidHeadersTrailingBytesAndCompressionDepthAreRejected() {
        val valid = LiveDanmakuCodec.packet(5, "{}".encodeToByteArray())
        assertThrows(IllegalArgumentException::class.java) { LiveDanmakuCodec.decode(valid.copyOf(valid.size - 1)) }
        assertThrows(IllegalArgumentException::class.java) { LiveDanmakuCodec.decode(valid + byteArrayOf(0)) }
        val invalid = valid.copyOf().also { ByteBuffer.wrap(it).putShort(4, 15) }
        assertThrows(IllegalArgumentException::class.java) { LiveDanmakuCodec.decode(invalid) }
        var nested = valid
        repeat(5) { nested = compressed(nested) }
        assertThrows(IllegalArgumentException::class.java) { LiveDanmakuCodec.decode(nested) }
    }

    @Test fun legacyAndCurrentChatPayloadsPreserveUserColorModeAndMessage() {
        val legacy = Json.parseToJsonElement("""{"cmd":"DANMU_MSG:4:0:2:2:2:0","info":[[0,1,25,16711680],"Hello",[42,"旧用户"]]}""").jsonObject
        assertEquals(LiveChat("旧用户", "Hello", 0xff0000, 42, 1), liveChat(legacy))
        val appearance = MutableList<JsonElement>(16) { JsonPrimitive(0) }
        appearance[15] = buildJsonObject {
            put("user", buildJsonObject { put("uid", 99); put("base", buildJsonObject { put("name", "新用户") }) })
            put("extra", "{\"color\":65280,\"mode\":5,\"id_str\":\"123\"}")
        }
        val current = buildJsonObject {
            put("cmd", "DANMU_MSG")
            put("info", JsonArray(listOf(JsonArray(appearance), JsonPrimitive("你好"), JsonArray(listOf(JsonPrimitive(42), JsonPrimitive("旧用户"))))))
        }
        assertEquals(LiveChat("新用户", "你好", 0x00ff00, 99, 5, 123), liveChat(current))
        assertNull(liveChat(buildJsonObject { put("cmd", "DANMU_MSG"); put("info", JsonArray(emptyList())) }))
    }

    @Test fun streamParsingKeepsServerOrderActualQualityAndEveryCdn() {
        val response = Json.parseToJsonElement("""{"playurl_info":{"playurl":{"stream":[{"protocol_name":"http_stream","format":[{"format_name":"flv","codec":[{"codec_name":"avc","current_qn":400,"accept_qn":[10000,400],"base_url":"/live.flv","url_info":[{"host":"http://cdn1.example","extra":"?a=1"},{"host":"https://cdn2.example","extra":"?a=2"},{"host":"","extra":""}]}]}]},{"protocol_name":"http_hls","format":[{"format_name":"ts","codec":[{"codec_name":"avc","current_qn":400,"accept_qn":[400],"base_url":"/live.m3u8","url_info":[{"host":"https://cdn3.example","extra":""}]}]}]}]}}}""").jsonObject
        val streams = liveStreams(response)
        assertEquals(3, streams.size)
        assertEquals(listOf("flv", "flv", "ts"), streams.map(LiveStream::format))
        assertEquals("https://cdn1.example/live.flv?a=1", streams[0].uri)
        assertEquals(400, streams[0].quality)
        assertEquals(listOf(10000, 400), streams[0].qualities)
        assertEquals("http_stream/flv/avc", streams[0].key)
        assertEquals("超清", liveQualityLabel(250))
        assertEquals("4K 原画", liveQualityLabel(25000))
        assertEquals("杜比", liveQualityLabel(30000))
    }
}
