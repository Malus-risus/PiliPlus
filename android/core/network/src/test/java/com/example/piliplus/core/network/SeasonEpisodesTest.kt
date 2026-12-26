package com.example.piliplus.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeasonEpisodesTest {
    @Test fun avToBvMatchesKnownVideo() {
        assertEquals("BV17x411w7KC", avToBv(170001L))
    }

    @Test fun resolveEpisodeSelectsPreferredSectionEpisodeForPgc() {
        val season = Json.parseToJsonElement(
            """{
              "season_id": 100,
              "episodes": [{"ep_id": 1, "cid": 11, "bvid": "BV1main", "title": "第1话", "cover": "c1"}],
              "section": [{
                "episodes": [{"ep_id": 2, "cid": 22, "bvid": "BV1pv", "aid": 222, "title": "PV", "cover": "c2"}]
              }]
            }"""
        ).jsonObject
        val resolved = season.resolveEpisode(mapOf("epId" to "2"))
        assertEquals("pgc", resolved["videoType"])
        assertEquals("2", resolved["epId"])
        assertEquals("22", resolved["cid"])
        assertEquals("BV1pv", resolved["bvid"])
        assertEquals("100", resolved["seasonId"])
        assertEquals("0", resolved["sectionIndex"])
        assertEquals("PV", resolved["title"])
    }

    @Test fun resolveEpisodeMatchesPugvByAidAndConvertsToBvid() {
        val course = Json.parseToJsonElement(
            """{
              "season_id": 88,
              "episodes": [
                {"id": 10, "cid": 101, "aid": 170001, "cover": "c10"},
                {"id": 11, "cid": 102, "aid": 170002, "cover": "c11"}
              ]
            }"""
        ).jsonObject
        val resolved = course.resolveEpisode(mapOf("videoType" to "pugv", "aid" to "170001"))
        assertEquals("pugv", resolved["videoType"])
        assertEquals("10", resolved["epId"])
        assertEquals("101", resolved["cid"])
        assertEquals("BV17x411w7KC", resolved["bvid"])
        assertNull(resolved["title"])
    }
}
