package com.example.piliplus.feature.player

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioMessageShareTest {
    @Test fun mapsTheRawVideoCardWithFlutterFieldTypes() {
        val detail = Json.parseToJsonElement(
            """{
              "aid": 9007199254740993, "bvid": "BV1fixture", "cid": 42,
              "title": "视频标题", "pic": "http://example.invalid/cover.jpg",
              "owner": {"mid": 9007199254740995, "name": "作者"},
              "pages": [{"cid": 42, "part": "分P标题"}]
            }""",
        ).jsonObject
        val expected = Json.parseToJsonElement(
            """{
              "id": "9007199254740993", "title": "视频标题", "headline": "视频标题",
              "source": 5, "thumb": "http://example.invalid/cover.jpg",
              "author": "作者", "author_id": "9007199254740995"
            }""",
        ).jsonObject

        assertEquals(expected, audioMessageShareContent(detail))
    }

    @Test fun doesNotSubstituteBvidOrCidForMissingOrInvalidAid() {
        for (detail in listOf(
            """{"bvid":"BV1fixture","cid":42}""",
            """{"bvid":"BV1fixture","cid":42,"aid":0}""",
            """{"bvid":"BV1fixture","cid":42,"aid":"not-an-id"}""",
        )) {
            assertNull(audioMessageShareContent(Json.parseToJsonElement(detail).jsonObject))
        }
    }
}
