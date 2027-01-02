package com.example.piliplus.feature.browse

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchInfoTest {
    private fun json(value: String) = Json.parseToJsonElement(value) as JsonObject

    @Test
    fun parsesContestAndNestedTeamsFromMatchInfoResponse() {
        val data = json(
            """{
              "contest": {
                "id": 123,
                "game_stage": "季后赛",
                "stime": 1700000000,
                "home_score": 2,
                "away_score": "1",
                "live_room": 456,
                "season": {"title": "2024 春季赛", "logo": "//i0.hdslb.com/season.png"},
                "home_team": {"title": "战队A", "logo": "/bfs/a.png", "logoFull": "//i0.hdslb.com/a.png"},
                "away_team": {"title": "战队B", "logo": "/bfs/b.png"},
                "contest_status": 3,
                "playback": "https://www.bilibili.com/video/BV17x411w7KC"
              }
            }"""
        )

        val contest = parseMatchContest(data)
        assertNotNull(contest)
        contest!!
        assertEquals(123L, contest.id)
        assertEquals("季后赛", contest.gameStage)
        assertEquals(1700000000L, contest.stime)
        assertEquals(2, contest.homeScore)
        assertEquals(1, contest.awayScore)
        assertEquals(456L, contest.liveRoom)
        assertEquals(3, contest.contestStatus)
        assertEquals("2024 春季赛", contest.season?.title)
        assertEquals("战队A", contest.homeTeam?.title)
        assertEquals("//i0.hdslb.com/a.png", contest.homeTeam?.logoFull)
        assertEquals("战队B", contest.awayTeam?.title)
        assertEquals("/bfs/b.png", contest.awayTeam?.logo)
        assertEquals("https://www.bilibili.com/video/BV17x411w7KC", contest.playback)
    }

    @Test
    fun missingContestAndEmptyStageAreTolerated() {
        assertNull(parseMatchContest(JsonObject(emptyMap())))
        val contest = parseMatchContest(json("""{"contest":{"game_stage":""}}"""))
        assertNotNull(contest)
        assertNull(contest!!.gameStage)
        assertNull(contest.homeTeam)
        assertNull(contest.awayTeam)
    }

    @Test
    fun teamLogosPreferFullUrlAndFallbackToHdslbHost() {
        assertEquals(
            "https://i0.hdslb.com/a.png",
            matchTeamLogo(MatchTeam(title = "战队A", logo = "/bfs/a.png", logoFull = "//i0.hdslb.com/a.png")),
        )
        assertEquals(
            "https://i1.hdslb.com/bfs/a.png",
            matchTeamLogo(MatchTeam(title = "战队A", logo = "/bfs/a.png")),
        )
        assertEquals("", matchTeamLogo(MatchTeam()))
        assertEquals("", matchTeamLogo(null))
    }

    @Test
    fun scheduledMatchShowsVsAndScheduleTime() {
        val stime = 1700000000L
        val contest = MatchContest(
            gameStage = "小组赛",
            stime = stime,
            contestStatus = 1,
            homeTeam = MatchTeam("战队A"),
            awayTeam = MatchTeam("战队B"),
        )
        assertEquals("VS", matchScoreText(contest))
        assertEquals("小组赛    ${formatMatchScheduleTime(stime)}", matchStatusLine(contest))
        assertEquals("观看直播", matchLiveButtonLabel(contest.copy(contestStatus = 2)))
        assertTrue(matchReplayVisible(contest.copy(playback = "https://www.bilibili.com/video/BV17x411w7KC")))
        assertFalse(matchReplayVisible(contest.copy(contestStatus = 2, playback = "https://www.bilibili.com/video/BV17x411w7KC")))
    }

    @Test
    fun finishedMatchShowsScoreEndedTimeAndReplay() {
        val contest = MatchContest(
            gameStage = "淘汰赛",
            stime = 1700000000L,
            homeScore = 2,
            awayScore = 1,
            contestStatus = 3,
            liveRoom = 456,
            playback = "https://www.bilibili.com/video/BV17x411w7KC",
        )
        assertEquals("2 : 1", matchScoreText(contest))
        assertEquals("淘汰赛    1小时前 已结束", matchStatusLine(contest, nowSeconds = 1700003600L))
        assertEquals("直播间", matchLiveButtonLabel(contest))
        assertEquals("liveRoom" to mapOf("roomId" to "456"), matchLiveDestination(contest))
        assertTrue(matchReplayVisible(contest))
    }

    @Test
    fun liveMatchOnlyOffersLiveEntryEvenWhenPlaybackExists() {
        val contest = MatchContest(
            contestStatus = 2,
            liveRoom = 456,
            playback = "https://www.bilibili.com/video/BV17x411w7KC",
        )
        assertEquals("观看直播", matchLiveButtonLabel(contest))
        assertEquals("liveRoom" to mapOf("roomId" to "456"), matchLiveDestination(contest))
        assertFalse(matchReplayVisible(contest))
        assertNull(matchLiveButtonLabel(contest.copy(contestStatus = 3, liveRoom = null)))
        assertNull(matchLiveDestination(contest.copy(liveRoom = null)))
    }

    @Test
    fun replayLinksResolveToExistingPlayerRoutes() {
        assertEquals(
            "video" to mapOf("bvid" to "BV17x411w7KC"),
            matchReplayDestination("https://www.bilibili.com/video/BV17x411w7KC"),
        )
        assertEquals(
            "video" to mapOf("epId" to "123"),
            matchReplayDestination("bilibili://pgc/season/ep/123"),
        )
        assertNull(matchReplayDestination(null))
        assertNull(matchReplayDestination(""))
    }
}