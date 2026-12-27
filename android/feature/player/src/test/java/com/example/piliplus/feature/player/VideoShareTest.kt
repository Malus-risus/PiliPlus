package com.example.piliplus.feature.player

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoShareTest {
    @Test fun episodeSelectionControlsBothLinkAndCardBeforeAStreamExists() {
        val detail = Json.parseToJsonElement("""{
            "title":"赛季","type":7,"cover":"https://example.invalid/season.jpg","stat":{"share":36},
            "user_status":{"progress":{"last_ep_id":11}},
            "episodes":[{"ep_id":11,"cid":91,"show_title":"第一集","share_copy":""}],
            "section":[{"episodes":[{"id":12,"cid":92,"aid":333,"show_title":"第二集",
            "cover":"https://example.invalid/12.jpg","share_url":"https://example.invalid/12"}]}]
        }""").jsonObject
        val share = requireNotNull(pgcVideoShare(detail, 12, 92))
        assertEquals("https://www.bilibili.com/bangumi/play/ep12", share.url)
        assertEquals("赛季 第二集", share.text)
        assertEquals(36L, share.count)
        assertEquals(Json.parseToJsonElement("""{
            "id":"12","title":"赛季 第二集","url":"https://example.invalid/12",
            "headline":"赛季 第二集","source":16,"thumb":"https://example.invalid/12.jpg","source_desc":"综艺"
        }"""), share.message)
        assertEquals(VideoDynamicShare(12, 4099, "https://example.invalid/season.jpg", "赛季\n第二集",
            null, null, 333), share.dynamic)
        val other = PlaybackSource("", 91, episodeId = 11, title = "", durationMs = 0, video = emptyList(), audio = emptyList())
        assertFalse(share.matches(other))
        assertFalse(share.matches(other.copy(episodeId = 12)))
        assertTrue(share.matches(other.copy(episodeId = 12, cid = 92)))
        assertNull(pgcVideoShare(detail, 12, 91))
        assertNull(pgcVideoShare(detail, 13, 0))
        assertEquals(Json.parseToJsonElement("""{
            "id":"11","title":"","url":null,"headline":"","source":16,"thumb":null,"source_desc":"综艺"
        }"""), pgcVideoShare(detail, null, 0)?.message)
        assertEquals(share.url + "?t=1.25", videoShareTime(share.url, 1250))
    }

    @Test fun ugcLinkUsesCurrentPartButCardUsesTheOriginalVideo() {
        val detail = Json.parseToJsonElement("""{
            "aid":123,"bvid":"BV1fixture","title":"稿件","owner":{"mid":456,"name":"作者"},
            "pages":[{"page":1,"cid":91,"part":"一"},{"page":2,"cid":92,"part":"二"}]
        }""").jsonObject
        val share = requireNotNull(ugcVideoShare(detail, "", 123, 0, 2))
        assertEquals("https://www.bilibili.com/video/BV1fixture/?p=2", share.url)
        assertEquals("稿件 UP主: 作者 - " + share.url, share.text)
        assertEquals("123", share.message?.text("id"))
        assertEquals("稿件", share.message?.text("title"))
        assertEquals(VideoDynamicShare(123, 8, null, "稿件", "作者", 456, 123), share.dynamic)
        assertEquals(share.url + "&t=2.0", videoShareTime(share.url, 2000))
        assertEquals(share.url, videoShareTime(share.url, 0))
        assertNull(ugcVideoShare(detail, "BV1other", 123, 92, null))
    }
}
