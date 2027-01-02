package com.example.piliplus.feature.player

import com.example.piliplus.core.data.DanmakuRule
import com.example.piliplus.core.data.DanmakuRuleType
import com.example.piliplus.core.data.grpcProto as listenerProto

import org.junit.Assert.*
import org.junit.Test

class SpecialDanmakuTest {
    @Test fun protobufRetainsModeSevenWithItsOwnDurationColorAndFilters() {
        val raw = """[0.5,0.2,"0-1",2,"字幕",0,0,1,1,1000,500,false,"sans-serif"]"""
        val entry = listenerProto(1 to 5, 2 to 1000, 3 to 7, 4 to 36, 5 to 0xabcdef, 7 to raw, 9 to 5)
        val item = DanmakuCodec.protobuf(listenerProto(1 to entry)).single()
        val preferences = PlayerPreferences(danmakuBlockTypes = setOf(2, 6), danmakuWeight = 5)
        assertEquals(7, item.mode)
        assertEquals(36, item.fontSize)
        assertEquals(0xffabcdef.toInt(), danmakuColor(item, preferences))
        assertEquals(2000L, danmakuDuration(item, preferences))
        assertTrue(danmakuVisible(item, 2999, preferences))
        assertFalse(danmakuVisible(item, 3000, preferences))
        // The original controller filters the full JSON before the painter extracts the subtitle.
        for (word in listOf("sans-serif", "字幕")) {
            val rule = DanmakuRule("1", DanmakuRuleType.WORD, word)
            assertTrue(ingestVideoDanmaku(listOf(item), listOf(rule), null, merge = false).isEmpty())
        }
        assertFalse(danmakuVisible(item, 2000, preferences.copy(danmakuBlockTypes = setOf(7))))
        assertFalse(danmakuVisible(item, 2000, preferences.copy(danmakuWeight = 6)))
        val special = requireNotNull(specialDanmaku(raw))
        assertFalse(special.outline)
        assertEquals(0.5f, special.frame(400).point.x, 0.001f)
        assertEquals(0.75f, special.frame(1000).point.x, 0.001f)
        assertEquals(0.5f, special.frame(1000).opacity, 0.001f)
        assertEquals(1f, special.frame(1800).point.y, 0.001f)
    }

    @Test fun multilinePathAndMalformedDataAreIsolated() {
        val data = requireNotNull(specialDanmaku("""[0,0,"1-0",4,"一
二",30,60,672,438,2000,0,true,"",true,"M0,0L672,0L672,438"]"""))
        assertEquals("一\n二", data.content)
        assertEquals(SpecialPoint(1f, 0f), data.frame(1000).point)
        assertEquals(SpecialPoint(1f, 0.5f), data.frame(1500).point)
        for (raw in listOf("[]", "raw", """["NaN",0,"1",3,"bad"]""", """[0,0,"1",0,"bad"]""")) {
            assertNull(specialDanmaku(raw))
            assertFalse(danmakuVisible(Danmaku(1, 0, 7, 0, raw), 0, PlayerPreferences()))
        }
    }
}
