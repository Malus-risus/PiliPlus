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

    @Test fun brotliEnvelopePreservesBothPacketsAndHeartbeatHasOnlyASequencedHeader() {
        // A single uncompressed Brotli block containing 38 bytes, followed by the empty final block.
        val body = byteArrayOf(0x8b.toByte(), 0x12, 0x80.toByte()) +
            LiveDanmakuCodec.packet(5, "你好".encodeToByteArray()) + LiveDanmakuCodec.packet(8, byteArrayOf()) + 3.toByte()
        val frame = LiveDanmakuCodec.packet(5, body).also { ByteBuffer.wrap(it).putShort(6, 3) }
        val packets = LiveDanmakuCodec.decode(frame)
        assertEquals(listOf(5, 8), packets.map(LivePacket::operation))
        assertEquals("你好", packets.first().body.decodeToString())
        assertTrue(packets.last().body.isEmpty())
        val heartbeat = LiveDanmakuCodec.packet(2, byteArrayOf(), sequence = 2)
        assertArrayEquals(byteArrayOf(0, 0, 0, 16, 0, 16, 0, 1, 0, 0, 0, 2, 0, 0, 0, 2), heartbeat)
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

    private fun message(uid: Long = 99, extra: String = "", lit: Int = 0): JsonObject {
        val appearance = MutableList<JsonElement>(16) { JsonNull }
        appearance[15] = buildJsonObject {
            put("user", Json.parseToJsonElement("""{"uid":$uid,"base":{"name":"发送者"},"medal":{"is_light":$lit}}"""))
            put("extra", """{"id_str":"123","dm_type":2147483648,"color":65280,"mode":5$extra}""")
        }
        val info = MutableList<JsonElement>(10) { JsonNull }
        info[0] = JsonArray(appearance)
        info[1] = JsonPrimitive("原文")
        info[2] = Json.parseToJsonElement("""[42,"旧用户"]""")
        info[9] = Json.parseToJsonElement("""{"ts":123,"ct":"校验值"}""")
        return buildJsonObject { put("cmd", "DANMU_MSG"); put("info", JsonArray(info)) }
    }

    @Test fun onlyOrdinaryMessagesWithNestedIdentityAndCheckInfoAreAccepted() {
        val legacy = Json.parseToJsonElement("""{"cmd":"DANMU_MSG:4:0:2:2:2:0","info":[[0,1,25,16711680],"Hello",[42,"旧用户"]]}""").jsonObject
        assertNull(liveChat(legacy))
        assertNull(liveChat(JsonObject(legacy + ("cmd" to JsonPrimitive("DANMU_MSG")))))
        val current = message()
        val chat = checkNotNull(liveChat(current))
        assertEquals(listOf("发送者", "原文", 0x00ff00, 99L, 5, 123L),
            with(chat) { listOf(name, text, color, uid, mode, id) })
        assertNull(liveChat(JsonObject(current + ("cmd" to JsonPrimitive("SUPER_CHAT_MESSAGE")))))
        assertNull(liveChat(JsonObject(current + ("info" to JsonArray(current.getValue("info").jsonArray.take(9))))))
        assertNull(liveChat(message(extra = ""","emots":{"表情":{"url":"//x","width":1}}""")))
    }

    @Test fun copyJsonMatchesFlutterShapeAndPreservesOriginalMessage() {
        val text = "  [表情] \"你好\"\t🎉\n "
        val appearance = MutableList<JsonElement>(16) { JsonNull }
        appearance[13] = Json.parseToJsonElement("""{"url":"//example/room","emoticon_unique":"room_1_1","width":64,"height":32,"is_dynamic":1}""")
        appearance[15] = buildJsonObject {
            put("user", Json.parseToJsonElement("""{"uid":99,"base":{"name":"发送者"},"medal":{"is_light":1,"name":"粉丝","level":2,"id":12,"ruid":456,"v2_medal_color_start":"#123456"}}"""))
            put("extra", """{"id_str":"009223372036854775808","dm_type":0,"color":65280,"mode":5,"reply_mid":42,"reply_uname":"回复对象","emots":{"[表情]":{"url":"//example/emoji","emoticon_unique":"official_1","width":24,"count":1}}}""")
        }
        val info = MutableList<JsonElement>(10) { JsonNull }
        info[0] = JsonArray(appearance)
        info[1] = JsonPrimitive(text)
        info[9] = Json.parseToJsonElement("""{"ts":1730000000,"ct":"校验值"}""")
        val chat = checkNotNull(liveChat(buildJsonObject { put("cmd", "DANMU_MSG"); put("info", JsonArray(info)) }))
        assertEquals(text, chat.text)
        assertEquals(42L, chat.replyMid)
        assertEquals("回复对象", chat.replyName)
        val copied = chat.copy(id = 999).copyJson(showMedal = true)
        assertEquals("""
            {
                "name": "发送者",
                "text": "  [表情] \"你好\"\t🎉\n ",
                "emots": {
                    "[表情]": {
                        "url": "//example/emoji",
                        "emoticon_unique": "official_1",
                        "width": 24.0,
                        "height": 24.0
                    }
                },
                "uemote": {
                    "url": "//example/room",
                    "emoticon_unique": "room_1_1",
                    "width": 64.0,
                    "height": 32.0
                },
                "reply": {
                    "mid": 42,
                    "name": "回复对象",
                    "face": null
                },
                "extra": {
                    "id": "009223372036854775808",
                    "mid": 99,
                    "dm_type": 0,
                    "ts": 1730000000,
                    "ct": "校验值"
                },
                "medal": {
                    "name": "粉丝",
                    "level": 2,
                    "id": 12,
                    "ruid": 456,
                    "v2_medal_color_start": "#123456",
                    "v2_medal_color_text": null
                }
            }
        """.trimIndent(), copied)
        assertEquals(JsonObject(Json.parseToJsonElement(copied).jsonObject - "medal"),
            Json.parseToJsonElement(chat.copyJson(showMedal = false)))
    }

    @Test fun explicitAnonymousSenderAndUnlitMedalDoNotFallBackToLegacyValues() {
        val chat = checkNotNull(liveChat(message(uid = 0)))
        assertEquals(0L, chat.menuUserId)
        val copied = Json.parseToJsonElement(chat.copyJson(showMedal = true)).jsonObject
        assertEquals(JsonPrimitive(0L), copied["extra"]?.jsonObject?.get("mid"))
        assertFalse(copied.containsKey("medal"))
    }

    @Test fun liveAndPrefetchedCopiesKeepNonzeroReplyIdsAndLargeDmTypes() {
        val live = liveChat(message(extra = ",\"reply_mid\":-7,\"reply_uname\":\"回复对象\""))
        val history = liveHistoryChat(Json.parseToJsonElement("""
            {"text":"原文","user":{"uid":99,"base":{"name":"发送者"}},"id_str":"123","check_info":{"ts":123,"ct":"校验值"},
             "dm_type":2147483648,"reply":{"reply_mid":-7,"reply_uname":"回复对象"}}
        """).jsonObject)
        val expected = Json.parseToJsonElement("""
            {"name":"发送者","text":"原文","reply":{"mid":-7,"name":"回复对象","face":null},
             "extra":{"id":"123","mid":99,"dm_type":2147483648,"ts":123,"ct":"校验值"}}
        """)
        for (chat in listOf(live, history)) {
            assertEquals(expected, Json.parseToJsonElement(checkNotNull(chat).copyJson(showMedal = true)))
        }
    }

    @Test fun prefetchedChatCopiesOriginalTextAndFlutterFields() {
        val message = Json.parseToJsonElement("""
            {
                "nickname":"旧用户","uid":42,"color":65280,"text":"  [表情] \t历史原文\n ",
                "user":{"uid":99,"base":{"name":"历史用户"},"medal":{"is_light":1,"name":"粉丝","level":2,"id":12,"ruid":456,"v2_medal_color_start":"#123456"}},
                "id_str":"009223372036854775808","dm_type":0,"check_info":{"ts":1730000000,"ct":"校验值"},
                "emots":{"[表情]":{"url":"//example/emoji","emoticon_unique":"official_1","width":24,"count":1}},
                "emoticon":{"url":"//example/room","emoticon_unique":"room_1_1","width":64,"height":32},
                "reply":{"reply_mid":7,"reply_uname":"回复对象"}
            }
        """).jsonObject
        val chat = checkNotNull(liveHistoryChat(message))
        assertEquals("  [表情] \t历史原文\n ", chat.text)
        assertEquals("历史用户", chat.name)
        assertEquals(99L, chat.uid)
        assertEquals(99L, chat.menuUserId)
        assertEquals(7L, chat.replyMid)
        assertEquals("回复对象", chat.replyName)
        assertEquals(0x00ff00, chat.color)
        assertEquals(0L, chat.id)
        val expected = Json.parseToJsonElement("""
            {
                "name":"历史用户","text":"  [表情] \t历史原文\n ",
                "emots":{"[表情]":{"url":"//example/emoji","emoticon_unique":"official_1","width":24.0,"height":24.0}},
                "uemote":{"url":"//example/room","emoticon_unique":"room_1_1","width":64.0,"height":32.0},
                "reply":{"mid":7,"name":"回复对象","face":null},
                "extra":{"id":"009223372036854775808","mid":99,"dm_type":0,"ts":1730000000,"ct":"校验值"},
                "medal":{"name":"粉丝","level":2,"id":12,"ruid":456,"v2_medal_color_start":"#123456","v2_medal_color_text":null}
            }
        """).jsonObject
        assertEquals(expected, Json.parseToJsonElement(chat.copy(id = 999).copyJson(showMedal = true)))
        assertEquals(JsonObject(expected - "medal"), Json.parseToJsonElement(chat.copyJson(showMedal = false)))
    }

    @Test fun malformedPrefetchRejectsTheBatchWithoutInventingAnIdentity() {
        val valid = Json.parseToJsonElement("""
            {"text":"原文","user":{"uid":0,"base":{"name":"匿名"}},"uid":7,"dm_type":0,"id_str":"1",
             "check_info":{"ts":1,"ct":"x"},"reply":{"reply_mid":0},"emoticon":{"emoticon_unique":""}}
        """).jsonObject
        val sparse = Json.parseToJsonElement("""{"nickname":"旧用户","text":"历史原文","uid":7}""").jsonObject
        val malformed = JsonObject(valid + ("emots" to Json.parseToJsonElement("""{"[表情]":{"url":"//example"}}""")))
        fun prefetch(vararg entries: JsonObject) = liveHistory(buildJsonObject { put("room", JsonArray(entries.toList())) })
        val anonymous = prefetch(valid).single()
        assertEquals(0L, anonymous.menuUserId)
        assertNull(anonymous.replyMid)
        assertTrue(prefetch(valid, sparse).isEmpty())
        assertTrue(prefetch(malformed, valid).isEmpty())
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
