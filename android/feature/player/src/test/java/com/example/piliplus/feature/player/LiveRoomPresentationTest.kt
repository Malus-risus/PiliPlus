package com.example.piliplus.feature.player

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveRoomPresentationTest {
    @Test fun landscapeChatWidthUsesThePlayerFractionAndMaximum() {
        assertEquals(352f, liveSidePanelWidth(800f, 360f), 0.001f)
        assertEquals(240f, liveSidePanelWidth(800f, 650f), 0.001f)
        assertEquals(400f, liveSidePanelWidth(1920f, 1080f), 0.001f)
        assertEquals(0f, liveSidePanelWidth(0f, 0f), 0f)
    }

    @Test fun elapsedTimeOnlyIncludesCompletedUnits() {
        assertEquals("刚刚开播", liveElapsed(59))
        assertEquals("开播1分钟", liveElapsed(60))
        assertEquals("开播2小时1分钟", liveElapsed(7_318))
        assertEquals("开播1年1月1天", liveElapsed(396L * 86_400))
    }

    @Test fun uniqueEmotesUsePhysicalPixelsWhileInlineEmotesUseLogicalPixels() {
        fun emote(id: String) = buildJsonObject {
            put("emoticon_unique", id)
            put("width", 96)
            put("height", 48)
        }
        assertEquals(32f to 16f, liveChatEmoteSize(emote("official_1"), true, 3f))
        assertEquals(54f to 54f, liveChatEmoteSize(emote("room_42_1"), true, 3f))
        assertEquals(96f to 48f, liveChatEmoteSize(emote("official_1"), false, 3f))
    }
}
