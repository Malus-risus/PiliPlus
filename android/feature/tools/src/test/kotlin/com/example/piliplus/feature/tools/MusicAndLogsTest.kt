package com.example.piliplus.feature.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicAndLogsTest {
    @Test fun musicCountMatchesCompactUnits() {
        assertEquals("9999", musicCount(9_999))
        assertEquals("1万", musicCount(10_000))
        assertEquals("1.2万", musicCount(12_345))
        assertEquals("1亿", musicCount(100_000_000))
    }

    @Test fun replyTimeTextMatchesRelativeRanges() {
        assertEquals("刚刚", replyTimeText(1_000, true, 1_030))
        assertEquals("2分钟前", replyTimeText(1_000, true, 1_120))
        assertEquals("2小时前", replyTimeText(1_000, true, 8_200))
    }

    @Test fun musicDetailKeepsMvCidWhenOnlyOneVideoIdExists() {
        val data = Json.parseToJsonElement(
            """{"music_title":"t","mv_cid":42,"mv_bvid":"BV1xx"}""",
        ).jsonObject
        assertEquals(mapOf("bvid" to "BV1xx", "cid" to "42"), musicDetail(data).mv)
    }

    @Test fun safeLogRedactsCookieValues() {
        assertEquals("SESSDATA=[redacted]&x=1", safeLog("SESSDATA=secret&x=1"))
    }
}
