package com.example.piliplus.feature.player

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoPlaylistTest {
    private val source = PlaybackSource("BV1", 101, episodeId = 10, title = "", durationMs = 0,
        video = emptyList(), audio = emptyList())

    @Test fun seasonMetadataProvidesEpisodeChoicesWithoutAStream() {
        val detail = Json.parseToJsonElement("""{
            "episodes":[{"id":1,"ep_id":10,"cid":101,"title":"1"}],
            "section":[{"episodes":[{"id":2,"ep_id":20,"cid":102,"bvid":"BV2","long_title":"Second"}]}]
        }""").jsonObject

        assertEquals(listOf(
            VideoPlaylistItem("BV1", 101, "1", 10),
            VideoPlaylistItem("BV2", 102, "Second", 20),
        ), detail.pgcVideoPlaylist("BV1"))
    }

    @Test fun pgcUsesEpIdAcrossSectionsAndKeepsTheFirstCopy() {
        val detail = Json.parseToJsonElement("""{
            "episodes":[{"id":20,"ep_id":10,"cid":101}],
            "section":[{"episodes":[{"ep_id":20,"cid":102},{"id":30,"ep_id":10,"cid":103},{"id":40,"cid":104}]}]
        }""").jsonObject

        val playlist = videoPlaylist(detail, source)
        assertEquals(listOf(10L to 101L, 20L to 102L, 40L to 104L), playlist.map { it.episodeId to it.cid })
        assertEquals(102L, detail.findPgcEpisode(20, false)?.number("cid"))
        assertNull(detail.findPgcEpisode(30, false))
    }

    @Test fun pugvUsesIdAndOnlyConsultsAidWithoutAnExplicitEpisode() {
        val detail = Json.parseToJsonElement("""{"episodes":[
            {"id":10,"ep_id":20,"aid":1,"cid":101},{"id":11,"aid":2,"cid":102}
        ]}""").jsonObject

        assertEquals(listOf(10L, 11L), videoPlaylist(detail, source.copy(pugvAid = 1)).map { it.episodeId })
        assertEquals(101L, detail.findPgcEpisode(10, true, 2)?.number("cid"))
        assertEquals(102L, detail.findPgcEpisode(null, true, 2)?.number("cid"))
        assertNull(detail.findPgcEpisode(20, true, 1))
    }

    @Test fun seasonOnlyResumesTheHistoryEpisodeEvenInASection() {
        val detail = Json.parseToJsonElement("""{
            "user_status":{"progress":{"last_ep_id":20}},
            "episodes":[{"id":20,"ep_id":10,"cid":101}],
            "section":[{"episodes":[{"id":30,"ep_id":20,"cid":102}]}]
        }""").jsonObject

        val resumed = requireNotNull(detail.findPgcEpisode(null, false))
        assertEquals(20L, resumed.playbackEpisodeId(false))
        assertEquals(102L, resumed.number("cid"))
        assertEquals(101L, detail.findPgcEpisode(10, false)?.number("cid"))
        assertNull(detail.findPgcEpisode(99, false))
    }

    @Test fun malformedIdsDoNotCrashOrMatchTheWrongEpisode() {
        val detail = Json.parseToJsonElement("""{
            "user_status":{"progress":{"last_ep_id":"bad"}},
            "episodes":[{"ep_id":"bad","id":10,"cid":101},{"ep_id":20,"cid":102}]
        }""").jsonObject

        assertEquals(20L, videoPlaylist(detail, source).single().episodeId)
        assertEquals(102L, detail.findPgcEpisode(20, false)?.number("cid"))
        assertNull(detail.findPgcEpisode(10, false))
        assertNull(detail.findPgcEpisode(null, false))
    }
}
